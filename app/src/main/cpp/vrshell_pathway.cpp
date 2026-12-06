#include <android/asset_manager.h>
#include <jni.h>
#include <android/log.h>
#include <dlfcn.h>
#include <elf.h>
#include <link.h>
#include <pthread.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <fcntl.h>
#include <unistd.h>
#include <cerrno>
#include <cstdint>
#include <cstring>
#include <cstdlib>
#include <string_view>
#include <cstdio>
#include <mutex>
#include <string>
#include <unordered_map>
#include <atomic>
#include <vector>
#include <algorithm>
#include <utility>
#include <limits>
#include <zstd.h>

#define LOG_TAG "HideQuestBloat/Pathway"
static std::atomic<bool> g_logging{false};
#define LOGI(...) do { if (g_logging.load()) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__); } while (0)
#define LOGW(...) do { if (g_logging.load()) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__); } while (0)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

// RGB written into every recoloured vertex; set from the module setting before patching.
uint8_t g_target_rgb[3] = {0x12, 0x12, 0x14};

using OpenFn = AAsset* (*)(AAssetManager*, const char*, int);
using BufferFn = const void* (*)(const AAsset*);
using LengthFn = off64_t (*)(const AAsset*);
using ReadFn = int (*)(AAsset*, void*, size_t);
using RemainingFn = off64_t (*)(const AAsset*);
using SeekFn = off64_t (*)(AAsset*, off64_t, int);
using CloseFn = void (*)(AAsset*);

OpenFn g_open = nullptr;
BufferFn g_get_buffer = nullptr;
LengthFn g_get_length = nullptr;
ReadFn g_read = nullptr;
RemainingFn g_remaining = nullptr;
SeekFn g_seek = nullptr;
SeekFn g_seek_legacy = nullptr;
CloseFn g_close = nullptr;

std::mutex g_asset_mutex;
struct AssetCursor { off64_t position; bool scene; };
std::unordered_map<AAsset*, AssetCursor> g_cursors;
const uint8_t* g_replacement = nullptr;
size_t g_replacement_size = 0;
const uint8_t* g_scene_replacement = nullptr;
size_t g_scene_replacement_size = 0;
constexpr off64_t kNuxdSceneZipSize = 10063087;
std::string g_replacement_path;
std::atomic<bool> g_started{false};
std::atomic<bool> g_patched{false};
std::atomic<bool> g_library_seen{false};
std::atomic<int> g_imports_seen{0};
std::atomic<int> g_slots_patched{0};
std::atomic<int> g_asset_requests{0};
std::atomic<int> g_asset_intercepts{0};
std::atomic<int> g_open_failures{0};
std::atomic<int> g_incomplete_reports{0};
std::atomic<int> g_resolve_failures{0};
std::atomic<int> g_worker_state{0}; // 0=not started, 1=waiting, 2=missing libandroid symbols, 3=hooks ready, 4=timeout
std::mutex g_error_mutex;
std::string g_last_error;
std::string g_resolve_error;
void write_status(const char* stage) {
    LOGI("NATIVE_STATUS stage=%s library_seen=%d imports_seen=%d slots_patched=%d asset_requests=%d asset_intercepts=%d replacement_loaded=%d",
            stage, g_library_seen.load() ? 1 : 0, g_imports_seen.load(),
            g_slots_patched.load(), g_asset_requests.load(), g_asset_intercepts.load(),
            (g_replacement || g_scene_replacement) ? 1 : 0);
}

constexpr size_t kHeaderSize = 24;
constexpr uint32_t kBlockCount = 274;
constexpr uint32_t kEntrySceneBlock = 13;
constexpr uint32_t kTransitionSceneBlock = 261;
constexpr uint32_t kParticlesBlock = 242;
constexpr uint32_t kSkyPaintMeshBlock = 179;
constexpr uint32_t kPathwayLightFloorMeshBlock = 157;
constexpr uint32_t kPathwayLightSkyMeshBlock = 226;
constexpr uint32_t kFisheyeDarkTextureBlock = 23;
constexpr uint32_t kFisheyeLightTextureBlock = 78;
constexpr uint32_t kPulseAssetBlock = 255;
constexpr size_t kFisheyeTextureHeaderSize = 64;
constexpr size_t kFisheyeTexturePayloadSize = 77536;
constexpr size_t kFisheyeTextureBlockCount = 4846;
constexpr size_t kSkyPaintColorOffset = 17616;
constexpr size_t kSkyPaintVertexStride = 20;
constexpr size_t kSkyPaintVertexCount = 1529;
constexpr size_t kPathwayLightFloorColorOffset = 12240;
constexpr size_t kPathwayLightFloorVertexCount = 1090;
constexpr size_t kPathwayLightSkyColorOffset = 17648;
constexpr size_t kPathwayLightSkyVertexCount = 1558;

uint32_t read_u32(const uint8_t* p) {
    return static_cast<uint32_t>(p[0]) |
           (static_cast<uint32_t>(p[1]) << 8) |
           (static_cast<uint32_t>(p[2]) << 16) |
           (static_cast<uint32_t>(p[3]) << 24);
}

void write_u32(uint8_t* p, uint32_t v) {
    p[0] = static_cast<uint8_t>(v);
    p[1] = static_cast<uint8_t>(v >> 8);
    p[2] = static_cast<uint8_t>(v >> 16);
    p[3] = static_cast<uint8_t>(v >> 24);
}

bool patch_fisheye_texture(std::vector<uint8_t>& raw) {
    // VrShell FBCLAY blocks 23 and 78 are the two pathway_fisheye_*_fixed.png
    // textures. This Quest 3S build stores a 360x640 ASTC 8x8 mip chain in a
    // 64-byte TXTR header followed by 4,846 16-byte ASTC blocks.
    if (raw.size() != 77600 || read_u32(raw.data()) != 32 ||
        std::memcmp(raw.data() + 4, "TXTR", 4) != 0 ||
        raw[48] != 0x68 || raw[49] != 0x01 ||
        raw[50] != 0x80 || raw[51] != 0x02 ||
        raw.size() - kFisheyeTextureHeaderSize != kFisheyeTexturePayloadSize ||
        (raw.size() - kFisheyeTextureHeaderSize) / 16 != kFisheyeTextureBlockCount) {
        return false;
    }

    // ASTC LDR void-extent block: full extent, constant opaque white RGBA16.
    // Replacing every block (including all mip levels) removes the fisheye
    // artwork while preserving the original texture dimensions and metadata.
    static constexpr uint8_t kOpaqueWhiteAstcBlock[16] = {
            0xfc, 0xfd, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff,
            0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff
    };
    for (size_t offset = kFisheyeTextureHeaderSize; offset < raw.size(); offset += 16) {
        std::memcpy(raw.data() + offset, kOpaqueWhiteAstcBlock, sizeof(kOpaqueWhiteAstcBlock));
    }
    return true;
}

bool patch_sky_paint_mesh(std::vector<uint8_t>& raw) {
    // Exact layout verified against the supplied Quest 3S VrShell build:
    // MESH block 179, 1,529 vertices, 20-byte stride, RGBA8 at byte 17,616.
    // Fail closed on any firmware/layout change; never guess a stream offset.
    if (raw.size() != 48192 || raw.size() < 8 ||
        std::memcmp(raw.data() + 4, "MESH", 4) != 0) {
        return false;
    }

    for (size_t i = 0; i < kSkyPaintVertexCount; ++i) {
        const size_t offset = kSkyPaintColorOffset + i * kSkyPaintVertexStride;
        if (offset + 4 > raw.size() ||
            raw[offset] != 0xff || raw[offset + 1] != 0xff ||
            raw[offset + 2] != 0xff || raw[offset + 3] != 0xff) {
            return false;
        }
    }

    // The selected transition colour is written into this mesh; compression
    // this build's original Zstd frame length; the original FBCLAY index stays put.
    for (size_t i = 0; i < kSkyPaintVertexCount; ++i) {
        const size_t offset = kSkyPaintColorOffset + i * kSkyPaintVertexStride;
        raw[offset] = g_target_rgb[0];
        raw[offset + 1] = g_target_rgb[1];
        raw[offset + 2] = g_target_rgb[2];
        raw[offset + 3] = 0xff;
    }
    return true;
}

bool patch_pathway_light_floor_mesh(std::vector<uint8_t>& raw) {
    // Pathway_1p entity pathway_light_floor resolves to the flat floor mesh:
    // FBCLAY block 157, 1,090 vertices, 20-byte stride, RGBA8 at byte 12,240.
    // Validate the supplied Quest 3S layout before changing any vertex colors.
    if (raw.size() != 34032 || raw.size() < 8 ||
        std::memcmp(raw.data() + 4, "MESH", 4) != 0) {
        return false;
    }
    for (size_t i = 0; i < kPathwayLightFloorVertexCount; ++i) {
        const size_t offset = kPathwayLightFloorColorOffset + i * kSkyPaintVertexStride;
        if (offset + 4 > raw.size() ||
            raw[offset] != 0xff || raw[offset + 1] != 0xff ||
            raw[offset + 2] != 0xff || raw[offset + 3] != 0xff) {
            return false;
        }
    }
    // The selected transition colour recompresses to this block's
    // exact original Zstd frame length, preserving every subsequent FBCLAY offset.
    for (size_t i = 0; i < kPathwayLightFloorVertexCount; ++i) {
        const size_t offset = kPathwayLightFloorColorOffset + i * kSkyPaintVertexStride;
        raw[offset] = g_target_rgb[0];
        raw[offset + 1] = g_target_rgb[1];
        raw[offset + 2] = g_target_rgb[2];
        raw[offset + 3] = 0xff;
    }
    return true;
}

