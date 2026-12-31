// Runtime colour hooks for the Guardian boundary renderer (com.oculus.guardian).
// The colour policy and validation live in the Rust settings core; this file only
// interposes on libguardian's GL imports and applies the selected colour values.
#include <jni.h>
#include <android/log.h>
#include <dlfcn.h>
#include <elf.h>
#include <link.h>
#include <pthread.h>
#include <sys/mman.h>
#include <unistd.h>
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <cstring>

#define GLOG_TAG "HideQuestBloat/Guardian"
#define GLOGI(...) __android_log_print(ANDROID_LOG_INFO, GLOG_TAG, __VA_ARGS__)
#define GLOGE(...) __android_log_print(ANDROID_LOG_ERROR, GLOG_TAG, __VA_ARGS__)

using GlUniform4fFn = void (*)(int, float, float, float, float);
using GlUniform4fvFn = void (*)(int, int, const float*);
using GlTexImage2DFn = void (*)(unsigned int, int, int, int, int, int,
        unsigned int, unsigned int, const void*);

// Guardian 206.0.0.175.429 call-site RVAs in libguardian.so.
constexpr std::uintptr_t kBoundaryColor1 = 0x1425e4;
constexpr std::uintptr_t kBoundaryColor2 = 0x1425fc;
constexpr std::uintptr_t kWallColor1 = 0x150e48;
constexpr std::uintptr_t kWallColor2 = 0x150e90;
constexpr std::uintptr_t kSmartBoundaryColor1 = 0x152610;
constexpr std::uintptr_t kSmartBoundaryColor2 = 0x152620;
constexpr std::uintptr_t kStationaryTextureUpload = 0x13f2a8;

static GlUniform4fFn g_gl4f = nullptr;
static GlUniform4fvFn g_gl4fv = nullptr;
static GlTexImage2DFn g_glTexImage2D = nullptr;
static void* g_gles = nullptr;
static std::atomic<std::uintptr_t> g_guardian_base{0};
static std::atomic<int> g_room_enabled{0};
static std::atomic<int> g_room_rgb{0};
static std::atomic<int> g_stationary_enabled{0};
static std::atomic<int> g_stationary_rgb{0};
static std::atomic<int> g_patched_mask{0};
static std::atomic<bool> g_install_started{false};

static inline float channel(int rgb, int shift) {
    return static_cast<float>((rgb >> shift) & 0xFF) / 255.0f;
}

static inline std::uintptr_t caller_offset(void* ret) {
    const auto base = g_guardian_base.load(std::memory_order_acquire);
    const auto address = reinterpret_cast<std::uintptr_t>(ret);
    return base != 0 && address > base ? address - base : 0;
}

static bool ensure_originals() {
    if (g_gles == nullptr) g_gles = dlopen("libGLESv2.so", RTLD_NOW);
    if (g_gles == nullptr) return false;
    if (g_gl4f == nullptr) g_gl4f = reinterpret_cast<GlUniform4fFn>(dlsym(g_gles, "glUniform4f"));
    if (g_gl4fv == nullptr) g_gl4fv = reinterpret_cast<GlUniform4fvFn>(dlsym(g_gles, "glUniform4fv"));
    if (g_glTexImage2D == nullptr) {
        g_glTexImage2D = reinterpret_cast<GlTexImage2DFn>(dlsym(g_gles, "glTexImage2D"));
    }
    return g_gl4f != nullptr && g_gl4fv != nullptr && g_glTexImage2D != nullptr;
}

static bool make_slot_writable(ElfW(Addr)* slot) {
    const long page_size = sysconf(_SC_PAGESIZE);
    if (page_size <= 0) return false;
    const uintptr_t page = reinterpret_cast<uintptr_t>(slot)
            & ~static_cast<uintptr_t>(page_size - 1);
    return mprotect(reinterpret_cast<void*>(page), static_cast<size_t>(page_size),
            PROT_READ | PROT_WRITE) == 0;
}

static void restore_slot_readonly(ElfW(Addr)* slot) {
    const long page_size = sysconf(_SC_PAGESIZE);
    if (page_size <= 0) return;
    const uintptr_t page = reinterpret_cast<uintptr_t>(slot)
            & ~static_cast<uintptr_t>(page_size - 1);
    mprotect(reinterpret_cast<void*>(page), static_cast<size_t>(page_size), PROT_READ);
}

