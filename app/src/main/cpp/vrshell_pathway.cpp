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
#include <mutex>
#include <string>
#include <unordered_map>
#include <atomic>

#define LOG_TAG "HideQuestBloat/Pathway"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

using OpenFn = AAsset* (*)(AAssetManager*, const char*, int);
using BufferFn = const void* (*)(const AAsset*);
using LengthFn = off64_t (*)(const AAsset*);
using ReadFn = int (*)(AAsset*, void*, size_t);
using RemainingFn = off64_t (*)(const AAsset*);
using SeekFn = off64_t (*)(AAsset*, off64_t, int);
using CloseFn = void (*)(AAsset*);

static OpenFn g_open = nullptr;
static BufferFn g_get_buffer = nullptr;
static LengthFn g_get_length = nullptr;
static ReadFn g_read = nullptr;
static RemainingFn g_remaining = nullptr;
static SeekFn g_seek = nullptr;
static SeekFn g_seek_legacy = nullptr;
static CloseFn g_close = nullptr;

static std::mutex g_asset_mutex;
static std::unordered_map<AAsset*, off64_t> g_cursors;
static const uint8_t* g_replacement = nullptr;
static size_t g_replacement_size = 0;
static std::string g_replacement_path;
static std::atomic<bool> g_started{false};
static std::atomic<bool> g_patched{false};

static bool is_target_asset(const char* name) {
    return name && std::strstr(name, "com.oculus.vrshell.obb.png") != nullptr;
}

static AAsset* hook_open(AAssetManager* manager, const char* filename, int mode) {
    AAsset* asset = g_open ? g_open(manager, filename, mode) : nullptr;
    if (asset && is_target_asset(filename)) {
        std::lock_guard<std::mutex> lock(g_asset_mutex);
        g_cursors[asset] = 0;
        LOGI("intercepted asset open: %s", filename);
    }
    return asset;
}

static const void* hook_get_buffer(const AAsset* asset) {
    {
        std::lock_guard<std::mutex> lock(g_asset_mutex);
        if (g_cursors.find(const_cast<AAsset*>(asset)) != g_cursors.end()) {
            return g_replacement;
        }
    }
    return g_get_buffer ? g_get_buffer(asset) : nullptr;
}

static off64_t hook_get_length(const AAsset* asset) {
    {
        std::lock_guard<std::mutex> lock(g_asset_mutex);
        if (g_cursors.find(const_cast<AAsset*>(asset)) != g_cursors.end()) {
            return static_cast<off64_t>(g_replacement_size);
        }
    }
    return g_get_length ? g_get_length(asset) : 0;
}

