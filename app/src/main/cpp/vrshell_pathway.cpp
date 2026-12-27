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
#include <limits>
#include <zstd.h>

#define LOG_TAG "HideQuestBloat/Pathway"
static std::atomic<bool> g_logging{false};
#define LOGI(...) do { if (g_logging.load()) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__); } while (0)
#define LOGW(...) do { if (g_logging.load()) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__); } while (0)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

extern "C" int32_t hqb_validate_fbclay_header(const uint8_t* data, size_t len, uint32_t* index_out);
extern "C" int32_t hqb_recolour_mesh(uint8_t* data, size_t len, size_t expected_len,
        size_t colour_offset, size_t vertex_count, size_t stride,
        uint8_t red, uint8_t green, uint8_t blue);
extern "C" int32_t hqb_patch_entry_scene(uint8_t* data, size_t len);
extern "C" int32_t hqb_patch_transition_scene(uint8_t* data, size_t len);
extern "C" int32_t hqb_patch_particle_effects(uint8_t* data, size_t len,
        uint8_t snowflakes_disabled, uint8_t wind_disabled);
extern "C" int32_t hqb_library_tap_decision(uint64_t root, uint64_t now_ms);
extern "C" void hqb_library_tap_reset(uint64_t root);
extern "C" uint64_t hqb_library_double_tap_timeout_ms();
extern "C" uint64_t hqb_library_hold_timeout_ms();
extern "C" float hqb_library_touch_slop(float platform_slop, float density);
extern "C" int32_t hqb_library_hold_begin(uint64_t root, uint64_t now_ms, float x, float y);
extern "C" int32_t hqb_library_hold_move(uint64_t root, float x, float y, float slop);
extern "C" void hqb_library_hold_end(uint64_t root);
extern "C" int32_t hqb_library_hold_expired(uint64_t root, uint64_t now_ms);
extern "C" int32_t hqb_library_was_recently_held(uint64_t root, uint64_t now_ms);
extern "C" int32_t hqb_is_library_hidden_id(const uint8_t* data, size_t len);
struct HqbDockLayout {
    int32_t content_width;
    int32_t panel_width;
    int32_t center_shift;
};
struct HqbStringView {
    const uint8_t* data;
    size_t len;
};
extern "C" int32_t hqb_group_task_candidates(const HqbStringView* packages,
        const int32_t* task_ids, size_t count, int32_t* group_out, uint32_t* group_count_out);
extern "C" uint8_t hqb_is_hidden_package(const uint8_t* value, size_t len);
extern "C" uint8_t hqb_contains_hidden_package(const uint8_t* value, size_t len);
extern "C" uint8_t hqb_is_lightning_package(const uint8_t* value, size_t len);
extern "C" int32_t hqb_filter_packages(const HqbStringView* packages, size_t count, uint8_t* keep_out);
extern "C" int32_t hqb_filter_dock_items(const HqbStringView* packages, const HqbStringView* kinds,
        size_t count, uint8_t* keep_out, uint32_t* pinned_count_out, uint32_t* recent_count_out);
extern "C" int32_t hqb_order_dock_items(const HqbStringView* kinds, size_t count, int32_t* order_out);
extern "C" HqbDockLayout hqb_compute_dock_layout(int32_t slot_width, int32_t item_count,
        int32_t visible_content_width, int32_t status_right, int32_t extra_width,
        int32_t max_panel_width);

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
std::atomic<bool> g_asset_hooks_enabled{false};
std::atomic<bool> g_decode_hook_enabled{false};
std::atomic<bool> g_animation_enabled{false};
std::atomic<bool> g_snowflakes_disabled{false};
std::atomic<bool> g_upper_clouds_disabled{false};
std::atomic<bool> g_wind_disabled{false};
using ZstdDecompressFn = size_t (*)(ZSTD_DCtx*, void*, size_t, const void*, size_t);
std::atomic<ZstdDecompressFn> g_zstd_decompress{nullptr};
std::atomic<int> g_mesh_color_patches{0};
std::atomic<int> g_entry_scene_patches{0};
std::atomic<int> g_transition_scene_patches{0};
std::atomic<int> g_particle_patches{0};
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
    // Lifecycle and hook status are always available to the diagnostics collector.
    // The user toggle controls verbose/file logging, not essential health signals.
    __android_log_print(ANDROID_LOG_INFO, "LSPosed-Bridge",
            "HideQuestBloat/Pathway: NATIVE_STATUS stage=%s library_seen=%d imports_seen=%d slots_patched=%d replacement_loaded=%d decode_hook=%d mesh_patches=%d entry_patches=%d transition_patches=%d particle_patches=%d",
            stage, g_library_seen.load() ? 1 : 0, g_imports_seen.load(),
            g_slots_patched.load(), (g_replacement || g_scene_replacement) ? 1 : 0,
            g_decode_hook_enabled.load() ? 1 : 0, g_mesh_color_patches.load(),
            g_entry_scene_patches.load(), g_transition_scene_patches.load(),
            g_particle_patches.load());
}