static bool replace_slot(ElfW(Addr)* slot, void* replacement) {
    if (slot == nullptr || replacement == nullptr || !make_slot_writable(slot)) return false;
    *slot = reinterpret_cast<ElfW(Addr)>(replacement);
    restore_slot_readonly(slot);
    return true;
}

static int patch_guardian_relocations(dl_phdr_info* info, size_t, void*) {
    if (info == nullptr || info->dlpi_name == nullptr
            || std::strstr(info->dlpi_name, "libguardian.so") == nullptr) {
        return 0;
    }
    const auto base = static_cast<std::uintptr_t>(info->dlpi_addr);
    g_guardian_base.store(base, std::memory_order_release);
    const ElfW(Dyn)* dynamic = nullptr;
    for (ElfW(Half) i = 0; i < info->dlpi_phnum; ++i) {
        if (info->dlpi_phdr[i].p_type == PT_DYNAMIC) {
            dynamic = reinterpret_cast<const ElfW(Dyn)*>(base + info->dlpi_phdr[i].p_vaddr);
            break;
        }
    }
    if (dynamic == nullptr) return 1;

    const ElfW(Sym)* symtab = nullptr;
    const char* strtab = nullptr;
    const ElfW(Rela)* jmprel = nullptr;
    const ElfW(Rela)* rela = nullptr;
    size_t pltrelsz = 0;
    size_t relasz = 0;
    for (; dynamic->d_tag != DT_NULL; ++dynamic) {
        switch (dynamic->d_tag) {
            case DT_SYMTAB:
                symtab = reinterpret_cast<const ElfW(Sym)*>(base + dynamic->d_un.d_ptr); break;
            case DT_STRTAB:
                strtab = reinterpret_cast<const char*>(base + dynamic->d_un.d_ptr); break;
            case DT_JMPREL:
                jmprel = reinterpret_cast<const ElfW(Rela)*>(base + dynamic->d_un.d_ptr); break;
            case DT_PLTRELSZ: pltrelsz = static_cast<size_t>(dynamic->d_un.d_val); break;
            case DT_RELA:
                rela = reinterpret_cast<const ElfW(Rela)*>(base + dynamic->d_un.d_ptr); break;
            case DT_RELASZ: relasz = static_cast<size_t>(dynamic->d_un.d_val); break;
            default: break;
        }
    }
    if (symtab == nullptr || strtab == nullptr) return 1;

    int mask = 0;
    auto apply_table = [&](const ElfW(Rela)* table, size_t bytes) {
        if (table == nullptr || bytes == 0) return;
        const size_t count = bytes / sizeof(ElfW(Rela));
        for (size_t i = 0; i < count; ++i) {
            const auto info_value = table[i].r_info;
            const auto type = ELF64_R_TYPE(info_value);
            if (type != R_AARCH64_JUMP_SLOT && type != R_AARCH64_GLOB_DAT) continue;
            const char* name = strtab + symtab[ELF64_R_SYM(info_value)].st_name;
            int bit = 0;
            void* replacement = nullptr;
            if (std::strcmp(name, "glUniform4f") == 0) {
                bit = 1; replacement = reinterpret_cast<void*>(
                        +[](int location, float x, float y, float z, float w) {
                    if (g_room_enabled.load(std::memory_order_relaxed) != 0) {
                        const auto off = caller_offset(__builtin_return_address(0));
                        if (off == kBoundaryColor1 || off == kBoundaryColor2) {
                            const int rgb = g_room_rgb.load(std::memory_order_relaxed);
                            x = channel(rgb, 16); y = channel(rgb, 8); z = channel(rgb, 0); w = 1.0f;
                        }
                    }
                    if (g_gl4f != nullptr) g_gl4f(location, x, y, z, w);
                });
            } else if (std::strcmp(name, "glUniform4fv") == 0) {
                bit = 2; replacement = reinterpret_cast<void*>(+[](
                        int location, int count, const float* value) {
                    float override_values[32];
                    if (g_room_enabled.load(std::memory_order_relaxed) != 0 && count > 0
                            && count <= 8 && value != nullptr) {
                        const auto off = caller_offset(__builtin_return_address(0));
                        if (off == kWallColor1 || off == kWallColor2
                                || off == kSmartBoundaryColor1 || off == kSmartBoundaryColor2) {
                            const int rgb = g_room_rgb.load(std::memory_order_relaxed);
                            const float r = channel(rgb, 16), g = channel(rgb, 8), b = channel(rgb, 0);
                            for (int i = 0; i < count; ++i) {
                                override_values[i * 4 + 0] = r;
                                override_values[i * 4 + 1] = g;
                                override_values[i * 4 + 2] = b;
                                override_values[i * 4 + 3] = 1.0f;
                            }
                            value = override_values;
                        }
                    }
                    if (g_gl4fv != nullptr) g_gl4fv(location, count, value);
                });
            } else if (std::strcmp(name, "glTexImage2D") == 0) {
                bit = 4; replacement = reinterpret_cast<void*>(+[](
                        unsigned int target, int level, int internalformat, int width, int height,
                        int border, unsigned int format, unsigned int type, const void* pixels) {
                    unsigned char red[8 * 2 * 3];
                    if (g_stationary_enabled.load(std::memory_order_relaxed) != 0 && pixels != nullptr
                            && width == 8 && height == 2 && format == 0x1907 && type == 0x1401
                            && caller_offset(__builtin_return_address(0)) == kStationaryTextureUpload) {
                        const int rgb = g_stationary_rgb.load(std::memory_order_relaxed);
                        const unsigned char r = static_cast<unsigned char>((rgb >> 16) & 0xFF);
                        const unsigned char g = static_cast<unsigned char>((rgb >> 8) & 0xFF);
                        const unsigned char b = static_cast<unsigned char>(rgb & 0xFF);
                        for (size_t i = 0; i < sizeof(red); i += 3) {
                            red[i] = r; red[i + 1] = g; red[i + 2] = b;
                        }
                        pixels = red;
                    }
                    if (g_glTexImage2D != nullptr) {
                        g_glTexImage2D(target, level, internalformat, width, height,
                                border, format, type, pixels);
                    }
                });
            }
            if (replacement == nullptr || (mask & bit) != 0) continue;
            auto* slot = reinterpret_cast<ElfW(Addr)*>(base + table[i].r_offset);
            if (replace_slot(slot, replacement)) mask |= bit;
        }
    };
    apply_table(jmprel, pltrelsz);
    apply_table(rela, relasz);
    g_patched_mask.store(mask, std::memory_order_release);
    return 1;
}