static int hook_read(AAsset* asset, void* buffer, size_t count) {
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

static off64_t hook_remaining(const AAsset* asset) {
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

static off64_t hook_seek_common(AAsset* asset, off64_t offset, int whence, SeekFn original) {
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

static off64_t hook_seek64(AAsset* asset, off64_t offset, int whence) {
    return hook_seek_common(asset, offset, whence, g_seek);
}

static off64_t hook_seek_legacy(AAsset* asset, off64_t offset, int whence) {
    return hook_seek_common(asset, offset, whence, g_seek_legacy);
}

static void hook_close(AAsset* asset) {
    {
        std::lock_guard<std::mutex> lock(g_asset_mutex);
        g_cursors.erase(asset);
    }
    if (g_close) g_close(asset);
}

static void* resolve_android(const char* name) {
    static void* android = dlopen("libandroid.so", RTLD_NOW | RTLD_LOCAL);
    return android ? dlsym(android, name) : nullptr;
}

static bool resolve_originals() {
    g_open = reinterpret_cast<OpenFn>(resolve_android("AAssetManager_open"));
    g_get_buffer = reinterpret_cast<BufferFn>(resolve_android("AAsset_getBuffer"));
    g_get_length = reinterpret_cast<LengthFn>(resolve_android("AAsset_getLength64"));
    g_read = reinterpret_cast<ReadFn>(resolve_android("AAsset_read"));
    g_remaining = reinterpret_cast<RemainingFn>(resolve_android("AAsset_getRemainingLength64"));
    g_seek = reinterpret_cast<SeekFn>(resolve_android("AAsset_seek64"));
    g_seek_legacy = reinterpret_cast<SeekFn>(resolve_android("AAsset_seek"));
    g_close = reinterpret_cast<CloseFn>(resolve_android("AAsset_close"));
    return g_open && g_get_buffer && g_get_length && g_read && g_remaining && g_seek && g_seek_legacy && g_close;
}

static bool make_slot_writable(ElfW(Addr)* slot) {
    const long page_size = sysconf(_SC_PAGESIZE);
    if (page_size <= 0) return false;
    const uintptr_t page = reinterpret_cast<uintptr_t>(slot) &
            ~static_cast<uintptr_t>(page_size - 1);
    return mprotect(reinterpret_cast<void*>(page), static_cast<size_t>(page_size),
                    PROT_READ | PROT_WRITE) == 0;
}

static void restore_slot_readonly(ElfW(Addr)* slot) {
    const long page_size = sysconf(_SC_PAGESIZE);
    if (page_size <= 0) return;
    const uintptr_t page = reinterpret_cast<uintptr_t>(slot) &
            ~static_cast<uintptr_t>(page_size - 1);
    // libshell's PLT/GOT lies in its RELRO segment after relocation.
    mprotect(reinterpret_cast<void*>(page), static_cast<size_t>(page_size), PROT_READ);
}

static bool replace_slot(ElfW(Addr)* slot, void* replacement) {
    if (!slot || !replacement || !make_slot_writable(slot)) return false;
    *slot = reinterpret_cast<ElfW(Addr)>(replacement);
    restore_slot_readonly(slot);
    return true;
}

static int patch_relocations(dl_phdr_info* info, size_t, void*) {
    if (!info || !info->dlpi_name || std::strstr(info->dlpi_name, "libshell.so") == nullptr) {
        return 0;
    }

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
    size_t pltrelsz = 0;
    ElfW(Sword) pltrel = DT_RELA;
    for (const ElfW(Dyn)* d = dynamic; d->d_tag != DT_NULL; ++d) {
        switch (d->d_tag) {
            case DT_SYMTAB: symtab = reinterpret_cast<const ElfW(Sym)*>(base + d->d_un.d_ptr); break;
            case DT_STRTAB: strtab = reinterpret_cast<const char*>(base + d->d_un.d_ptr); break;
            case DT_JMPREL: jmprel = reinterpret_cast<const void*>(base + d->d_un.d_ptr); break;
            case DT_PLTRELSZ: pltrelsz = static_cast<size_t>(d->d_un.d_val); break;
            case DT_PLTREL: pltrel = static_cast<ElfW(Sword)>(d->d_un.d_val); break;
        }
    }
    if (!symtab || !strtab || !jmprel || pltrelsz == 0) return 0;

    int patched = 0;
    auto apply = [&](ElfW(Addr) offset, ElfW(Xword) info_value) {
        if (ELF64_R_TYPE(info_value) != R_AARCH64_JUMP_SLOT) return;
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
        auto* slot = reinterpret_cast<ElfW(Addr)*>(base + offset);
        if (replace_slot(slot, replacement)) {
            ++patched;
            LOGI("patched libshell import %s", name);
        } else {
            LOGE("could not patch GOT slot for %s", name);
        }
    };

    if (pltrel == DT_RELA) {
        const auto* rel = static_cast<const ElfW(Rela)*>(jmprel);
        const size_t count = pltrelsz / sizeof(ElfW(Rela));
        for (size_t i = 0; i < count; ++i) apply(rel[i].r_offset, rel[i].r_info);
    } else if (pltrel == DT_REL) {
        const auto* rel = static_cast<const ElfW(Rel)*>(jmprel);
        const size_t count = pltrelsz / sizeof(ElfW(Rel));
        for (size_t i = 0; i < count; ++i) apply(rel[i].r_offset, rel[i].r_info);
    }
    if (patched > 0) {
        LOGI("libshell pathway asset hooks installed (%d GOT entries)", patched);
        g_patched.store(true);
    }
    return 1;
}

static bool load_replacement() {
    if (g_replacement) return true;
    const int fd = open(g_replacement_path.c_str(), O_RDONLY | O_CLOEXEC);
    if (fd < 0) return false;
    struct stat st {};
    if (fstat(fd, &st) != 0 || st.st_size < 64) {
        close(fd);
        return false;
    }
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
    return true;
}

static void* worker(void*) {
    for (int attempt = 0; attempt < 600 && !g_patched.load(); ++attempt) {
        if (load_replacement() && resolve_originals()) {
            dl_iterate_phdr(patch_relocations, nullptr);
        } else if (g_replacement) {
            LOGE("could not resolve required libandroid AAsset functions");
            return nullptr;
        }
        if (!g_patched.load()) usleep(100000);
    }
    if (!g_patched.load()) LOGE("timed out waiting for libshell.so or replacement package");
    return nullptr;
}

extern "C" JNIEXPORT void JNICALL
Java_dev_hidequestbloat_VrshellPathway_nativeInstall(JNIEnv* env, jclass, jstring path) {
    if (g_started.exchange(true)) return;
    const char* value = env->GetStringUTFChars(path, nullptr);
    if (!value) {
        g_started.store(false);
        return;
    }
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