constexpr size_t kHeaderSize = 24;
constexpr uint32_t kBlockCount = 274;
// Verified against the supplied Quest 3S VrShell FBCLAY asset.
constexpr uint32_t kUpperCloudsSceneBlock = 149;
constexpr uint32_t kEntrySceneBlock = 13;
constexpr uint32_t kTransitionSceneBlock = 261;
constexpr uint32_t kSkyPaintMeshBlock = 179;
constexpr uint32_t kPathwayLightSkyMeshBlock = 226;
constexpr size_t kSkyPaintColorOffset = 17616;
constexpr size_t kSkyPaintVertexStride = 20;
constexpr size_t kSkyPaintVertexCount = 1529;
constexpr size_t kPathwayLightSkyColorOffset = 17648;
constexpr size_t kPathwayLightSkyVertexCount = 1558;
constexpr uint32_t kParticlesBlock = 242;
constexpr uint32_t kPathwayLightFloorMeshBlock = 157;
constexpr size_t kMeshVertexStride = 20;
constexpr size_t kPathwayLightFloorColorOffset = 12240;
constexpr size_t kPathwayLightFloorVertexCount = 1090;


bool contains_bytes(const uint8_t* data, size_t size, const char* marker, size_t marker_size) {
    if (data == nullptr || marker == nullptr || marker_size == 0 || marker_size > size) return false;
    for (size_t i = 0; i <= size - marker_size; ++i) {
        if (std::memcmp(data + i, marker, marker_size) == 0) return true;
    }
    return false;
}

size_t hook_zstd_decompress(ZSTD_DCtx* context, void* destination, size_t capacity,
                            const void* source, size_t compressed_size) {
    const ZstdDecompressFn original = g_zstd_decompress.load(std::memory_order_acquire);
    if (original == nullptr) return static_cast<size_t>(-1);
    const size_t decoded = original(context, destination, capacity, source, compressed_size);
    if (ZSTD_isError(decoded) || destination == nullptr) return decoded;

    auto* bytes = static_cast<uint8_t*>(destination);
    const bool animation = g_animation_enabled.load(std::memory_order_relaxed);
    const bool snowflakes = g_snowflakes_disabled.load(std::memory_order_relaxed);
    const bool upper_clouds = g_upper_clouds_disabled.load(std::memory_order_relaxed);
    const bool wind = g_wind_disabled.load(std::memory_order_relaxed);

    if (animation) {
        int32_t result = -1;
        switch (decoded) {
            case 48192:
                result = hqb_recolour_mesh(bytes, decoded, 48192, 17616, 1529, 20,
                        g_target_rgb[0], g_target_rgb[1], g_target_rgb[2]);
                break;
            case 48800:
                result = hqb_recolour_mesh(bytes, decoded, 48800, 17648, 1558, 20,
                        g_target_rgb[0], g_target_rgb[1], g_target_rgb[2]);
                break;
            default:
                break;
        }
        if (result == 0) g_mesh_color_patches.fetch_add(1, std::memory_order_relaxed);

        static constexpr char kEntryTint[] =
                "\"x\":0.4000000059604645,\"y\":0.10000000149011612,\"z\":0.5,\"w\":0.0";
        static constexpr char kEntrySky[] = "\"name\":\"pathway_light_sky\"";
        if (decoded <= 65536 && decoded > 0 && bytes[0] == '{' &&
            contains_bytes(bytes, decoded, kEntryTint, sizeof(kEntryTint) - 1) &&
            contains_bytes(bytes, decoded, kEntrySky, sizeof(kEntrySky) - 1)) {
            if (hqb_patch_entry_scene(bytes, decoded) == 0) {
                g_entry_scene_patches.fetch_add(1, std::memory_order_relaxed);
            }
        }
    }

    if ((animation || upper_clouds) && decoded == 24377) {
        static constexpr char kTransition[] = "\"name\":\"sky_paint_dark\"";
        if (contains_bytes(bytes, decoded, kTransition, sizeof(kTransition) - 1) &&
            hqb_patch_transition_scene(bytes, decoded) == 0) {
            g_transition_scene_patches.fetch_add(1, std::memory_order_relaxed);
        }
    }

    if ((snowflakes || wind) && decoded == 21583) {
        static constexpr char kParticles[] = "\"name\":\"particles_group1\"";
        static constexpr char kWind[] = "\"name\":\"wind_group\"";
        if ((snowflakes && contains_bytes(bytes, decoded, kParticles, sizeof(kParticles) - 1)) ||
            (wind && contains_bytes(bytes, decoded, kWind, sizeof(kWind) - 1))) {
            if (hqb_patch_particle_effects(bytes, decoded, snowflakes ? 1 : 0, wind ? 1 : 0) == 0) {
                g_particle_patches.fetch_add(1, std::memory_order_relaxed);
            }
        }
    }
    return decoded;
}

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
    return hqb_recolour_mesh(raw.data(), raw.size(), 48192,
            kSkyPaintColorOffset, kSkyPaintVertexCount, kSkyPaintVertexStride,
            g_target_rgb[0], g_target_rgb[1], g_target_rgb[2]) == 0;
}

