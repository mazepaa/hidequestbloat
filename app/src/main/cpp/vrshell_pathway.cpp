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
uint8_t g_target_rgb[3] = {0xF5, 0x00, 0x10};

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
std::unordered_map<AAsset*, off64_t> g_cursors;
const uint8_t* g_replacement = nullptr;
size_t g_replacement_size = 0;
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
            g_replacement ? 1 : 0);
}

constexpr size_t kHeaderSize = 24;
constexpr uint32_t kBlockCount = 274;
constexpr uint32_t kEntrySceneBlock = 13;
constexpr uint32_t kParticlesBlock = 242;
constexpr uint32_t kSkyPaintMeshBlock = 179;
constexpr uint32_t kPathwayLightFloorMeshBlock = 157;
constexpr uint32_t kPathwayLightSkyMeshBlock = 226;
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

    // Bright diagnostic red #F50010 is written into this mesh; compression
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
    // Bright diagnostic red #F50010 recompresses to this block's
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

bool patch_entry_scene(std::vector<uint8_t>& raw, bool show_pathway_light_sky) {
    // Keep the material tint neutral white: the selected RGB is written into the
    // three Pathway_1p meshes below. A coloured multiplier here would skew every preset.
    std::string source(raw.begin(), raw.end());
    const std::string original =
            R"("x":0.4000000059604645,"y":0.10000000149011612,"z":0.5,"w":0.0)";
    // Same 62-byte span as the original JSON, preserving the scene block's byte layout.
    const std::string replacement =
            R"("x":1.0000000000000000,"y":1.0000000000000000,"z":1.00,"w":0.0)";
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
    const std::string hidden_scale =
            R"("localScale":{"x":0.0000000000000000,"y":0.0,"z":0.0000000000000000})";
    const std::string& selected_scale = show_pathway_light_sky
            ? normalized_scale : hidden_scale;
    if (selected_scale.size() != normalized_scale.size()) return false;
    std::memcpy(raw.data() + scale_at, selected_scale.data(), selected_scale.size());

    return true;
}

bool try_collapse_entry_sky(std::vector<uint8_t>& raw) {
    // Collapse the lower sky_paint entity. This is optional when only its own
    // switch is off, but required when the upper-dome master switch is off too.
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
        (next_entity != std::string::npos && scale_at > next_entity) ||
        source.find(original_scale, scale_at + original_scale.size()) != std::string::npos) return false;
    std::memcpy(raw.data() + scale_at, collapsed_scale.data(), collapsed_scale.size());
    return true;
}

bool set_particle_group_scale(std::string& source, const char* name, bool enabled) {
    const std::string marker = std::string("\"name\":\"") + name + "\"";
    const size_t entity = source.find(marker);
    if (entity == std::string::npos ||
        source.find(marker, entity + marker.size()) != std::string::npos) return false;

    const size_t next_entity = source.find("{\"id\":", entity + marker.size());
    const std::string scale = "\"localScale\":{\"x\":1.0,\"y\":1.0,\"z\":1.0}";
    const size_t found = source.find(scale, entity);
    if (found == std::string::npos ||
        (next_entity != std::string::npos && found > next_entity) ||
        source.find(scale, found + scale.size()) < next_entity) return false;

    const std::string replacement = enabled
            ? scale
            : "\"localScale\":{\"x\":0,\"y\":0,\"z\":0}";
    source.replace(found, scale.size(), replacement);
    return true;
}