bool patch_pathway_light_sky_mesh(std::vector<uint8_t>& raw) {
    // The pathway_light_sky.fbx mesh is a separate dome from sky_paint.fbx.
    // In this Quest 3S build it is MESH block 226: 1,558 vertices, 20-byte
    // stride, RGBA8 at byte 17,648. Validate every original color before edit.
    if (raw.size() != 48800 || raw.size() < 8 ||
        std::memcmp(raw.data() + 4, "MESH", 4) != 0) {
        return false;
    }
    for (size_t i = 0; i < kPathwayLightSkyVertexCount; ++i) {
        const size_t offset = kPathwayLightSkyColorOffset + i * kSkyPaintVertexStride;
        if (offset + 4 > raw.size() ||
            raw[offset] != 0xff || raw[offset + 1] != 0xff ||
            raw[offset + 2] != 0xff || raw[offset + 3] != 0xff) {
            return false;
        }
    }
    for (size_t i = 0; i < kPathwayLightSkyVertexCount; ++i) {
        const size_t offset = kPathwayLightSkyColorOffset + i * kSkyPaintVertexStride;
        raw[offset] = g_target_rgb[0];
        raw[offset + 1] = g_target_rgb[1];
        raw[offset + 2] = g_target_rgb[2];
        raw[offset + 3] = 0xff;
    }
    return true;
}

bool patch_entry_scene(std::vector<uint8_t>& raw) {
    // Apply the selected transition tint and recolour all three known
    // Pathway_1p meshes. Any purple left visible points to a texture/material path.
    std::string source(raw.begin(), raw.end());
    const std::string original =
            R"("x":0.4000000059604645,"y":0.10000000149011612,"z":0.5,"w":0.0)";
    const std::string replacement =
            R"("x":1.0000000000000000,"y":0.0000000000000000,"z":0.00,"w":0.0)";
    if (original.size() != replacement.size()) return false;
    const size_t found = source.find(original);
    if (found == std::string::npos ||
        source.find(original, found + 1) != std::string::npos) return false;
    std::memcpy(raw.data() + found, replacement.data(), replacement.size());

    // Normalize only pathway_light_sky's near-1 scale (visually identical).
    // This creates enough room in the original frame for the optional lower-sky
    // collapse plus a valid 8-byte-or-larger Zstd skippable padding frame.
    source.assign(raw.begin(), raw.end());
    const std::string sky_marker = R"("name":"pathway_light_sky")";
    const size_t sky_entity = source.find(sky_marker);
    if (sky_entity == std::string::npos ||
        source.find(sky_marker, sky_entity + sky_marker.size()) != std::string::npos)
        return false;
    const std::string original_scale =
            R"("localScale":{"x":1.0000001192092896,"y":1.0,"z":1.0000001192092896})";
    const std::string normalized_scale =
            R"("localScale":{"x":1.0000000000000000,"y":1.0,"z":1.0000000000000000})";
    if (original_scale.size() != normalized_scale.size()) return false;
    const size_t scale_at = source.find(original_scale, sky_entity);
    const size_t next_entity = source.find(R"({"id":)", sky_entity + sky_marker.size());
    if (scale_at == std::string::npos ||
        (next_entity != std::string::npos && scale_at > next_entity)) return false;
    std::memcpy(raw.data() + scale_at, normalized_scale.data(), normalized_scale.size());

    return true;
}

bool try_collapse_entry_sky(std::vector<uint8_t>& raw) {
    // Optional diagnostic experiment. Failure must never cancel the proven tint,
    // mesh-color and wind patches: the caller falls back to the tint-only scene
    // if this variant cannot be encoded into the original Zstd frame length.
    const std::string source(raw.begin(), raw.end());
    const std::string sky_marker = R"("name":"sky_paint")";
    const size_t sky_entity = source.find(sky_marker);
    if (sky_entity == std::string::npos ||
        source.find(sky_marker, sky_entity + sky_marker.size()) != std::string::npos) return false;
    const std::string original_scale =
            R"("localScale":{"x":1.0000001192092896,"y":1.0,"z":1.0000001192092896})";
    const std::string collapsed_scale =
            R"("localScale":{"x":0.0000000000000000,"y":0.0,"z":0.0000000000000000})";
    if (original_scale.size() != collapsed_scale.size()) return false;
    const size_t scale_at = source.find(original_scale, sky_entity);
    const size_t next_entity = source.find(R"({"id":)", sky_entity + sky_marker.size());
    if (scale_at == std::string::npos ||
        (next_entity != std::string::npos && scale_at > next_entity)) return false;
    // The same numeric scale is also used by pathway_light_sky before sky_paint.
    // Only reject duplicates inside this entity, not later entities in the scene.
    const size_t duplicate_in_entity = source.find(
            original_scale, scale_at + original_scale.size());
    if (duplicate_in_entity != std::string::npos &&
        (next_entity == std::string::npos || duplicate_in_entity < next_entity)) return false;
    std::memcpy(raw.data() + scale_at, collapsed_scale.data(), collapsed_scale.size());
    return true;
}

bool patch_transition_scene(std::vector<uint8_t>& raw) {
    // Pathway_3p contains Three_Dots and splashlogo. Hide only its white dome.
    if (raw.size() != 24377) return false;
    const std::string source(raw.begin(), raw.end());
    const std::string marker = R"("name":"sky_paint_dark")";
    const size_t entity = source.find(marker);
    if (entity == std::string::npos ||
        source.find(marker, entity + marker.size()) != std::string::npos) return false;
    const std::string original =
            R"("localScale":{"x":1.0,"y":0.9999999403953552,"z":1.0})";
    const std::string hidden =
            R"("localScale":{"x":0.0,"y":0.0000000000000000,"z":0.0})";
    if (original.size() != hidden.size()) return false;
    const size_t scale = source.find(original, entity);
    const size_t next_entity = source.find(R"({"id":)", entity + marker.size());
    if (scale == std::string::npos ||
        (next_entity != std::string::npos && scale > next_entity) ||
        source.find(original, scale + original.size()) != std::string::npos) return false;
    std::memcpy(raw.data() + scale, hidden.data(), hidden.size());
    return true;
}

/**
 * Round JSON float literals without touching quoted IDs or names. Six decimal places
 * are far below visible precision for this small pulse asset and leave room for RGB tint.
 */
bool compact_json_floats(std::string& json) {
    bool in_string = false;
    bool escaped = false;
    size_t i = 0;
    while (i < json.size()) {
        const char ch = json[i];
        if (in_string) {
            if (escaped) escaped = false;
            else if (ch == '\\') escaped = true;
            else if (ch == '"') in_string = false;
            ++i;
            continue;
        }
        if (ch == '"') {
            in_string = true;
            ++i;
            continue;
        }
        if (ch != '-' && (ch < '0' || ch > '9')) {
            ++i;
            continue;
        }

        const size_t start = i;
        if (json[i] == '-') ++i;
        while (i < json.size() && json[i] >= '0' && json[i] <= '9') ++i;
        bool floating = false;
        if (i < json.size() && json[i] == '.') {
            floating = true;
            ++i;
            while (i < json.size() && json[i] >= '0' && json[i] <= '9') ++i;
        }
        if (i < json.size() && (json[i] == 'e' || json[i] == 'E')) {
            floating = true;
            ++i;
            if (i < json.size() && (json[i] == '+' || json[i] == '-')) ++i;
            while (i < json.size() && json[i] >= '0' && json[i] <= '9') ++i;
        }
        if (!floating) continue;

        const std::string token = json.substr(start, i - start);
        char* end = nullptr;
        const double value = std::strtod(token.c_str(), &end);
        if (end == token.c_str() || *end != '\0') return false;
        char formatted[64];
        const int length = std::snprintf(formatted, sizeof(formatted), "%.6f", value);
        if (length <= 0 || static_cast<size_t>(length) >= sizeof(formatted)) return false;
        std::string compact(formatted, static_cast<size_t>(length));
        while (compact.size() > 2 && compact.back() == '0') compact.pop_back();
        if (!compact.empty() && compact.back() == '.') compact.push_back('0');
        json.replace(start, i - start, compact);
        i = start + compact.size();
    }
    return !in_string;
}