bool patch_entry_scene(std::vector<uint8_t>& raw) {
    return hqb_patch_entry_scene(raw.data(), raw.size()) == 0;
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
    return hqb_patch_transition_scene(raw.data(), raw.size()) == 0;
}

bool patch_pathway_light_sky_mesh(std::vector<uint8_t>& raw) {
    return hqb_recolour_mesh(raw.data(), raw.size(), 48800,
            kPathwayLightSkyColorOffset, kPathwayLightSkyVertexCount,
            kSkyPaintVertexStride, g_target_rgb[0], g_target_rgb[1],
            g_target_rgb[2]) == 0;
}

bool patch_pathway_light_floor_mesh(std::vector<uint8_t>& raw) {
    return hqb_recolour_mesh(raw.data(), raw.size(), 34032,
            kPathwayLightFloorColorOffset, kPathwayLightFloorVertexCount,
            kMeshVertexStride, g_target_rgb[0], g_target_rgb[1],
            g_target_rgb[2]) == 0;
}

bool patch_particle_effects(std::vector<uint8_t>& raw,
                           bool snowflakes_disabled, bool wind_disabled) {
    return hqb_patch_particle_effects(raw.data(), raw.size(),
            snowflakes_disabled ? 1 : 0, wind_disabled ? 1 : 0) == 0;
}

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
                   std::string& error, bool animation_enabled, bool snowflakes_disabled,
                   bool upper_clouds_disabled, bool wind_disabled) {
    uint32_t old_index = 0;
    const int32_t header_status = hqb_validate_fbclay_header(input, input_size, &old_index);
    if (header_status != 0) {
        error = "Invalid FBCLAY header (Rust validation " + std::to_string(header_status) + ")";
        return false;
    }

    output.assign(input, input + kHeaderSize);
    size_t cursor = kHeaderSize;
    uint32_t block = 0;
    bool entry_scene = false;
    bool sky_paint_mesh = false;
    bool pathway_light_floor_mesh = false;
    bool pathway_light_sky_mesh = false;
    bool snowflakes_patched = false;
    bool wind_patched = false;
    bool transition_scene = false;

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

        bool animation_block = block == kEntrySceneBlock || block == kTransitionSceneBlock ||
                block == kSkyPaintMeshBlock || block == kPathwayLightFloorMeshBlock ||
                block == kPathwayLightSkyMeshBlock;
        bool change = (animation_enabled && animation_block) ||
                (upper_clouds_disabled && block == kTransitionSceneBlock) ||
                ((snowflakes_disabled || wind_disabled) && block == kParticlesBlock);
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
            bool optional_sky_collapse = false;
            if (block == kEntrySceneBlock) {
                // Rewritten only when the transition is customised.
                ok = !animation_enabled || patch_entry_scene(raw);
                if (ok) {
                    entry_scene = entry_scene || animation_enabled;
                    if (animation_enabled) {
                        entry_scene_fallback = raw; // known-good tint-only scene
                        optional_sky_collapse = try_collapse_entry_sky(raw);
                    }
                }
            } else if (block == kTransitionSceneBlock) {
                ok = patch_transition_scene(raw);
                transition_scene = ok;
            } else if (block == kParticlesBlock) {
                ok = patch_particle_effects(raw, snowflakes_disabled, wind_disabled);
                if (ok) {
                    snowflakes_patched = snowflakes_disabled;
                    wind_patched = wind_disabled;
                }
            } else if (block == kSkyPaintMeshBlock) {
                ok = patch_sky_paint_mesh(raw);
                sky_paint_mesh = ok;
            } else if (block == kPathwayLightFloorMeshBlock) {
                ok = patch_pathway_light_floor_mesh(raw);
                pathway_light_floor_mesh = ok;
            } else if (block == kPathwayLightSkyMeshBlock) {
                ok = patch_pathway_light_sky_mesh(raw);
                pathway_light_sky_mesh = ok;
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
                if (optional_sky_collapse && !fits_original_frame(produced)) {
                    // The optional lower-layer edit did not fit. Restore the proven
                    // tint-only scene and keep all other FBCLAY modifications.
                    raw.swap(entry_scene_fallback);
                    for (const int level : kCandidateLevels) {
                        produced = ZSTD_compress(compressed.data(), bound,
                                raw.data(), raw.size(), level);
                        if (fits_original_frame(produced)) break;
                    }
                    optional_sky_collapse = false;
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
            // Rewritten blocks can change the decoded length, so the block always declares
            // the size it actually carries rather than the original one.
            write_u32(output.data() + out_at + 1, static_cast<uint32_t>(raw.size()));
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
        (animation_enabled && (!entry_scene || !transition_scene || !sky_paint_mesh ||
                !pathway_light_floor_mesh || !pathway_light_sky_mesh)) ||
        (upper_clouds_disabled && !transition_scene) ||
        (snowflakes_disabled && !snowflakes_patched) ||
        (wind_disabled && !wind_patched)) {
        // Name the failing condition: the generic message made a rejection undiagnosable.
        error = "FBCLAY block table did not match the expected VrShell build ("
                "blocks=" + std::to_string(block) +
                " cursor_ok=" + std::to_string(cursor == old_index ? 1 : 0) +
                " entry_scene=" + std::to_string(entry_scene ? 1 : 0) +
                " transition_scene=" + std::to_string(transition_scene ? 1 : 0) +
                " sky_paint_mesh=" + std::to_string(sky_paint_mesh ? 1 : 0) +
                " floor_mesh=" + std::to_string(pathway_light_floor_mesh ? 1 : 0) +
                " sky_mesh=" + std::to_string(pathway_light_sky_mesh ? 1 : 0) +
                " snowflakes=" + std::to_string(snowflakes_patched ? 1 : 0) +
                " wind=" + std::to_string(wind_patched ? 1 : 0) + ")";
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
        if (g_asset_hooks_enabled.load(std::memory_order_acquire)) {
            if (std::strcmp(name, "AAssetManager_open") == 0) replacement = reinterpret_cast<void*>(hook_open);
            else if (std::strcmp(name, "AAsset_getBuffer") == 0) replacement = reinterpret_cast<void*>(hook_get_buffer);
            else if (std::strcmp(name, "AAsset_getLength64") == 0) replacement = reinterpret_cast<void*>(hook_get_length);
            else if (std::strcmp(name, "AAsset_read") == 0) replacement = reinterpret_cast<void*>(hook_read);
            else if (std::strcmp(name, "AAsset_getRemainingLength64") == 0) replacement = reinterpret_cast<void*>(hook_remaining);
            else if (std::strcmp(name, "AAsset_seek64") == 0) replacement = reinterpret_cast<void*>(hook_seek64);
            else if (std::strcmp(name, "AAsset_seek") == 0) replacement = reinterpret_cast<void*>(hook_seek_legacy);
            else if (std::strcmp(name, "AAsset_close") == 0) replacement = reinterpret_cast<void*>(hook_close);
        }
        if (g_decode_hook_enabled.load(std::memory_order_acquire) &&
            std::strcmp(name, "ZSTD_decompressDCtx") == 0) {
            auto* zstd_slot = reinterpret_cast<ElfW(Addr)*>(base + offset);
            const auto original = reinterpret_cast<ZstdDecompressFn>(*zstd_slot);
            if (original == nullptr) return;
            if (original != hook_zstd_decompress) {
                g_zstd_decompress.store(original, std::memory_order_release);
            }
            replacement = reinterpret_cast<void*>(hook_zstd_decompress);
        }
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
    // Require every selected import to be patched before reporting the hook as ready.
    const int expected_imports = (g_asset_hooks_enabled.load(std::memory_order_acquire) ? 8 : 0) +
            (g_decode_hook_enabled.load(std::memory_order_acquire) ? 1 : 0);
    if (expected_imports > 0 && matched == expected_imports && patched == expected_imports) {
        LOGI("libshell pathway hooks installed (%d/%d GOT entries; direct_decode=%d)",
                patched, matched, g_decode_hook_enabled.load() ? 1 : 0);
        g_patched.store(true);
        g_worker_state.store(3);
        write_status("hooks_installed");
    } else {
        const int report = ++g_incomplete_reports;
        if (report == 1 || report % 50 == 0) {
            LOGE("incomplete libshell hook patch: matched=%d patched=%d expected=%d; retrying",
                    matched, patched, expected_imports);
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
        const bool asset_hooks_required = g_asset_hooks_enabled.load(std::memory_order_acquire);
        const bool replacement_ready = !asset_hooks_required ||
                (g_replacement || g_scene_replacement) || load_replacement();
        if (replacement_ready) {
            if (!asset_hooks_required || resolve_originals()) {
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
        LOGE("timed out waiting for libshell.so or required native imports");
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
 * <p>Called before the decode hook starts; the value is applied only to validated mesh buffers.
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

extern "C" JNIEXPORT void JNICALL
Java_dev_hidequestbloat_VrshellPathway_nativeSetOptions(
        JNIEnv*, jclass, jboolean animation, jboolean snowflakes,
        jboolean upper_clouds, jboolean wind) {
    g_animation_enabled.store(animation == JNI_TRUE, std::memory_order_release);
    g_snowflakes_disabled.store(snowflakes == JNI_TRUE, std::memory_order_release);
    g_upper_clouds_disabled.store(upper_clouds == JNI_TRUE, std::memory_order_release);
    g_wind_disabled.store(wind == JNI_TRUE, std::memory_order_release);
    const bool enabled = animation == JNI_TRUE || snowflakes == JNI_TRUE ||
            upper_clouds == JNI_TRUE || wind == JNI_TRUE;
    g_decode_hook_enabled.store(enabled, std::memory_order_release);
    write_status("decode_options_set");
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
            "state=%d library_seen=%d imports_seen=%d slots_patched=%d decode_hook=%d mesh_patches=%d entry_patches=%d transition_patches=%d particle_patches=%d replacement_loaded=%d detail=%s",
            g_worker_state.load(), g_library_seen.load() ? 1 : 0,
            g_imports_seen.load(), g_slots_patched.load(),
            g_decode_hook_enabled.load() ? 1 : 0, g_mesh_color_patches.load(),
            g_entry_scene_patches.load(), g_transition_scene_patches.load(),
            g_particle_patches.load(), (g_replacement || g_scene_replacement) ? 1 : 0,
            detail.c_str());
    __android_log_print(ANDROID_LOG_INFO, "LSPosed-Bridge",
            "HideQuestBloat/Pathway: %s", buffer);
    return env->NewStringUTF(buffer);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_hidequestbloat_VrshellPathway_nativePatchPackage(
        JNIEnv* env, jclass, jbyteArray source, jboolean animation_enabled,
        jboolean snowflakes_disabled, jboolean upper_clouds_disabled,
        jboolean wind_disabled) {
    if (!source) return nullptr;
    const jsize length = env->GetArrayLength(source);
    if (length <= 0) return nullptr;
    std::vector<uint8_t> input(static_cast<size_t>(length));
    env->GetByteArrayRegion(source, 0, length, reinterpret_cast<jbyte*>(input.data()));
    if (env->ExceptionCheck()) return nullptr;

    std::vector<uint8_t> output;
    std::string error;
    if (!patch_package(input.data(), input.size(), output, error,
                       animation_enabled == JNI_TRUE, snowflakes_disabled == JNI_TRUE,
                       upper_clouds_disabled == JNI_TRUE, wind_disabled == JNI_TRUE)) {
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
    g_asset_hooks_enabled.store(true, std::memory_order_release);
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
    if (g_replacement != nullptr) return JNI_TRUE;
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
    g_asset_hooks_enabled.store(true, std::memory_order_release);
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

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_hidequestbloat_VrshellPathway_nativeStartDirectWatcher(JNIEnv*, jclass) {
    if (!g_decode_hook_enabled.load(std::memory_order_acquire)) return JNI_FALSE;
    g_asset_hooks_enabled.store(false, std::memory_order_release);
    if (g_started.exchange(true)) return JNI_TRUE;
    pthread_t thread;
    const int rc = pthread_create(&thread, nullptr, worker, nullptr);
    if (rc != 0) {
        LOGE("pthread_create failed for direct decode watcher: %d", rc);
        g_started.store(false);
        return JNI_FALSE;
    }
    pthread_detach(thread);
    LOGI("direct Zstandard post-decompression watcher started; FBCLAY replacement disabled");
    return JNI_TRUE;
}

/** Rust-backed Library tap state machine, shared by every nested dock view. */
extern "C" JNIEXPORT jint JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeLibraryTapDecision(
        JNIEnv*, jclass, jlong root, jlong now_ms) {
    return static_cast<jint>(hqb_library_tap_decision(
            static_cast<uint64_t>(root), static_cast<uint64_t>(now_ms)));
}

extern "C" JNIEXPORT void JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeLibraryTapReset(
        JNIEnv*, jclass, jlong root) {
    hqb_library_tap_reset(static_cast<uint64_t>(root));
}

extern "C" JNIEXPORT jlong JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeLibraryDoubleTapTimeoutMs(JNIEnv*, jclass) {
    return static_cast<jlong>(hqb_library_double_tap_timeout_ms());
}

extern "C" JNIEXPORT jlong JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeLibraryHoldTimeoutMs(JNIEnv*, jclass) {
    return static_cast<jlong>(hqb_library_hold_timeout_ms());
}

extern "C" JNIEXPORT jfloat JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeLibraryTouchSlop(
        JNIEnv*, jclass, jfloat platform_slop, jfloat density) {
    return hqb_library_touch_slop(platform_slop, density);
}

extern "C" JNIEXPORT jint JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeLibraryHoldBegin(
        JNIEnv*, jclass, jlong root, jlong now_ms, jfloat x, jfloat y) {
    return hqb_library_hold_begin(static_cast<uint64_t>(root),
            static_cast<uint64_t>(now_ms), x, y);
}

extern "C" JNIEXPORT jint JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeLibraryHoldMove(
        JNIEnv*, jclass, jlong root, jfloat x, jfloat y, jfloat slop) {
    return hqb_library_hold_move(static_cast<uint64_t>(root), x, y, slop);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeLibraryHoldEnd(
        JNIEnv*, jclass, jlong root) {
    hqb_library_hold_end(static_cast<uint64_t>(root));
}

extern "C" JNIEXPORT jint JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeLibraryHoldExpired(
        JNIEnv*, jclass, jlong root, jlong now_ms) {
    return hqb_library_hold_expired(static_cast<uint64_t>(root),
            static_cast<uint64_t>(now_ms));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeLibraryWasRecentlyHeld(
        JNIEnv*, jclass, jlong root, jlong now_ms) {
    return hqb_library_was_recently_held(static_cast<uint64_t>(root),
            static_cast<uint64_t>(now_ms)) != 0
            ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeIsLibraryHiddenId(
        JNIEnv* env, jclass, jstring value) {
    if (value == nullptr) return JNI_FALSE;
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return JNI_FALSE;
    const auto len = std::strlen(chars);
    const bool hidden = hqb_is_library_hidden_id(
            reinterpret_cast<const uint8_t*>(chars), len) != 0;
    env->ReleaseStringUTFChars(value, chars);
    return hidden ? JNI_TRUE : JNI_FALSE;
}

/** Returns [contentWidth, panelWidth, centerShift], calculated entirely in Rust. */
extern "C" JNIEXPORT jintArray JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeComputeDockLayout(
        JNIEnv* env, jclass, jint slot_width, jint item_count,
        jint visible_content_width, jint status_right, jint extra_width) {
    const HqbDockLayout layout = hqb_compute_dock_layout(
            slot_width, item_count, visible_content_width, status_right, extra_width, 3600);
    jint values[3] = {layout.content_width, layout.panel_width, layout.center_shift};
    jintArray result = env->NewIntArray(3);
    if (result == nullptr) return nullptr;
    env->SetIntArrayRegion(result, 0, 3, values);
    return env->ExceptionCheck() ? nullptr : result;
}

namespace {
bool read_java_strings(JNIEnv* env, jobjectArray array,
                       std::vector<std::string>& storage,
                       std::vector<HqbStringView>& views) {
    if (array == nullptr) return false;
    const jsize count = env->GetArrayLength(array);
    storage.clear();
    views.clear();
    storage.reserve(static_cast<size_t>(count));
    views.reserve(static_cast<size_t>(count));
    for (jsize i = 0; i < count; ++i) {
        auto value = static_cast<jstring>(env->GetObjectArrayElement(array, i));
        if (env->ExceptionCheck()) return false;
        if (value == nullptr) {
            storage.emplace_back();
            continue;
        }
        const char* chars = env->GetStringUTFChars(value, nullptr);
        if (chars == nullptr) {
            env->DeleteLocalRef(value);
            return false;
        }
        storage.emplace_back(chars);
        env->ReleaseStringUTFChars(value, chars);
        env->DeleteLocalRef(value);
    }
    for (const auto& value : storage) {
        views.push_back(HqbStringView{
                reinterpret_cast<const uint8_t*>(value.data()), value.size()});
    }
    return true;
}
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeIsHiddenPackage(JNIEnv* env, jclass, jstring input) {
    if (input == nullptr) return JNI_FALSE;
    const char* chars = env->GetStringUTFChars(input, nullptr);
    if (chars == nullptr) return JNI_FALSE;
    const std::string value(chars);
    env->ReleaseStringUTFChars(input, chars);
    return hqb_is_hidden_package(reinterpret_cast<const uint8_t*>(value.data()), value.size())
            ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeContainsHiddenPackage(JNIEnv* env, jclass, jstring input) {
    if (input == nullptr) return JNI_FALSE;
    const char* chars = env->GetStringUTFChars(input, nullptr);
    if (chars == nullptr) return JNI_FALSE;
    const std::string value(chars);
    env->ReleaseStringUTFChars(input, chars);
    return hqb_contains_hidden_package(reinterpret_cast<const uint8_t*>(value.data()), value.size())
            ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeIsLightningPackage(JNIEnv* env, jclass, jstring input) {
    if (input == nullptr) return JNI_FALSE;
    const char* chars = env->GetStringUTFChars(input, nullptr);
    if (chars == nullptr) return JNI_FALSE;
    const std::string value(chars);
    env->ReleaseStringUTFChars(input, chars);
    return hqb_is_lightning_package(reinterpret_cast<const uint8_t*>(value.data()), value.size())
            ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jbooleanArray JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeFilterPackages(
        JNIEnv* env, jclass, jobjectArray package_names) {
    std::vector<std::string> package_storage;
    std::vector<HqbStringView> packages;
    if (!read_java_strings(env, package_names, package_storage, packages)) return nullptr;
    std::vector<uint8_t> keep(packages.size(), 0);
    const int32_t status = hqb_filter_packages(packages.data(), packages.size(), keep.data());
    if (status != 0) return nullptr;
    std::vector<jboolean> values(keep.size());
    for (size_t i = 0; i < keep.size(); ++i) values[i] = keep[i] ? JNI_TRUE : JNI_FALSE;
    jbooleanArray result = env->NewBooleanArray(static_cast<jsize>(values.size()));
    if (result == nullptr) return nullptr;
    if (!values.empty()) env->SetBooleanArrayRegion(result, 0,
            static_cast<jsize>(values.size()), values.data());
    return env->ExceptionCheck() ? nullptr : result;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeFilterDockItems(
        JNIEnv* env, jclass, jobjectArray package_names, jobjectArray item_kind_names) {
    std::vector<std::string> package_storage;
    std::vector<std::string> kind_storage;
    std::vector<HqbStringView> packages;
    std::vector<HqbStringView> kinds;
    if (!read_java_strings(env, package_names, package_storage, packages)
            || !read_java_strings(env, item_kind_names, kind_storage, kinds)) return nullptr;
    if (kinds.size() != packages.size()) return nullptr;
    std::vector<uint8_t> keep(packages.size(), 0);
    uint32_t pinned = 0;
    uint32_t recent = 0;
    const int32_t status = hqb_filter_dock_items(packages.data(), kinds.data(),
            packages.size(), keep.data(), &pinned, &recent);
    if (status != 0) return nullptr;
    std::vector<jint> values(packages.size() + 2);
    values[0] = static_cast<jint>(pinned);
    values[1] = static_cast<jint>(recent);
    for (size_t i = 0; i < packages.size(); ++i) {
        values[i + 2] = keep[i] ? 1 : 0;
    }
    jintArray result = env->NewIntArray(static_cast<jsize>(values.size()));
    if (result == nullptr) return nullptr;
    env->SetIntArrayRegion(result, 0, static_cast<jsize>(values.size()), values.data());
    return env->ExceptionCheck() ? nullptr : result;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeOrderDockItems(
        JNIEnv* env, jclass, jobjectArray item_kind_names) {
    std::vector<std::string> kind_storage;
    std::vector<HqbStringView> kinds;
    if (!read_java_strings(env, item_kind_names, kind_storage, kinds)) return nullptr;
    std::vector<int32_t> order(kinds.size(), -1);
    const int32_t status = hqb_order_dock_items(
            kinds.data(), kinds.size(), order.data());
    if (status != 0) return nullptr;
    std::vector<jint> values(order.begin(), order.end());
    jintArray result = env->NewIntArray(static_cast<jsize>(values.size()));
    if (result == nullptr) return nullptr;
    if (!values.empty()) env->SetIntArrayRegion(result, 0,
            static_cast<jsize>(values.size()), values.data());
    return env->ExceptionCheck() ? nullptr : result;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_dev_hidequestbloat_TaskManagerDialog_nativeGroupTaskCandidates(
        JNIEnv* env, jclass, jobjectArray package_names, jintArray task_ids) {
    if (task_ids == nullptr) return nullptr;
    std::vector<std::string> package_storage;
    std::vector<HqbStringView> packages;
    if (!read_java_strings(env, package_names, package_storage, packages)) return nullptr;
    const jsize count = env->GetArrayLength(task_ids);
    if (static_cast<size_t>(count) != packages.size()) return nullptr;
    std::vector<jint> ids(static_cast<size_t>(count));
    if (count > 0) env->GetIntArrayRegion(task_ids, 0, count, ids.data());
    if (env->ExceptionCheck()) return nullptr;
    std::vector<int32_t> groups(static_cast<size_t>(count), -1);
    uint32_t group_count = 0;
    const int32_t status = hqb_group_task_candidates(
            packages.data(), reinterpret_cast<const int32_t*>(ids.data()),
            packages.size(), groups.data(), &group_count);
    if (status != 0) return nullptr;
    std::vector<jint> result_values(static_cast<size_t>(count) + 1);
    result_values[0] = static_cast<jint>(group_count);
    for (jsize i = 0; i < count; ++i)
        result_values[static_cast<size_t>(i) + 1] = groups[static_cast<size_t>(i)];
    jintArray result = env->NewIntArray(static_cast<jsize>(result_values.size()));
    if (result == nullptr) return nullptr;
    env->SetIntArrayRegion(result, 0, static_cast<jsize>(result_values.size()),
            result_values.data());
    return env->ExceptionCheck() ? nullptr : result;
}