bool patch_particles(std::vector<uint8_t>& raw, int effects) {
    // Block 242: the two sphere groups and wind are independently user-configurable.
    // Bit 0 = particles_group1, bit 1 = particles_group2, bit 2 = wind_group.
    std::string source(raw.begin(), raw.end());
    const bool snow = (effects & 1) != 0;
    if (!set_particle_group_scale(source, "particles_group1", snow) ||
        !set_particle_group_scale(source, "particles_group2", snow) ||
        !set_particle_group_scale(source, "wind_group", (effects & 2) != 0)) return false;
    // These are exact integer-valued JSON numbers. Shortening their spelling preserves
    // every transform value while making room in the fixed-size FBCLAY Zstd frame.
    const std::pair<const char*, const char*> compact_zeroes[] = {
        {":0.0,", ":0,"}, {":0.0}", ":0}"},
        {":-0.0,", ":0,"}, {":-0.0}", ":0}"}
    };
    auto compact_tokens = [&](const std::pair<const char*, const char*>* pairs, size_t count) {
        for (size_t i = 0; i < count; ++i) {
            size_t at = 0;
            const std::string from(pairs[i].first);
            const std::string to(pairs[i].second);
            while ((at = source.find(from, at)) != std::string::npos) {
                source.replace(at, from.size(), to);
                at += to.size();
            }
        }
    };
    compact_tokens(compact_zeroes, sizeof(compact_zeroes) / sizeof(compact_zeroes[0]));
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
    struct Preset {
        int level;
        int window_log;
        int chain_log;
        int strategy;
        int hash_log = 0;
        int search_log = 0;
        int min_match = 0;
    };
    static constexpr Preset kPresets[] = {
            {19, 14, 10, 9}, {19, 13, 10, 9}, {19, 15, 10, 9}, {19, 16, 10, 9},
            {20, 14, 10, 9}, {20, 15, 10, 9},
            {19, 0, 0, 9}, {19, 0, 12, 9}, {19, 16, 0, 9},
            {20, 0, 0, 0},   {20, 0, 0, 0}, {15, 0, 0, 0},  {9, 0, 0, 0},
            {3, 0, 0, 0},    {22, 0, 0, 0},
            // Verified on the supplied Quest 3S block 242 after independent effect toggles.
            {22, 18, 18, 8, 17, 5, 4},
    };
    bool any = false;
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
                    {ZSTD_c_hashLog, preset.hash_log},
                    {ZSTD_c_searchLog, preset.search_log},
                    {ZSTD_c_minMatch, preset.min_match},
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
        any = true;
    }
    produced = best;
    return any ? false : false;
}

/**
 * Hides the pulse mesh by removing its mesh component.
 *
 * <p>The pulse entity in the entry scene has only a transform and a
 * MeshPlatformComponent — no localScale — so collapsing it the way particles are hidden is
 * not possible. Dropping the mesh component stops the renderer from drawing it while the
 * entity itself stays in the scene graph.
 *
 * <p>This is a deliberate size reduction: the block's Zstd frame is rewritten a little
 * smaller and the shared padding step fills the shortfall with a skippable frame.
 */
bool hide_pulse_entity(std::vector<uint8_t>& raw) {
    std::string source(raw.begin(), raw.end());
    const std::string marker = R"("name":"pulse")";
    const size_t entity = source.find(marker);
    if (entity == std::string::npos ||
        source.find(marker, entity + marker.size()) != std::string::npos) return false;

    const size_t next_entity = source.find(R"({"id":)", entity + marker.size());
    const size_t limit = next_entity == std::string::npos ? source.size() : next_entity;

    const std::string mesh_class = R"("class":"horizon::platform_api::MeshPlatformComponent")";
    const size_t start = source.find(mesh_class, entity);
    if (start == std::string::npos || start > limit) return false;

    // Walk back to the "{" that opens the component object holding this class field.
    size_t open = start;
    while (open > entity && source[open] != '{') --open;
    if (source[open] != '{') return false;

    // Find the matching close brace of that object.
    int depth = 0;
    size_t close = open;
    bool in_string = false;
    for (; close < source.size(); ++close) {
        const char c = source[close];
        if (c == '"' && (close == 0 || source[close - 1] != '\\')) in_string = !in_string;
        if (in_string) continue;
        if (c == '{') ++depth;
        else if (c == '}') {
            --depth;
            if (depth == 0) break;
        }
    }
    if (close >= source.size() || close > limit) return false;

    // Remove the object plus a trailing comma so the array stays valid JSON.
    size_t end = close + 1;
    while (end < source.size() && (source[end] == ',' )) {
        ++end;
        break;
    }
    size_t begin = open;
    while (begin > entity && (source[begin - 1] == ',' || source[begin - 1] == ' ')) --begin;

    source.erase(begin, end - begin);
    raw.assign(source.begin(), source.end());
    return true;
}

