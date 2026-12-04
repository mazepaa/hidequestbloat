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

namespace {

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
// Reason the last patch attempt was rejected, published for the Java side.
std::string g_last_error;
void write_status(const char* stage) {
    LOGI("NATIVE_STATUS stage=%s library_seen=%d imports_seen=%d slots_patched=%d asset_requests=%d asset_intercepts=%d replacement_loaded=%d",
            stage, g_library_seen.load() ? 1 : 0, g_imports_seen.load(),
            g_slots_patched.load(), g_asset_requests.load(), g_asset_intercepts.load(),
            g_replacement ? 1 : 0);
}

constexpr size_t kHeaderSize = 24;
constexpr uint32_t kBlockCount = 274;
constexpr uint32_t kTextureBlockA = 23;
constexpr uint32_t kTextureBlockB = 78;
constexpr uint32_t kParticlesBlock = 242;
// Pathway_1p scene JSON: carries pathway_light_sky's matParams.tintColor override.
constexpr uint32_t kScene1pBlock = 13;
// Pathway_3p scene JSON: carries sky_paint_dark, the visible exit-transition backdrop.
constexpr uint32_t kScene3pBlock = 261;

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

bool patch_texture(std::vector<uint8_t>& raw) {
    // FBCLAY TXTR blocks 23 and 78 are the two pathway fisheye maps.
    // Their payload is a 360x640 ASTC 8x8 image: 45*80 16-byte blocks.
    if (raw.size() != 77600 || raw.size() < 64 ||
        std::memcmp(raw.data() + 4, "TXTR", 4) != 0 ||
        raw[48] != 0x68 || raw[49] != 0x01 ||
        raw[50] != 0x80 || raw[51] != 0x02 ||
        (raw.size() - 64) % 16 != 0) {
        return false;
    }
    static constexpr uint8_t solid_graphite[16] = {
        0xfc, 0xfd, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff,
        0x12, 0x12, 0x12, 0x12, 0x14, 0x14, 0xff, 0xff
    };
    for (size_t offset = 64; offset < raw.size(); offset += 16) {
        std::memcpy(raw.data() + offset, solid_graphite, sizeof(solid_graphite));
    }
    return true;
}

bool patch_particles(std::vector<uint8_t>& raw) {
    const std::string source(raw.begin(), raw.end());
    const std::string marker = "\"name\":\"wind_group\"";
    const size_t group = source.find(marker);
    if (group == std::string::npos) return false;
    const std::string scale = "\"localScale\":{\"x\":1.0,\"y\":1.0,\"z\":1.0}";
    const size_t found = source.find(scale, group);
    if (found == std::string::npos) return false;
    const std::string replacement = "\"localScale\":{\"x\":0.0,\"y\":0.0,\"z\":0.0}";
    if (replacement.size() != scale.size()) return false;
    std::memcpy(raw.data() + found, replacement.data(), replacement.size());
    return true;
}

/**
 * Hides the sky in the Pathway_1p scene.
 *
 * <p>The visible violet background comes from pathway_light_sky, a mesh whose material draws
 * the sky colour. Its matParams.tintColor override is stored with zero alpha and does not
 * affect the render, so the entity is collapsed instead by zeroing its localScale, the same
 * approach that removes the wind streams. The scene then shows the engine background.
 *
 * <p>Every number keeps its original character width so the JSON length is unchanged and the
 * block still fits its compressed slot.
 */
bool patch_scene_sky_entity(std::vector<uint8_t>& raw, const char* entity) {
    const std::string_view source(reinterpret_cast<const char*>(raw.data()), raw.size());
    const size_t entity_at = source.find(entity);
    if (entity_at == std::string_view::npos) return false;
    const size_t scale_at = source.find("\"localScale\"", entity_at);
    if (scale_at == std::string_view::npos) return false;

    bool changed = false;
    static const char* kAxes[] = {"\"x\":", "\"y\":", "\"z\":"};
    for (const char* axis : kAxes) {
        const size_t axis_at = source.find(axis, scale_at);
        if (axis_at == std::string_view::npos) continue;
        const size_t token_start = axis_at + std::strlen(axis);
        size_t token_end = token_start;
        // The scale object ends at its closing brace; a comma may follow the previous field.
        while (token_end < raw.size() && raw[token_end] != ',' && raw[token_end] != '}') {
            ++token_end;
        }
        const size_t width = token_end - token_start;
        if (width < 3) continue;
        raw[token_start] = '0';
        raw[token_start + 1] = '.';
        std::memset(raw.data() + token_start + 2, '0', width - 2);
        changed = true;
    }
    return changed;
}

bool patch_scene_sky(std::vector<uint8_t>& raw) {
    return patch_scene_sky_entity(raw, "\"name\":\"pathway_light_sky\"");
}

bool patch_scene_3p(std::vector<uint8_t>& raw) {
    return patch_scene_sky_entity(raw, "\"name\":\"sky_paint_dark\"");
}

bool patch_package(const uint8_t* input, size_t input_size, std::vector<uint8_t>& output,
                   std::string& error) {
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
    bool texture_a = false, texture_b = false, particles = false, scene_tint = false;
    bool scene_3p = false;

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

        bool change = block == kTextureBlockA || block == kTextureBlockB ||
                      block == kParticlesBlock ||
                      block == kScene3pBlock;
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
            bool ok = false;
            if (block == kTextureBlockA) { ok = patch_texture(raw); texture_a = ok; }
            else if (block == kTextureBlockB) { ok = patch_texture(raw); texture_b = ok; }
            else if (block == kScene1pBlock) { ok = patch_scene_sky(raw); scene_tint = ok;
            }
            if (block == kScene3pBlock) { ok = patch_scene_3p(raw); scene_3p = ok; }
            else { ok = patch_particles(raw); particles = ok; }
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
            static constexpr int kLevels[] = {20, 19, 21, 22, 17, 15, 9, 3};
            for (const int level : kLevels) {
                const size_t produced = ZSTD_compress(compressed.data(), bound,
                        raw.data(), raw.size(), level);
                if (ZSTD_isError(produced)) {
                    error = "Could not recompress FBCLAY block " + std::to_string(block);
                    return false;
                }
                if (produced == frame_size) {
                    compressed_size = produced;  // exact match, nothing to pad
                    break;
                }
                if (produced < frame_size && frame_size - produced >= 8 &&
                    (compressed_size == 0 || produced > compressed_size)) {
                    compressed_size = produced;
                }
                if (best_size == 0 || produced < best_size) best_size = produced;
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
        !texture_a || !texture_b || !particles || !scene_3p) {
        error = "FBCLAY block table did not match the expected VrShell build";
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
        g_asset_intercepts.fetch_add(1);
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
    return g_open && g_get_buffer && g_get_length && g_read && g_remaining &&
           g_seek && g_seek_legacy && g_close;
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
    // The supplied Quest 3S VrShell libshell.so imports exactly five AAsset functions:
    // open, close, read, seek and seek64. getBuffer/getLength/getRemainingLength are
    // exported by libandroid but are not imported by this libshell build.
    // Require every import actually present in this build, not eight hypothetical imports.
    constexpr int kExpectedImports = 5;
    if (matched == kExpectedImports && patched == kExpectedImports) {
        LOGI("libshell pathway asset hooks installed (%d/%d GOT entries)", patched, matched);
        g_patched.store(true);
        write_status("hooks_installed");
    } else {
        const int report = ++g_incomplete_reports;
        if (report == 1 || report % 50 == 0) {
            LOGE("incomplete libshell hook patch: matched=%d patched=%d expected=5; retrying",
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
    write_status("watcher_started");
    for (int attempt = 0; attempt < 600 && !g_patched.load(); ++attempt) {
        if (load_replacement() && resolve_originals()) {
            dl_iterate_phdr(patch_relocations, nullptr);
        } else if (g_replacement) {
            LOGE("could not resolve required libandroid AAsset functions");
            return nullptr;
        }
        if (!g_patched.load()) usleep(100000);
    }
    if (!g_patched.load()) {
        LOGE("timed out waiting for libshell.so or replacement package");
        write_status("timeout_no_hooks");
    }
    return nullptr;
}

} // namespace

extern "C" JNIEXPORT void JNICALL
Java_dev_hidequestbloat_VrshellPathway_nativeSetLogging(JNIEnv*, jclass, jboolean enabled) {
    g_logging.store(enabled == JNI_TRUE);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_hidequestbloat_VrshellPathway_nativePatchPackage(
        JNIEnv* env, jclass, jbyteArray source) {
    if (!source) return nullptr;
    const jsize length = env->GetArrayLength(source);
    if (length <= 0) return nullptr;
    std::vector<uint8_t> input(static_cast<size_t>(length));
    env->GetByteArrayRegion(source, 0, length, reinterpret_cast<jbyte*>(input.data()));
    if (env->ExceptionCheck()) return nullptr;

    std::vector<uint8_t> output;
    std::string error;
    if (!patch_package(input.data(), input.size(), output, error)) {
        LOGE("FBCLAY patch failed: %s", error.c_str());
        // The module log is the only reliable channel here: logcat is rewritten by the
        // shell's own log buffer, and the reason is what makes a rejection diagnosable.
        __android_log_print(ANDROID_LOG_INFO, "LSPosed-Bridge",
                            "HideQuestBloat/Pathway: FBCLAY rejected: %s", error.c_str());
        // Publish the reason so Java can report it through LogGate as well.
        g_last_error = error;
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