static void* guardian_installer(void*) {
    for (int attempt = 0; attempt < 200; ++attempt) {
        if (ensure_originals()) {
            dl_iterate_phdr(patch_guardian_relocations, nullptr);
            if (g_patched_mask.load(std::memory_order_acquire) == 7) {
                GLOGI("libguardian GL hooks installed; roomscale/stationary colours enabled");
                return nullptr;
            }
        }
        usleep(50000);
    }
    GLOGE("libguardian hook install timed out; patched mask=%d originals=%d/%d/%d",
            g_patched_mask.load(), g_gl4f != nullptr, g_gl4fv != nullptr,
            g_glTexImage2D != nullptr);
    return nullptr;
}

extern "C" JNIEXPORT void JNICALL
Java_dev_hidequestbloat_GuardianBoundaryColors_nativeSet(
        JNIEnv*, jclass, jint roomEnabled, jint roomColor,
        jint stationaryEnabled, jint stationaryColor) {
    g_room_enabled.store(roomEnabled == 0 ? 0 : 1, std::memory_order_relaxed);
    g_room_rgb.store(roomColor & 0x00FFFFFF, std::memory_order_relaxed);
    g_stationary_enabled.store(stationaryEnabled == 0 ? 0 : 1, std::memory_order_relaxed);
    g_stationary_rgb.store(stationaryColor & 0x00FFFFFF, std::memory_order_relaxed);
    bool expected = false;
    if (g_install_started.compare_exchange_strong(expected, true)) {
        pthread_t thread;
        if (pthread_create(&thread, nullptr, guardian_installer, nullptr) == 0) {
            pthread_detach(thread);
        } else {
            g_install_started.store(false, std::memory_order_release);
            GLOGE("pthread_create failed; Guardian colour hooks were not started");
        }
    }
}