/** Collapse every flat mesh entity sharing a name; snow particles are not transform children. */
bool collapse_named_entities(std::string& source, const std::string& name,
                             size_t expected_count) {
    const std::string marker = R"("name":")" + name + R"(")";
    const std::string hidden = R"({"x":0.0,"y":0.0,"z":0.0})";
    size_t cursor = 0;
    size_t count = 0;
    while (true) {
        const size_t entity = source.find(marker, cursor);
        if (entity == std::string::npos) break;
        const size_t next_entity = source.find(R"({"id":)", entity + marker.size());
        const std::string key = R"("localScale":)";
        const size_t scale = source.find(key, entity);
        if (scale == std::string::npos ||
            (next_entity != std::string::npos && scale > next_entity)) return false;
        const size_t value = scale + key.size();
        if (value >= source.size() || source[value] != '{') return false;
        const size_t end = source.find('}', value);
        if (end == std::string::npos ||
            (next_entity != std::string::npos && end > next_entity)) return false;
        source.replace(value, end - value + 1, hidden);
        cursor = value + hidden.size();
        ++count;
    }
    return count == expected_count;
}

/** Collapse one named FBCLAY entity without depending on its original float precision. */
bool collapse_entity_scale(std::string& source, const std::string& name) {
    const std::string marker = R"("name":")" + name + R"(")";
    const size_t entity = source.find(marker);
    if (entity == std::string::npos ||
        source.find(marker, entity + marker.size()) != std::string::npos) return false;
    const size_t next_entity = source.find(R"({"id":)", entity + marker.size());
    const std::string key = R"("localScale":)";
    const size_t scale = source.find(key, entity);
    if (scale == std::string::npos ||
        (next_entity != std::string::npos && scale > next_entity)) return false;
    const size_t value = scale + key.size();
    if (value >= source.size() || source[value] != '{') return false;
    const size_t end = source.find('}', value);
    if (end == std::string::npos ||
        (next_entity != std::string::npos && end > next_entity)) return false;
    source.replace(value, end - value + 1, R"({"x":0.0,"y":0.0,"z":0.0})");
    return true;
}

/** Patch the standalone pulse prefab (FBCLAY block 255), not the transition dome. */
bool patch_pulse_asset(std::vector<uint8_t>& raw, bool enabled, uint32_t rgb) {
    if (raw.size() != 7800 || raw.empty() || raw[0] != '{') return false;
    std::string source(raw.begin(), raw.end());
    const std::string inner = R"("name":"inner_pulse")";
    const std::string outer = R"("name":"outer_pulse")";
    if (source.find(inner) == std::string::npos ||
        source.find(inner, source.find(inner) + inner.size()) != std::string::npos ||
        source.find(outer) == std::string::npos ||
        source.find(outer, source.find(outer) + outer.size()) != std::string::npos) return false;

    const std::string original =
            R"("tint":{"r":1.0,"g":1.0,"b":1.0,"a":1.0})";
    if (std::count(source.begin(), source.end(), '\0') != 0) return false;
    size_t occurrences = 0;
    for (size_t at = source.find(original); at != std::string::npos;
         at = source.find(original, at + original.size())) ++occurrences;
    if (occurrences != 2) return false;

    char tint[160];
    const double red = static_cast<double>((rgb >> 16) & 0xFF) / 255.0;
    const double green = static_cast<double>((rgb >> 8) & 0xFF) / 255.0;
    const double blue = static_cast<double>(rgb & 0xFF) / 255.0;
    const int written = std::snprintf(tint, sizeof(tint),
            "\"tint\":{\"r\":%.6f,\"g\":%.6f,\"b\":%.6f,\"a\":%.1f}",
            red, green, blue, enabled ? 1.0 : 0.0);
    if (written <= 0 || static_cast<size_t>(written) >= sizeof(tint)) return false;
    const std::string replacement(tint, static_cast<size_t>(written));
    size_t at = 0;
    for (int i = 0; i < 2; ++i) {
        at = source.find(original, at);
        if (at == std::string::npos) return false;
        source.replace(at, original.size(), replacement);
        at += replacement.size();
    }
    if (!enabled &&
        (!collapse_entity_scale(source, "pulse") ||
         !collapse_entity_scale(source, "inner_pulse") ||
         !collapse_entity_scale(source, "outer_pulse"))) return false;
    if (!compact_json_floats(source) || source.size() > raw.size()) return false;
    source.append(raw.size() - source.size(), ' ');
    raw.assign(source.begin(), source.end());
    return true;
}

bool compact_json_floats(std::string& json);

/** The Pathway_1p instance delta overrides the inner pulse transform from its prefab. */
bool patch_pulse_instance(std::vector<uint8_t>& raw) {
    std::string source(raw.begin(), raw.end());
    const std::string entity_marker = R"("name":"pulse")";
    const size_t entity = source.find(entity_marker);
    if (entity == std::string::npos ||
        source.find(entity_marker, entity + entity_marker.size()) != std::string::npos)
        return false;

    const std::string delta_marker =
            R"("sourceId":"ba20b16f-84a4-4d86-9e8c-09477c457647")";
    const size_t delta = source.find(delta_marker, entity);
    const size_t entity_end = source.find(R"({"id":)", entity + entity_marker.size());
    if (delta == std::string::npos ||
        (entity_end != std::string::npos && delta > entity_end)) return false;
    const size_t next_delta = source.find(R"({"sourceId":)", delta + delta_marker.size());
    const size_t delta_end = next_delta == std::string::npos ? entity_end : next_delta;

    const std::string transform_marker =
            R"("class":"horizon::platform_api::TransformPlatformComponent")";
    const size_t transform = source.find(transform_marker, delta);
    if (transform == std::string::npos ||
        (delta_end != std::string::npos && transform > delta_end)) return false;
    const std::string position_marker = R"("localPosition":)";
    const size_t position = source.find(position_marker, transform);
    if (position == std::string::npos ||
        (delta_end != std::string::npos && position > delta_end)) return false;
    const size_t value = position + position_marker.size();
    if (value >= source.size() || source[value] != '{') return false;
    const size_t end = source.find('}', value);
    if (end == std::string::npos ||
        (delta_end != std::string::npos && end > delta_end)) return false;

    const std::string scale_marker = R"("localScale":)";
    const size_t existing_scale = source.find(scale_marker, transform);
    const std::string hidden_scale = R"({"x":0.0,"y":0.0,"z":0.0})";
    if (existing_scale != std::string::npos &&
        (delta_end == std::string::npos || existing_scale < delta_end)) {
        const size_t scale_value = existing_scale + scale_marker.size();
        const size_t scale_end = source.find('}', scale_value);
        if (scale_end == std::string::npos ||
            (delta_end != std::string::npos && scale_end > delta_end)) return false;
        source.replace(scale_value, scale_end - scale_value + 1, hidden_scale);
    } else {
        source.insert(end + 1, R"(,"localScale":)" + hidden_scale);
    }

    if (!compact_json_floats(source) || source.size() > raw.size()) return false;
    source.append(raw.size() - source.size(), ' ');
    raw.assign(source.begin(), source.end());
    return true;
}

bool patch_particles(std::vector<uint8_t>& raw, bool snowflakes_enabled,
                     bool wind_enabled) {
    if (raw.size() != 21583) return false;
    std::string source(raw.begin(), raw.end());
    const std::string scale = R"("localScale":{"x":1.0,"y":1.0,"z":1.0})";
    const std::string hidden = R"("localScale":{"x":0.0,"y":0.0,"z":0.0})";
    if (scale.size() != hidden.size()) return false;
    const std::pair<const char*, bool> groups[] = {
            {"particles_group1", snowflakes_enabled},
            {"particles_group2", snowflakes_enabled}
    };
    for (const auto& item : groups) {
        const std::string marker = R"("name":")" + std::string(item.first) + R"(")";
        const size_t group = source.find(marker);
        if (group == std::string::npos ||
            source.find(marker, group + marker.size()) != std::string::npos) return false;
        const size_t next_entity = source.find(R"({"id":)", group + marker.size());
        const size_t found = source.find(scale, group);
        if (found == std::string::npos ||
            (next_entity != std::string::npos && found > next_entity)) return false;
        const size_t duplicate = source.find(scale, found + scale.size());
        if (duplicate != std::string::npos &&
            (next_entity == std::string::npos || duplicate < next_entity)) return false;
        if (!item.second) source.replace(found, scale.size(), hidden);
    }
    if (!snowflakes_enabled) {
        // The 16 sphere meshes are flat siblings, not children of particles_group1/2.
        // Collapsing only those two group transforms leaves the snowflake meshes visible.
        const std::pair<const char*, size_t> snow_meshes[] = {
                {"sphere", 4}, {"sphere(1)", 4}, {"sphere(2)", 2},
                {"sphere(3)", 2}, {"sphere(4)", 2}, {"sphere(5)", 2}
        };
        for (const auto& item : snow_meshes) {
            if (!collapse_named_entities(source, item.first, item.second)) return false;
        }
    }
    if (!wind_enabled) {
        // wind_group is not a transform parent for the seven mesh entities in this asset.
        // Collapse every rendered mesh itself; changing only wind_group leaves the bands visible.
        if (!collapse_entity_scale(source, "wind_group")) return false;
        for (int i = 1; i <= 7; ++i) {
            if (!collapse_entity_scale(source, "wind_" + std::to_string(i) + "_geo1"))
                return false;
        }
    }
    if (!compact_json_floats(source) || source.size() > raw.size()) return false;
    source.append(raw.size() - source.size(), ' ');
    raw.assign(source.begin(), source.end());
    return true;
}
/**
 * Tries a spread of Zstd parameter sets until the payload fits the original frame slot.
 *
 * <p>A plain compression level leaves many colours a handful of bytes over budget. Window,
 * chain and strategy change the encoded size independently, and a sweep finds settings that
 * compress well below the slot, which then gets padded back to the exact length.
 */