bool patch_package(const uint8_t* input, size_t input_size, std::vector<uint8_t>& output,
                   std::string& error, int effects) {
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
    bool pulse = false;

    while (cursor < old_index && block < kBlockCount) {
        if (old_index - cursor < 5 || input[cursor] != 0x90) {
            error = "Invalid FBCLAY block marker";
            return false;
        }
        uint32_t raw_size = read_u32(input + cursor + 1);
        const size_t frame_start = cursor + 5;
        const size_t frame_size = ZSTD_findFrameCompressedSize(
                input + frame_start, old_index - frame_start);
        if (ZSTD_isError(frame_size) || frame_size == 0 ||
            frame_size > old_index - frame_start || raw_size == 0 ||
            raw_size > 64U * 1024U * 1024U) {
            error = "Invalid Zstandard frame";
            return false;
        }

        bool change = block == kEntrySceneBlock || block == kParticlesBlock ||
                block == kSkyPaintMeshBlock || block == kPathwayLightFloorMeshBlock ||
                block == kPathwayLightSkyMeshBlock;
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
            std::vector<uint8_t> entry_scene_fallback;
            bool collapse_sky_paint = false;
            // Clouds cover the sky dome and the sky_paint layer; pulse hides its own mesh.
            const bool clouds_on = (effects & 4) != 0;
            if (block == kEntrySceneBlock) {
                ok = patch_entry_scene(raw, clouds_on);
                if (ok) {
                    // The pulse edit is the only entry-scene change that shortens the
                    // payload; that headroom is what lets a recoloured scene still fit.
                    if ((effects & 8) == 0) {
                        pulse = hide_pulse_entity(raw);
                        LOGI("pulse removed: %d", pulse ? 1 : 0);
                    }
                    entry_scene_fallback = raw;
                    if (!clouds_on) {
                        collapse_sky_paint = try_collapse_entry_sky(raw);
                        if (!collapse_sky_paint) {
                            error = "Could not collapse the sky_paint layer";
                            ok = false;
                        }
                    }
                }
                entry_scene = ok;
                if (ok) {
                    LOGI("entry scene applied: clouds=%d sky_paint=%d",
                            clouds_on ? 1 : 0, collapse_sky_paint ? 0 : 1);
                }
            } else if (block == kParticlesBlock) {
                ok = patch_particles(raw, effects);
                particles = ok;
            } else if (block == kSkyPaintMeshBlock) {
                ok = patch_sky_paint_mesh(raw);
                sky_paint_mesh = ok;
            } else if (block == kPathwayLightFloorMeshBlock) {
                ok = patch_pathway_light_floor_mesh(raw);
                pathway_light_floor_mesh = ok;
            } else {
                ok = patch_pathway_light_sky_mesh(raw);
                pathway_light_sky_mesh = ok;
            }
            if (!ok) {
                if (error.empty()) {
                    error = "Unexpected data in FBCLAY block " + std::to_string(block);
                }
                return false;
            }
            // Particle JSON may use shorter equivalent numeric literals; keep the per-block
            // decompressed-size field synchronized with the rebuilt payload.
            raw_size = static_cast<uint32_t>(raw.size());

            const size_t bound = ZSTD_compressBound(raw.size());
            std::vector<uint8_t> compressed(bound);
            // The frame must keep its original compressed length: the loader validates the
            // container against its own size fields, so a shorter frame shifts every later
            // offset and is rejected with ErrorBadVersion. Padding is only possible in whole
            // skippable frames (8 bytes minimum), so a shortfall below that is a hard error
            // rather than something to paper over.
            size_t compressed_size = 0;
            size_t best_size = 0;
            if (block == kEntrySceneBlock) {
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
                if (collapse_sky_paint && !fits_original_frame(produced)) {
                    // If the optional floor-layer edit does not fit, keep the selected
                    // upper-dome state and fall back to the scene without that floor edit.
                    // The pulse edit is re-applied so the revert never resurrects it.
                    raw.swap(entry_scene_fallback);
                    if ((effects & 8) == 0) {
                        pulse = hide_pulse_entity(raw);
                        LOGI("pulse removed after sky_paint revert: %d", pulse ? 1 : 0);
                    }
                    for (const int level : kCandidateLevels) {
                        produced = ZSTD_compress(compressed.data(), bound,
                                raw.data(), raw.size(), level);
                        if (fits_original_frame(produced)) break;
                    }
                    collapse_sky_paint = false;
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
        !entry_scene || !particles || !sky_paint_mesh || !pathway_light_floor_mesh ||
        !pathway_light_sky_mesh) {
        error = "FBCLAY block table did not match the expected VrShell build";
        return false;
    }
    if ((effects & 8) == 0 && !pulse) {
        error = "Could not remove the pulse mesh from the entry scene";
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

AAsset* hook_open(AAssetManager* manager, const char* filename, int mode) {
    if (is_target_asset(filename)) g_asset_requests.fetch_add(1);
    AAsset* asset = g_open ? g_open(manager, filename, mode) : nullptr;
    if (asset && is_target_asset(filename)) {
        const int n = g_asset_intercepts.fetch_add(1) + 1;
        if (n <= 3) __android_log_print(ANDROID_LOG_INFO, "LSPosed-Bridge",
                "HideQuestBloat/Pathway: OBB open intercepted #%d (%s)", n, filename);
        write_status("asset_intercepted");
        std::lock_guard<std::mutex> lock(g_asset_mutex);
        g_cursors[asset] = 0;
        LOGI("intercepted asset open: %s", filename);
    }
    return asset;
}

const void* hook_get_buffer(const AAsset* asset) {
    {
        std::lock_guard<std::mutex> lock(g_asset_mutex);
        if (g_cursors.find(const_cast<AAsset*>(asset)) != g_cursors.end()) return g_replacement;
    }
    return g_get_buffer ? g_get_buffer(asset) : nullptr;
}

off64_t hook_get_length(const AAsset* asset) {
    {
        std::lock_guard<std::mutex> lock(g_asset_mutex);
        if (g_cursors.find(const_cast<AAsset*>(asset)) != g_cursors.end())
            return static_cast<off64_t>(g_replacement_size);
    }
    return g_get_length ? g_get_length(asset) : 0;
}

int hook_read(AAsset* asset, void* buffer, size_t count) {
    std::lock_guard<std::mutex> lock(g_asset_mutex);
    auto it = g_cursors.find(asset);
    if (it == g_cursors.end()) return g_read ? g_read(asset, buffer, count) : -1;
    const off64_t left = static_cast<off64_t>(g_replacement_size) - it->second;
    if (left <= 0) return 0;
    const size_t n = count < static_cast<size_t>(left) ? count : static_cast<size_t>(left);
    std::memcpy(buffer, g_replacement + it->second, n);
    it->second += static_cast<off64_t>(n);
    return static_cast<int>(n);
}

off64_t hook_remaining(const AAsset* asset) {
    {
        std::lock_guard<std::mutex> lock(g_asset_mutex);
        auto it = g_cursors.find(const_cast<AAsset*>(asset));
        if (it != g_cursors.end()) {
            const off64_t left = static_cast<off64_t>(g_replacement_size) - it->second;
            return left > 0 ? left : 0;
        }
    }
    return g_remaining ? g_remaining(asset) : 0;
}

off64_t hook_seek_common(AAsset* asset, off64_t offset, int whence, SeekFn original) {
    std::lock_guard<std::mutex> lock(g_asset_mutex);
    auto it = g_cursors.find(asset);
    if (it == g_cursors.end()) return original ? original(asset, offset, whence) : -1;
    off64_t base = 0;
    if (whence == SEEK_CUR) base = it->second;
    else if (whence == SEEK_END) base = static_cast<off64_t>(g_replacement_size);
    else if (whence != SEEK_SET) return -1;
    const off64_t next = base + offset;
    if (next < 0 || next > static_cast<off64_t>(g_replacement_size)) return -1;
    it->second = next;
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
    if (g_replacement) return true;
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
        const bool replacement_ready = load_replacement();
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
            g_replacement ? 1 : 0, detail.c_str());
    return env->NewStringUTF(buffer);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_hidequestbloat_VrshellPathway_nativePatchPackage(
        JNIEnv* env, jclass, jbyteArray source, jint effects) {
    if (!source) return nullptr;
    const jsize length = env->GetArrayLength(source);
    if (length <= 0) return nullptr;
    std::vector<uint8_t> input(static_cast<size_t>(length));
    env->GetByteArrayRegion(source, 0, length, reinterpret_cast<jbyte*>(input.data()));
    if (env->ExceptionCheck()) return nullptr;

    std::vector<uint8_t> output;
    std::string error;
    if (!patch_package(input.data(), input.size(), output, error, static_cast<int>(effects))) {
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
    if (g_started.exchange(true)) return JNI_TRUE;

    pthread_t thread;
    const int rc = pthread_create(&thread, nullptr, worker, nullptr);
    if (rc != 0) {
        LOGE("pthread_create failed: %d", rc);
        g_started.store(false);
        return JNI_FALSE;
    }
    pthread_detach(thread);
    LOGI("in-process pathway override watcher started");
    return JNI_TRUE;
}