bool compress_to_slot(const uint8_t* data, size_t size, uint8_t* out, size_t capacity,
                      size_t target, size_t& produced) {
    struct Preset { int level; int window_log; int chain_log; int strategy; };
    static constexpr Preset kPresets[] = {
            {19, 14, 10, 9}, {19, 13, 10, 9}, {19, 15, 10, 9}, {19, 16, 10, 9},
            {20, 14, 10, 9}, {20, 15, 10, 9},
            {19, 0, 0, 9}, {19, 0, 12, 9}, {19, 16, 0, 9},
            {20, 0, 0, 0}, {15, 0, 0, 0},  {9, 0, 0, 0},
            {3, 0, 0, 0},    {22, 0, 0, 0},
    };
    size_t best = 0;
    for (const Preset& preset : kPresets) {
        size_t result = 0;
        if (preset.window_log == 0 && preset.chain_log == 0 && preset.strategy == 0) {
            result = ZSTD_compress(out, capacity, data, size, preset.level);
        } else {
            ZSTD_CCtx* context = ZSTD_createCCtx();
            if (context == nullptr) continue;
            bool ok = true;
            const int values[][2] = {
                    {ZSTD_c_compressionLevel, preset.level},
                    {ZSTD_c_windowLog, preset.window_log},
                    {ZSTD_c_chainLog, preset.chain_log},
                    {ZSTD_c_strategy, preset.strategy},
            };
            for (const auto& value : values) {
                const size_t applied = ZSTD_CCtx_setParameter(
                        context, static_cast<ZSTD_cParameter>(value[0]), value[1]);
                if (ZSTD_isError(applied)) {
                    ok = false;
                    break;
                }
            }
            result = ok ? ZSTD_compress2(context, out, capacity, data, size) : 0;
            ZSTD_freeCCtx(context);
            if (!ok) continue;
        }
        if (ZSTD_isError(result)) continue;
        if (best == 0 || result < best) best = result;
        if (result == target || (result < target && target - result >= 8)) {
            produced = result;
            return true;
        }
    }
    produced = best;
    return false;
}

bool patch_package(const uint8_t* input, size_t input_size, std::vector<uint8_t>& output,
                   std::string& error, bool pathway_enabled, bool snowflakes_enabled,
                   bool wind_enabled, bool clouds_enabled, bool pulse_patch_needed,
                   bool pulse_enabled, uint32_t pulse_rgb) {
    static const char magic[] = "FBCLAYPACKAGE01";
    if (!input || input_size < kHeaderSize ||
        std::memcmp(input, magic, sizeof(magic)) != 0) {
        error = "Invalid FBCLAY header";
        return false;
    }
    const uint32_t old_index = read_u32(input + 16);
    if (old_index < kHeaderSize || old_index >= input_size) {
        error = "Invalid FBCLAY index offset";
        return false;
    }

    output.assign(input, input + kHeaderSize);
    size_t cursor = kHeaderSize;
    uint32_t block = 0;
    bool entry_scene = false;
    bool particles = false;
    bool sky_paint_mesh = false;
    bool pathway_light_floor_mesh = false;
    bool pathway_light_sky_mesh = false;
    bool transition_scene = false;
    bool fisheye_dark_texture = false;
    bool fisheye_light_texture = false;
    bool pulse_asset = false;
    bool pulse_instance = false;

    while (cursor < old_index && block < kBlockCount) {
        if (old_index - cursor < 5 || input[cursor] != 0x90) {
            error = "Invalid FBCLAY block marker";
            return false;
        }
        const uint32_t raw_size = read_u32(input + cursor + 1);
        const size_t frame_start = cursor + 5;
        const size_t frame_size = ZSTD_findFrameCompressedSize(
                input + frame_start, old_index - frame_start);
        if (ZSTD_isError(frame_size) || frame_size == 0 ||
            frame_size > old_index - frame_start || raw_size == 0 ||
            raw_size > 64U * 1024U * 1024U) {
            error = "Invalid Zstandard frame";
            return false;
        }

        bool pathway_block = block == kEntrySceneBlock || block == kTransitionSceneBlock ||
                block == kSkyPaintMeshBlock ||
                block == kPathwayLightFloorMeshBlock || block == kPathwayLightSkyMeshBlock;
        bool fisheye_block = block == kFisheyeDarkTextureBlock ||
                block == kFisheyeLightTextureBlock;
        bool change = (pathway_enabled && pathway_block) ||
                ((!snowflakes_enabled || !wind_enabled) && block == kParticlesBlock) ||
                (!clouds_enabled && fisheye_block) ||
                (pulse_patch_needed && block == kPulseAssetBlock) ||
                (!pulse_enabled && block == kEntrySceneBlock);
        if (!change) {
            output.insert(output.end(), input + cursor, input + frame_start + frame_size);
        } else {
            std::vector<uint8_t> raw(raw_size);
            const size_t decoded = ZSTD_decompress(raw.data(), raw.size(),
                    input + frame_start, frame_size);
            if (ZSTD_isError(decoded) || decoded != raw_size) {
                error = "Could not decompress FBCLAY block " + std::to_string(block);
                return false;
            }
            // Kept untouched so a recolouring that cannot be re-encoded can fall back to the
            // stock payload instead of rejecting the whole container.
            const std::vector<uint8_t> stock = raw;
            const bool is_mesh_block = block == kSkyPaintMeshBlock ||
                    block == kPathwayLightFloorMeshBlock ||
                    block == kPathwayLightSkyMeshBlock;
            bool ok = false;
            if (block == kEntrySceneBlock) {
                ok = true;
                if (pathway_enabled) {
                    ok = patch_entry_scene(raw);
                    entry_scene = ok;
                }
                if (ok && !pulse_enabled) {
                    ok = patch_pulse_instance(raw);
                    pulse_instance = ok;
                }
            } else if (block == kTransitionSceneBlock) {
                ok = patch_transition_scene(raw);
                transition_scene = ok;
            } else if (block == kParticlesBlock) {
                ok = patch_particles(raw, snowflakes_enabled, wind_enabled);
                particles = ok;
            } else if (block == kSkyPaintMeshBlock) {
                ok = patch_sky_paint_mesh(raw);
                sky_paint_mesh = ok;
            } else if (block == kPathwayLightFloorMeshBlock) {
                ok = patch_pathway_light_floor_mesh(raw);
                pathway_light_floor_mesh = ok;
            } else if (block == kPathwayLightSkyMeshBlock) {
                ok = patch_pathway_light_sky_mesh(raw);
                pathway_light_sky_mesh = ok;
            } else if (block == kFisheyeDarkTextureBlock || block == kFisheyeLightTextureBlock) {
                ok = patch_fisheye_texture(raw);
                if (block == kFisheyeDarkTextureBlock) fisheye_dark_texture = ok;
                else fisheye_light_texture = ok;
            } else if (block == kPulseAssetBlock) {
                ok = patch_pulse_asset(raw, pulse_enabled, pulse_rgb);
                pulse_asset = ok;
            } else {
                error = "No patch handler for requested FBCLAY block " + std::to_string(block);
                return false;
            }
            if (!ok) {
                error = "Unexpected data in FBCLAY block " + std::to_string(block);
                return false;
            }

            const size_t bound = ZSTD_compressBound(raw.size());
            std::vector<uint8_t> compressed(bound);
            // The frame must keep its original compressed length: the loader validates the
            // container against its own size fields, so a shorter frame shifts every later
            // offset and is rejected with ErrorBadVersion. Padding is only possible in whole
            // skippable frames (8 bytes minimum), so a shortfall below that is a hard error
            // rather than something to paper over.
            size_t compressed_size = 0;
            size_t best_size = 0;
            if (block == kParticlesBlock) {
                size_t produced = 0;
                if (!compress_to_slot(raw.data(), raw.size(), compressed.data(), bound,
                                      frame_size, produced)) {
                    error = "Particle controls do not fit their original Zstd frame";
                    return false;
                }
                compressed_size = produced;
                best_size = produced;
            } else if (block == kEntrySceneBlock) {
                auto fits_original_frame = [&](size_t size) {
                    return !ZSTD_isError(size) &&
                            (size == frame_size ||
                             (size < frame_size && frame_size - size >= 8));
                };
                // A recoloured JSON payload rarely lands on the exact original frame length,
                // and a 1..7 byte shortfall cannot carry a skippable header. Try a spread of
                // levels so at least one candidate is either exact or leaves enough room to
                // pad; the shared padding step below then closes the gap.
                static constexpr int kCandidateLevels[] = {15, 16, 14, 17, 13, 18, 12, 19, 20, 22};
                size_t produced = 0;
                for (const int level : kCandidateLevels) {
                    produced = ZSTD_compress(compressed.data(), bound,
                            raw.data(), raw.size(), level);
                    if (fits_original_frame(produced)) break;
                }
                if (!fits_original_frame(produced)) {
                    if (block == kPathwayLightSkyMeshBlock) {
                        // This colour does not fit the sky mesh slot either. Serve the stock
                        // payload so the other blocks keep their recolouring.
                        raw = stock;
                        produced = 0;
                        for (const int level : kCandidateLevels) {
                            produced = ZSTD_compress(compressed.data(), bound,
                                    raw.data(), raw.size(), level);
                            if (fits_original_frame(produced)) break;
                        }
                        if (fits_original_frame(produced)) {
                            __android_log_print(ANDROID_LOG_INFO, "LSPosed-Bridge",
                                    "HideQuestBloat/Pathway: block %u kept stock colours "
                                    "(target did not fit)", block);
                        }
                    }
                    if (!fits_original_frame(produced)) {
                        // A shortfall below the 8-byte skippable header cannot be padded, so
                        // the block is rejected with exact numbers instead of being misreported.
                        error = "FBCLAY block " + std::to_string(block) +
                                " color patch did not fit original Zstd frame (expected " +
                                std::to_string(frame_size) + ", got " +
                                std::to_string(produced) + ", short by " +
                                std::to_string(produced < frame_size ? frame_size - produced : 0) +
                                " bytes which is too few to pad)";
                        return false;
                    }
                }
                compressed_size = produced;
                best_size = produced;
            } else if (block == kSkyPaintMeshBlock) {
                // Compress with parameters verified on this firmware, then let the shared
                // padding step below fill any shortfall with a skippable frame. Requiring an
                // exact match here rejected every recoloured stream that came out a few
                // bytes short, even though those offsets are perfectly recoverable.
                ZSTD_CCtx* context = ZSTD_createCCtx();
                if (context == nullptr) {
                    error = "Could not allocate Zstd context for sky_paint mesh";
                    return false;
                }
                const int parameters[][2] = {
                    {ZSTD_c_compressionLevel, 20},
                    {ZSTD_c_windowLog, 16},
                    {ZSTD_c_hashLog, 14},
                    {ZSTD_c_chainLog, 16},
                    {ZSTD_c_searchLog, 3},
                    {ZSTD_c_minMatch, 3},
                    {ZSTD_c_strategy, 9}
                };
                bool parameters_ok = true;
                for (const auto& parameter : parameters) {
                    const size_t result = ZSTD_CCtx_setParameter(
                            context, static_cast<ZSTD_cParameter>(parameter[0]), parameter[1]);
                    if (ZSTD_isError(result)) {
                        parameters_ok = false;
                        break;
                    }
                }
                size_t produced = 0;
                if (parameters_ok) {
                    produced = ZSTD_compress2(context, compressed.data(), bound,
                            raw.data(), raw.size());
                }
                ZSTD_freeCCtx(context);
                if (!parameters_ok || ZSTD_isError(produced)) {
                    error = "sky_paint mesh Zstd compression failed";
                    return false;
                }
                if (produced == frame_size ||
                    (produced < frame_size && frame_size - produced >= 8)) {
                    compressed_size = produced;
                }
                // Remember the real size so the shared diagnostics can report the shortfall.
                best_size = produced;
            } else {
                size_t swept = 0;
                if (compress_to_slot(raw.data(), raw.size(), compressed.data(), bound,
                                     frame_size, swept)) {
                    compressed_size = swept;
                } else {
                    best_size = swept;
                }
            }
            if (compressed_size == 0 && is_mesh_block) {
                // This colour does not fit this mesh's slot. Serve the stock payload so the
                // other meshes still get recoloured and the transition keeps working.
                raw = stock;
                error.clear();
                best_size = 0;
                size_t retry_size = 0;
                if (compress_to_slot(raw.data(), raw.size(), compressed.data(), bound,
                                     frame_size, retry_size)) {
                    compressed_size = retry_size;
                }
                if (compressed_size == 0) {
                    error = "Stock FBCLAY block " + std::to_string(block) +
                            " cannot be restored to its original size";
                    return false;
                }
                __android_log_print(ANDROID_LOG_INFO, "LSPosed-Bridge",
                        "HideQuestBloat/Pathway: block %u kept stock colours (target did not fit)",
                        block);
            }
            if (compressed_size == 0) {
                if (best_size > frame_size) {
                    error = "FBCLAY block " + std::to_string(block) +
                            " cannot fit into its original " + std::to_string(frame_size) +
                            " bytes (needs " + std::to_string(best_size) + ")";
                } else {
                    error = "FBCLAY block " + std::to_string(block) + " compresses to " +
                            std::to_string(best_size) + " bytes, " +
                            std::to_string(frame_size - best_size) +
                            " short of " + std::to_string(frame_size) +
                            " which is too few to pad";
                }
                return false;
            }
            const size_t out_at = output.size();
            output.resize(out_at + 5);
            output[out_at] = 0x90;
            write_u32(output.data() + out_at + 1, raw_size);
            output.insert(output.end(), compressed.begin(), compressed.begin() + compressed_size);

            // Pad back to the original frame length with a skippable frame, which zstd
            // decoders ignore. This keeps every later offset and the total size identical
            // to the stock container.
            const size_t padding = frame_size - compressed_size;
            if (padding > 0) {
                if (padding < 8) {
                    error = "FBCLAY block " + std::to_string(block) +
                            " needs " + std::to_string(padding) +
                            " padding bytes, less than a skippable frame header";
                    return false;
                }
                const size_t pad_at = output.size();
                output.resize(pad_at + 8);
                write_u32(output.data() + pad_at, 0x184D2A50u);
                write_u32(output.data() + pad_at + 4, static_cast<uint32_t>(padding - 8));
                output.insert(output.end(), padding - 8, 0x00);
            }
        }
        cursor = frame_start + frame_size;
        ++block;
    }

    if (block != kBlockCount || cursor != old_index ||
        (pathway_enabled && (!entry_scene || !transition_scene || !sky_paint_mesh ||
                !pathway_light_floor_mesh || !pathway_light_sky_mesh)) ||
        ((!snowflakes_enabled || !wind_enabled) && !particles) ||
        (!clouds_enabled && (!fisheye_dark_texture || !fisheye_light_texture)) ||
        (pulse_patch_needed && !pulse_asset) ||
        (!pulse_enabled && !pulse_instance)) {
        error = "FBCLAY block table did not match the expected VrShell build or transition-effect layout";
        return false;
    }

    // With every rewritten frame padded back to its original length, the index stays where
    // it was and the container keeps its exact size. Anything else means the build moved on.
    if (output.size() != old_index) {
        error = "Rebuilt block table is " + std::to_string(output.size()) +
                " bytes but the original index sat at " + std::to_string(old_index);
        return false;
    }

    const uint32_t new_index = static_cast<uint32_t>(output.size());
    write_u32(output.data() + 16, new_index);
    output.insert(output.end(), input + old_index, input + input_size);
    if (output.size() != input_size) {
        error = "Rebuilt container size " + std::to_string(output.size()) +
                " differs from the original " + std::to_string(input_size);
        return false;
    }
    return true;
}

bool is_target_asset(const char* name) {
    return name && std::strstr(name, "com.oculus.vrshell.obb.png") != nullptr;
}

bool is_scene_asset(const char* name) {
    return name && std::strstr(name, "scene.zip") != nullptr;
}

AAsset* hook_open(AAssetManager* manager, const char* filename, int mode) {
    const bool obb = is_target_asset(filename) && g_replacement != nullptr;
    const bool possible_scene = is_scene_asset(filename) && g_scene_replacement != nullptr;
    if (obb || possible_scene) g_asset_requests.fetch_add(1);

    AAsset* asset = g_open ? g_open(manager, filename, mode) : nullptr;
    if (!asset) return nullptr;

    bool scene = false;
    bool intercept = obb;
    if (possible_scene && g_get_length &&
        g_get_length(asset) == kNuxdSceneZipSize) {
        scene = true;
        intercept = true;
    }
    if (intercept) {
        const int n = g_asset_intercepts.fetch_add(1) + 1;
        __android_log_print(ANDROID_LOG_INFO, "LSPosed-Bridge",
                "HideQuestBloat/Pathway: asset open intercepted #%d scene=%d name=%s",
                n, scene ? 1 : 0, filename ? filename : "(null)");
        write_status(scene ? "nuxd_scene_intercepted" : "asset_intercepted");
        std::lock_guard<std::mutex> lock(g_asset_mutex);
        g_cursors[asset] = AssetCursor{0, scene};
        LOGI("intercepted asset open: %s scene=%d", filename ? filename : "(null)", scene ? 1 : 0);
    } else if (possible_scene) {
        const off64_t length = g_get_length ? g_get_length(asset) : -1;
        LOGI("scene.zip request did not match NUX-D size: %lld", static_cast<long long>(length));
    }
    return asset;
}

const void* hook_get_buffer(const AAsset* asset) {
    std::lock_guard<std::mutex> lock(g_asset_mutex);
    auto it = g_cursors.find(const_cast<AAsset*>(asset));
    if (it == g_cursors.end()) return g_get_buffer ? g_get_buffer(asset) : nullptr;
    return it->second.scene ? g_scene_replacement : g_replacement;
}

off64_t hook_get_length(const AAsset* asset) {
    std::lock_guard<std::mutex> lock(g_asset_mutex);
    auto it = g_cursors.find(const_cast<AAsset*>(asset));
    if (it == g_cursors.end()) return g_get_length ? g_get_length(asset) : 0;
    return static_cast<off64_t>(it->second.scene ? g_scene_replacement_size : g_replacement_size);
}

int hook_read(AAsset* asset, void* buffer, size_t count) {
    std::lock_guard<std::mutex> lock(g_asset_mutex);
    auto it = g_cursors.find(asset);
    if (it == g_cursors.end()) return g_read ? g_read(asset, buffer, count) : -1;
    const uint8_t* data = it->second.scene ? g_scene_replacement : g_replacement;
    const size_t size = it->second.scene ? g_scene_replacement_size : g_replacement_size;
    const off64_t left = static_cast<off64_t>(size) - it->second.position;
    if (left <= 0) return 0;
    const size_t n = count < static_cast<size_t>(left) ? count : static_cast<size_t>(left);
    std::memcpy(buffer, data + it->second.position, n);
    it->second.position += static_cast<off64_t>(n);
    return static_cast<int>(n);
}

off64_t hook_remaining(const AAsset* asset) {
    std::lock_guard<std::mutex> lock(g_asset_mutex);
    auto it = g_cursors.find(const_cast<AAsset*>(asset));
    if (it == g_cursors.end()) return g_remaining ? g_remaining(asset) : 0;
    const size_t size = it->second.scene ? g_scene_replacement_size : g_replacement_size;
    const off64_t left = static_cast<off64_t>(size) - it->second.position;
    return left > 0 ? left : 0;
}

off64_t hook_seek_common(AAsset* asset, off64_t offset, int whence, SeekFn original) {
    std::lock_guard<std::mutex> lock(g_asset_mutex);
    auto it = g_cursors.find(asset);
    if (it == g_cursors.end()) return original ? original(asset, offset, whence) : -1;
    const size_t size = it->second.scene ? g_scene_replacement_size : g_replacement_size;
    off64_t base = 0;
    if (whence == SEEK_CUR) base = it->second.position;
    else if (whence == SEEK_END) base = static_cast<off64_t>(size);
    else if (whence != SEEK_SET) return -1;
    const off64_t next = base + offset;
    if (next < 0 || next > static_cast<off64_t>(size)) return -1;
    it->second.position = next;
    return next;
}

off64_t hook_seek64(AAsset* asset, off64_t offset, int whence) {
    return hook_seek_common(asset, offset, whence, g_seek);
}
off64_t hook_seek_legacy(AAsset* asset, off64_t offset, int whence) {
    return hook_seek_common(asset, offset, whence, g_seek_legacy);
}
void hook_close(AAsset* asset) {
    {
        std::lock_guard<std::mutex> lock(g_asset_mutex);
        g_cursors.erase(asset);
    }
    if (g_close) g_close(asset);
}

void* resolve_android(const char* name) {
    static void* android = dlopen("libandroid.so", RTLD_NOW | RTLD_LOCAL);
    return android ? dlsym(android, name) : nullptr;
}

bool resolve_originals() {
    g_open = reinterpret_cast<OpenFn>(resolve_android("AAssetManager_open"));
    g_get_buffer = reinterpret_cast<BufferFn>(resolve_android("AAsset_getBuffer"));
    g_get_length = reinterpret_cast<LengthFn>(resolve_android("AAsset_getLength64"));
    g_read = reinterpret_cast<ReadFn>(resolve_android("AAsset_read"));
    g_remaining = reinterpret_cast<RemainingFn>(resolve_android("AAsset_getRemainingLength64"));
    g_seek = reinterpret_cast<SeekFn>(resolve_android("AAsset_seek64"));
    g_seek_legacy = reinterpret_cast<SeekFn>(resolve_android("AAsset_seek"));
    g_close = reinterpret_cast<CloseFn>(resolve_android("AAsset_close"));
    std::string missing;
    const char* names[] = {"AAssetManager_open", "AAsset_getBuffer", "AAsset_getLength64",
            "AAsset_read", "AAsset_getRemainingLength64", "AAsset_seek64",
            "AAsset_seek", "AAsset_close"};
    void* values[] = {reinterpret_cast<void*>(g_open), reinterpret_cast<void*>(g_get_buffer),
            reinterpret_cast<void*>(g_get_length), reinterpret_cast<void*>(g_read),
            reinterpret_cast<void*>(g_remaining), reinterpret_cast<void*>(g_seek),
            reinterpret_cast<void*>(g_seek_legacy), reinterpret_cast<void*>(g_close)};
    for (size_t i = 0; i < 8; ++i) {
        if (!values[i]) {
            if (!missing.empty()) missing += ",";
            missing += names[i];
        }
    }
    {
        std::lock_guard<std::mutex> lock(g_error_mutex);
        g_resolve_error = missing;
    }
    return missing.empty();
}

bool make_slot_writable(ElfW(Addr)* slot) {
    const long page_size = sysconf(_SC_PAGESIZE);
    if (page_size <= 0) return false;
    const uintptr_t page = reinterpret_cast<uintptr_t>(slot) &
            ~static_cast<uintptr_t>(page_size - 1);
    return mprotect(reinterpret_cast<void*>(page), static_cast<size_t>(page_size),
                    PROT_READ | PROT_WRITE) == 0;
}
void restore_slot_readonly(ElfW(Addr)* slot) {
    const long page_size = sysconf(_SC_PAGESIZE);
    if (page_size <= 0) return;
    const uintptr_t page = reinterpret_cast<uintptr_t>(slot) &
            ~static_cast<uintptr_t>(page_size - 1);
    mprotect(reinterpret_cast<void*>(page), static_cast<size_t>(page_size), PROT_READ);
}
bool replace_slot(ElfW(Addr)* slot, void* replacement) {
    if (!slot || !replacement || !make_slot_writable(slot)) return false;
    *slot = reinterpret_cast<ElfW(Addr)>(replacement);
    restore_slot_readonly(slot);
    return true;
}

int patch_relocations(dl_phdr_info* info, size_t, void*) {
    if (!info || !info->dlpi_name || std::strstr(info->dlpi_name, "libshell.so") == nullptr) return 0;
    g_library_seen.store(true);
    write_status("libshell_found");
    const uintptr_t base = static_cast<uintptr_t>(info->dlpi_addr);
    const ElfW(Dyn)* dynamic = nullptr;
    for (ElfW(Half) i = 0; i < info->dlpi_phnum; ++i) {
        if (info->dlpi_phdr[i].p_type == PT_DYNAMIC) {
            dynamic = reinterpret_cast<const ElfW(Dyn)*>(base + info->dlpi_phdr[i].p_vaddr);
            break;
        }
    }
    if (!dynamic) return 0;

    const ElfW(Sym)* symtab = nullptr;
    const char* strtab = nullptr;
    const void* jmprel = nullptr;
    const void* rela_table = nullptr;
    const void* rel_table = nullptr;
    size_t relasz = 0;
    size_t relsz = 0;
    size_t pltrelsz = 0;
    ElfW(Sword) pltrel = DT_RELA;
    for (const ElfW(Dyn)* d = dynamic; d->d_tag != DT_NULL; ++d) {
        switch (d->d_tag) {
            case DT_SYMTAB: symtab = reinterpret_cast<const ElfW(Sym)*>(base + d->d_un.d_ptr); break;
            case DT_STRTAB: strtab = reinterpret_cast<const char*>(base + d->d_un.d_ptr); break;
            case DT_JMPREL: jmprel = reinterpret_cast<const void*>(base + d->d_un.d_ptr); break;
            case DT_RELA: rela_table = reinterpret_cast<const void*>(base + d->d_un.d_ptr); break;
            case DT_RELASZ: relasz = static_cast<size_t>(d->d_un.d_val); break;
            case DT_REL: rel_table = reinterpret_cast<const void*>(base + d->d_un.d_ptr); break;
            case DT_RELSZ: relsz = static_cast<size_t>(d->d_un.d_val); break;
            case DT_PLTRELSZ: pltrelsz = static_cast<size_t>(d->d_un.d_val); break;
            case DT_PLTREL: pltrel = static_cast<ElfW(Sword)>(d->d_un.d_val); break;
        }
    }
    if (!symtab || !strtab) return 0;

    int patched = 0;
    int matched = 0;
    auto apply = [&](ElfW(Addr) offset, ElfW(Xword) info_value) {
        const auto reloc_type = ELF64_R_TYPE(info_value);
        if (reloc_type != R_AARCH64_JUMP_SLOT && reloc_type != R_AARCH64_GLOB_DAT) return;
        const size_t sym_index = ELF64_R_SYM(info_value);
        const char* name = strtab + symtab[sym_index].st_name;
        void* replacement = nullptr;
        if (std::strcmp(name, "AAssetManager_open") == 0) replacement = reinterpret_cast<void*>(hook_open);
        else if (std::strcmp(name, "AAsset_getBuffer") == 0) replacement = reinterpret_cast<void*>(hook_get_buffer);
        else if (std::strcmp(name, "AAsset_getLength64") == 0) replacement = reinterpret_cast<void*>(hook_get_length);
        else if (std::strcmp(name, "AAsset_read") == 0) replacement = reinterpret_cast<void*>(hook_read);
        else if (std::strcmp(name, "AAsset_getRemainingLength64") == 0) replacement = reinterpret_cast<void*>(hook_remaining);
        else if (std::strcmp(name, "AAsset_seek64") == 0) replacement = reinterpret_cast<void*>(hook_seek64);
        else if (std::strcmp(name, "AAsset_seek") == 0) replacement = reinterpret_cast<void*>(hook_seek_legacy);
        else if (std::strcmp(name, "AAsset_close") == 0) replacement = reinterpret_cast<void*>(hook_close);
        if (!replacement) return;
        ++matched;
        g_imports_seen.fetch_add(1);
        auto* slot = reinterpret_cast<ElfW(Addr)*>(base + offset);
        if (replace_slot(slot, replacement)) {
            ++patched;
            g_slots_patched.fetch_add(1);
            LOGI("patched libshell import %s (reloc type %u)", name, static_cast<unsigned>(reloc_type));
        } else LOGE("could not patch GOT slot for %s", name);
    };

    // Scan both .rela.dyn/.rel.dyn and the PLT table. AAsset imports may be GLOB_DAT
    // when the library is built with -fno-plt, not only JUMP_SLOT entries.
    if (rela_table && relasz) {
        const auto* entries = static_cast<const ElfW(Rela)*>(rela_table);
        for (size_t i = 0; i < relasz / sizeof(ElfW(Rela)); ++i) apply(entries[i].r_offset, entries[i].r_info);
    }
    if (rel_table && relsz) {
        const auto* entries = static_cast<const ElfW(Rel)*>(rel_table);
        for (size_t i = 0; i < relsz / sizeof(ElfW(Rel)); ++i) apply(entries[i].r_offset, entries[i].r_info);
    }
    if (jmprel && pltrelsz) {
        if (pltrel == DT_RELA) {
            const auto* entries = static_cast<const ElfW(Rela)*>(jmprel);
            for (size_t i = 0; i < pltrelsz / sizeof(ElfW(Rela)); ++i) apply(entries[i].r_offset, entries[i].r_info);
        } else if (pltrel == DT_REL) {
            const auto* entries = static_cast<const ElfW(Rel)*>(jmprel);
            for (size_t i = 0; i < pltrelsz / sizeof(ElfW(Rel)); ++i) apply(entries[i].r_offset, entries[i].r_info);
        }
    }
    g_imports_seen.store(matched);
    g_slots_patched.store(patched);
    // The supplied Quest 3S VrShell libshell.so imports eight hooked AAsset functions:
    // open, getBuffer, getLength64, close, read, getRemainingLength64, seek and seek64.
    // Require every import actually present in this build before declaring the hook ready.
    constexpr int kExpectedImports = 8;
    if (matched == kExpectedImports && patched == kExpectedImports) {
        LOGI("libshell pathway asset hooks installed (%d/%d GOT entries)", patched, matched);
        g_patched.store(true);
        g_worker_state.store(3);
        write_status("hooks_installed");
    } else {
        const int report = ++g_incomplete_reports;
        if (report == 1 || report % 50 == 0) {
            LOGE("incomplete libshell hook patch: matched=%d patched=%d expected=8; retrying",
                    matched, patched);
        }
        write_status(matched == 0 ? "libshell_found_no_matching_imports"
                                  : "libshell_hooks_incomplete");
    }
    return 1;
}

/**
 * Hands the replacement to the interceptor directly from a Java byte[].
 *
 * <p>The buffer is owned by the JNI layer after this call and lives as long as the process,
 * so the hooks can keep serving it without copying. The header is validated here for the
 * same reason {@link load_replacement} validates a mapped file: a wrong buffer must never
 * reach the asset hooks.
 */
bool set_replacement_buffer(const uint8_t* data, size_t size) {
    if (data == nullptr || size < 64) return false;
    static const char magic[] = "FBCLAYPACKAGE01";
    if (std::memcmp(data, magic, sizeof(magic)) != 0) {
        LOGE("replacement buffer has invalid FBCLAY header");
        return false;
    }
    g_replacement = data;
    g_replacement_size = size;
    LOGI("replacement FBCLAY adopted from memory (%zu bytes)", g_replacement_size);
    write_status("replacement_loaded");
    return true;
}

bool load_replacement() {
    if (g_replacement || g_scene_replacement) return true;
    // Android may expose the same app data through different aliases/namespaces.
    // Try the configured path plus canonical /data/data and proc-root aliases.
    std::vector<std::string> candidates;
    candidates.push_back(g_replacement_path);
    const std::string user_prefix = "/data/user/0/";
    if (g_replacement_path.compare(0, user_prefix.size(), user_prefix) == 0) {
        candidates.push_back("/data/data/" + g_replacement_path.substr(user_prefix.size()));
    }
    candidates.push_back("/proc/self/root" + g_replacement_path);
    if (g_replacement_path.compare(0, user_prefix.size(), user_prefix) == 0) {
        candidates.push_back("/proc/self/root/data/data/" + g_replacement_path.substr(user_prefix.size()));
    }
    int fd = -1;
    std::string opened_path;
    int last_errno = ENOENT;
    for (const auto& candidate : candidates) {
        fd = open(candidate.c_str(), O_RDONLY | O_CLOEXEC);
        if (fd >= 0) { opened_path = candidate; break; }
        last_errno = errno;
    }
    if (fd < 0) {
        const int failures = ++g_open_failures;
        // The watcher retries while VrShell loads; don't flood logcat every 100 ms.
        if (failures == 1 || failures % 50 == 0) {
            LOGE("cannot open replacement after %d attempts; path='%s' last_errno=%d (%s)",
                    failures, g_replacement_path.c_str(), last_errno, std::strerror(last_errno));
        }
        return false;
    }
    LOGI("replacement opened through '%s'", opened_path.c_str());
    struct stat st {};
    if (fstat(fd, &st) != 0 || st.st_size < 64) { close(fd); return false; }
    void* mapped = mmap(nullptr, static_cast<size_t>(st.st_size), PROT_READ, MAP_PRIVATE, fd, 0);
    close(fd);
    if (mapped == MAP_FAILED) return false;
    static const char magic[] = "FBCLAYPACKAGE01";
    if (std::memcmp(mapped, magic, sizeof(magic)) != 0) {
        munmap(mapped, static_cast<size_t>(st.st_size));
        LOGE("replacement file has invalid FBCLAY header");
        return false;
    }
    g_replacement = static_cast<const uint8_t*>(mapped);
    g_replacement_size = static_cast<size_t>(st.st_size);
    LOGI("replacement FBCLAY loaded (%zu bytes)", g_replacement_size);
    write_status("replacement_loaded");
    return true;
}

void* worker(void*) {
    g_worker_state.store(1);
    write_status("watcher_started");
    for (int attempt = 0; attempt < 600 && !g_patched.load(); ++attempt) {
        const bool replacement_ready = (g_replacement || g_scene_replacement) || load_replacement();
        if (replacement_ready) {
            if (resolve_originals()) {
                g_worker_state.store(1);
                dl_iterate_phdr(patch_relocations, nullptr);
            } else {
                g_worker_state.store(2);
                const int failures = ++g_resolve_failures;
                if (failures == 1 || failures % 50 == 0) {
                    std::string missing;
                    {
                        std::lock_guard<std::mutex> lock(g_error_mutex);
                        missing = g_resolve_error;
                    }
                    LOGE("libandroid AAsset symbols unresolved (attempt %d): %s",
                            failures, missing.c_str());
                    __android_log_print(ANDROID_LOG_INFO, "LSPosed-Bridge",
                            "HideQuestBloat/Pathway: unresolved libandroid symbols: %s",
                            missing.c_str());
                }
            }
        }
        if (!g_patched.load()) usleep(100000);
    }
    if (!g_patched.load()) {
        g_worker_state.store(4);
        LOGE("timed out waiting for libshell.so or required AAsset hooks");
        write_status("timeout_no_hooks");
        __android_log_print(ANDROID_LOG_INFO, "LSPosed-Bridge",
                "HideQuestBloat/Pathway: timeout; library_seen=%d imports=%d patched=%d resolve_failures=%d",
                g_library_seen.load() ? 1 : 0, g_imports_seen.load(),
                g_slots_patched.load(), g_resolve_failures.load());
    }
    return nullptr;
}

} // namespace

extern "C" JNIEXPORT void JNICALL
Java_dev_hidequestbloat_VrshellPathway_nativeSetLogging(JNIEnv*, jclass, jboolean enabled) {
    g_logging.store(enabled == JNI_TRUE);
}

/**
 * Chooses the RGB written into every recoloured vertex.
 *
 * <p>Called before patching, so the value applies to the FBCLAY rebuild in the same session.
 * Out-of-range values are ignored and the previous colour stays in effect.
 */
extern "C" JNIEXPORT void JNICALL
Java_dev_hidequestbloat_VrshellPathway_nativeSetTargetColor(JNIEnv*, jclass, jint rgb) {
    if (rgb < 0 || rgb > 0xFFFFFF) return;
    g_target_rgb[0] = static_cast<uint8_t>((rgb >> 16) & 0xFF);
    g_target_rgb[1] = static_cast<uint8_t>((rgb >> 8) & 0xFF);
    g_target_rgb[2] = static_cast<uint8_t>(rgb & 0xFF);
    __android_log_print(ANDROID_LOG_INFO, "LSPosed-Bridge",
            "HideQuestBloat/Pathway: target colour #%06X", rgb & 0xFFFFFF);
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_hidequestbloat_VrshellPathway_nativeGetStatus(JNIEnv* env, jclass) {
    std::string detail;
    {
        std::lock_guard<std::mutex> lock(g_error_mutex);
        detail = g_resolve_error;
        if (!g_last_error.empty()) {
            if (!detail.empty()) detail += "; ";
            detail += "patch_error=" + g_last_error;
        }
    }
    char buffer[768];
    std::snprintf(buffer, sizeof(buffer),
            "state=%d library_seen=%d imports_seen=%d slots_patched=%d asset_requests=%d asset_intercepts=%d resolve_failures=%d replacement_loaded=%d detail=%s",
            g_worker_state.load(), g_library_seen.load() ? 1 : 0,
            g_imports_seen.load(), g_slots_patched.load(), g_asset_requests.load(),
            g_asset_intercepts.load(), g_resolve_failures.load(),
            (g_replacement || g_scene_replacement) ? 1 : 0, detail.c_str());
    return env->NewStringUTF(buffer);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_hidequestbloat_VrshellPathway_nativePatchPackage(
        JNIEnv* env, jclass, jbyteArray source, jboolean pathway_enabled, jboolean snowflakes_enabled,
        jboolean wind_enabled, jboolean clouds_enabled, jboolean pulse_patch_needed, jboolean pulse_enabled,
        jint pulse_rgb) {
    if (!source) return nullptr;
    const jsize length = env->GetArrayLength(source);
    if (length <= 0) return nullptr;
    std::vector<uint8_t> input(static_cast<size_t>(length));
    env->GetByteArrayRegion(source, 0, length, reinterpret_cast<jbyte*>(input.data()));
    if (env->ExceptionCheck()) return nullptr;

    std::vector<uint8_t> output;
    std::string error;
    if (pulse_rgb < 0 || pulse_rgb > 0xFFFFFF) return nullptr;
    if (!patch_package(input.data(), input.size(), output, error,
                       pathway_enabled == JNI_TRUE, snowflakes_enabled == JNI_TRUE,
                       wind_enabled == JNI_TRUE, clouds_enabled == JNI_TRUE,
                       pulse_patch_needed == JNI_TRUE, pulse_enabled == JNI_TRUE,
                       static_cast<uint32_t>(pulse_rgb))) {
        LOGE("FBCLAY patch failed: %s", error.c_str());
        // The module log is the only reliable channel here: logcat is rewritten by the
        // shell's own log buffer, and the reason is what makes a rejection diagnosable.
        __android_log_print(ANDROID_LOG_INFO, "LSPosed-Bridge",
                            "HideQuestBloat/Pathway: FBCLAY rejected: %s", error.c_str());
        // Publish the reason so Java can report it through LogGate as well.
        { std::lock_guard<std::mutex> lock(g_error_mutex); g_last_error = error; }
        return nullptr;
    }
    if (output.size() > static_cast<size_t>(std::numeric_limits<jsize>::max())) return nullptr;
    jbyteArray result = env->NewByteArray(static_cast<jsize>(output.size()));
    if (!result) return nullptr;
    env->SetByteArrayRegion(result, 0, static_cast<jsize>(output.size()),
                            reinterpret_cast<const jbyte*>(output.data()));
    return env->ExceptionCheck() ? nullptr : result;
}

extern "C" JNIEXPORT void JNICALL
Java_dev_hidequestbloat_VrshellPathway_nativeInstall(JNIEnv* env, jclass, jstring path) {
    if (g_started.exchange(true)) return;
    const char* value = env->GetStringUTFChars(path, nullptr);
    if (!value) { g_started.store(false); return; }
    g_replacement_path.assign(value);
    env->ReleaseStringUTFChars(path, value);
    pthread_t thread;
    const int rc = pthread_create(&thread, nullptr, worker, nullptr);
    if (rc != 0) {
        LOGE("pthread_create failed: %d", rc);
        g_started.store(false);
        return;
    }
    pthread_detach(thread);
    LOGI("native pathway override watcher started");
}

/**
 * In-process entry point: adopt the patched container from memory and start the watcher.
 *
 * <p>Nothing is read from disk and no other process is involved, so this cannot stall the
 * shell. The watcher still waits for libshell.so to map before it patches relocations.
 */
extern "C" JNIEXPORT jboolean JNICALL
Java_dev_hidequestbloat_VrshellPathway_nativeInstallBuffer(JNIEnv* env, jclass,
                                                           jbyteArray replacement) {
    if (replacement == nullptr) return JNI_FALSE;
    const jsize length = env->GetArrayLength(replacement);
    if (length < 64) {
        LOGE("replacement buffer too small: %d bytes", length);
        return JNI_FALSE;
    }
    // The hooks serve this buffer for the lifetime of the process, so it is copied into a
    // native allocation that Java never frees.
    auto* owned = static_cast<uint8_t*>(std::malloc(static_cast<size_t>(length)));
    if (owned == nullptr) {
        LOGE("could not allocate %d bytes for the replacement", length);
        return JNI_FALSE;
    }
    env->GetByteArrayRegion(replacement, 0, length, reinterpret_cast<jbyte*>(owned));
    if (env->ExceptionCheck()) {
        std::free(owned);
        return JNI_FALSE;
    }
    if (!set_replacement_buffer(owned, static_cast<size_t>(length))) {
        std::free(owned);
        return JNI_FALSE;
    }
    // The Java caller starts the watcher only after every requested replacement
    // buffer has been installed, avoiding a race with the first scene/OBB open.
    LOGI("FBCLAY replacement buffer staged");
    return JNI_TRUE;
}

/** Installs the pre-patched NUX-D scene.zip as a second independent asset replacement. */
extern "C" JNIEXPORT jboolean JNICALL
Java_dev_hidequestbloat_VrshellPathway_nativeInstallSceneBuffer(
        JNIEnv* env, jclass, jbyteArray replacement) {
    if (replacement == nullptr) return JNI_FALSE;
    const jsize length = env->GetArrayLength(replacement);
    if (length < 1024 * 1024) {
        LOGE("NUX-D scene replacement is unexpectedly small: %d bytes", length);
        return JNI_FALSE;
    }
    if (g_scene_replacement != nullptr) return JNI_TRUE;

    auto* owned = static_cast<uint8_t*>(std::malloc(static_cast<size_t>(length)));
    if (owned == nullptr) return JNI_FALSE;
    env->GetByteArrayRegion(replacement, 0, length, reinterpret_cast<jbyte*>(owned));
    if (env->ExceptionCheck()) {
        std::free(owned);
        return JNI_FALSE;
    }
    g_scene_replacement = owned;
    g_scene_replacement_size = static_cast<size_t>(length);
    LOGI("NUX-D scene replacement adopted from memory (%zu bytes)", g_scene_replacement_size);
    write_status("nuxd_scene_replacement_loaded");

    LOGI("NUX-D scene replacement buffer staged");
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_hidequestbloat_VrshellPathway_nativeStartWatcher(JNIEnv*, jclass) {
    if (g_started.exchange(true)) return JNI_TRUE;
    pthread_t thread;
    const int rc = pthread_create(&thread, nullptr, worker, nullptr);
    if (rc != 0) {
        LOGE("pthread_create failed for asset watcher: %d", rc);
        g_started.store(false);
        return JNI_FALSE;
    }
    pthread_detach(thread);
    LOGI("in-process asset replacement watcher started");
    return JNI_TRUE;
}
