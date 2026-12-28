#include <jni.h>
#include <android/log.h>
#include <elf.h>
#include <link.h>
#include <pthread.h>
#include <sys/mman.h>
#include <unistd.h>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <string>
#include <vector>

#define LOG_TAG "HideQuestBloat/Pathway"
static std::atomic<bool> g_logging{false};
#define LOGI(...) do { if (g_logging.load(std::memory_order_relaxed)) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__); } while (0)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

extern "C" uint32_t hqb_process_decoded_resource(uint8_t* data, size_t len);
extern "C" void hqb_set_transition_options(uint8_t animation, uint8_t snowflakes,
        uint8_t clouds, uint8_t wind);
extern "C" void hqb_set_transition_color(uint32_t rgb);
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

struct ZSTD_DCtx_s;
using ZSTD_DCtx = ZSTD_DCtx_s;

namespace {

using ZstdDecompressFn = size_t (*)(ZSTD_DCtx*, void*, size_t, const void*, size_t);
std::atomic<ZstdDecompressFn> g_original_decompress{nullptr};
std::atomic<bool> g_started{false};
std::atomic<bool> g_patched{false};
std::atomic<bool> g_decode_hook_enabled{false};
std::atomic<bool> g_library_seen{false};
std::atomic<int> g_imports_seen{0};
std::atomic<int> g_slots_patched{0};
std::atomic<int> g_mesh_patches{0};
std::atomic<int> g_entry_patches{0};
std::atomic<int> g_transition_patches{0};
std::atomic<int> g_particle_patches{0};
std::atomic<int> g_incomplete_reports{0};

void write_status(const char* stage) {
    __android_log_print(ANDROID_LOG_INFO, "LSPosed-Bridge",
            "HideQuestBloat/Pathway: NATIVE_STATUS stage=%s library_seen=%d imports_seen=%d slots_patched=%d decode_hook=%d mesh_patches=%d entry_patches=%d transition_patches=%d particle_patches=%d",
            stage, g_library_seen.load(std::memory_order_relaxed) ? 1 : 0,
            g_imports_seen.load(std::memory_order_relaxed),
            g_slots_patched.load(std::memory_order_relaxed),
            g_decode_hook_enabled.load(std::memory_order_relaxed) ? 1 : 0,
            g_mesh_patches.load(std::memory_order_relaxed),
            g_entry_patches.load(std::memory_order_relaxed),
            g_transition_patches.load(std::memory_order_relaxed),
            g_particle_patches.load(std::memory_order_relaxed));
}

size_t hook_zstd_decompress(ZSTD_DCtx* context, void* destination, size_t capacity,
                            const void* source, size_t compressed_size) {
    const auto original = g_original_decompress.load(std::memory_order_acquire);
    if (original == nullptr) return static_cast<size_t>(-1);
    const size_t decoded = original(context, destination, capacity, source, compressed_size);
    if (destination == nullptr || decoded == 0 || decoded > capacity) return decoded;

    // Avoid a Rust FFI call for the overwhelmingly common unrelated resources.
    const bool candidate = decoded == 48'192 || decoded == 48'800 ||
            decoded == 34'032 || decoded == 24'377 || decoded == 21'583 ||
            (decoded <= 65'536 && static_cast<const uint8_t*>(destination)[0] == '{');
    if (!candidate) return decoded;

    const uint32_t flags = hqb_process_decoded_resource(
            static_cast<uint8_t*>(destination), decoded);
    if ((flags & 0x07U) != 0) g_mesh_patches.fetch_add(1, std::memory_order_relaxed);
    if ((flags & 0x08U) != 0) g_entry_patches.fetch_add(1, std::memory_order_relaxed);
    if ((flags & 0x10U) != 0) g_transition_patches.fetch_add(1, std::memory_order_relaxed);
    if ((flags & 0x20U) != 0) g_particle_patches.fetch_add(1, std::memory_order_relaxed);
    return decoded;
}

bool replace_slot(ElfW(Addr)* slot, void* replacement) {
    if (slot == nullptr || replacement == nullptr) return false;
    const long page_size = sysconf(_SC_PAGESIZE);
    if (page_size <= 0) return false;
    const uintptr_t page = reinterpret_cast<uintptr_t>(slot) &
            ~static_cast<uintptr_t>(page_size - 1);
    if (mprotect(reinterpret_cast<void*>(page), static_cast<size_t>(page_size),
                 PROT_READ | PROT_WRITE) != 0) return false;
    *slot = reinterpret_cast<ElfW(Addr)>(replacement);
    // libshell's relocation pages are RELRO/read-only after relocation.
    const bool restored = mprotect(reinterpret_cast<void*>(page),
            static_cast<size_t>(page_size), PROT_READ) == 0;
    return restored;
}

int patch_relocations(dl_phdr_info* info, size_t, void*) {
    if (info == nullptr || info->dlpi_name == nullptr ||
            std::strstr(info->dlpi_name, "libshell.so") == nullptr) return 0;

    g_library_seen.store(true, std::memory_order_relaxed);
    const uintptr_t base = static_cast<uintptr_t>(info->dlpi_addr);
    const ElfW(Dyn)* dynamic = nullptr;
    for (ElfW(Half) i = 0; i < info->dlpi_phnum; ++i) {
        if (info->dlpi_phdr[i].p_type == PT_DYNAMIC) {
            dynamic = reinterpret_cast<const ElfW(Dyn)*>(
                    base + info->dlpi_phdr[i].p_vaddr);
            break;
        }
    }
    if (dynamic == nullptr) return 1;

    const ElfW(Sym)* symtab = nullptr;
    const char* strtab = nullptr;
    const void* jmprel = nullptr;
    const void* rela_table = nullptr;
    const void* rel_table = nullptr;
    size_t relasz = 0;
    size_t relsz = 0;
    size_t pltrelsz = 0;
    ElfW(Sword) pltrel = DT_RELA;
    for (const ElfW(Dyn)* entry = dynamic; entry->d_tag != DT_NULL; ++entry) {
        switch (entry->d_tag) {
            case DT_SYMTAB: symtab = reinterpret_cast<const ElfW(Sym)*>(base + entry->d_un.d_ptr); break;
            case DT_STRTAB: strtab = reinterpret_cast<const char*>(base + entry->d_un.d_ptr); break;
            case DT_JMPREL: jmprel = reinterpret_cast<const void*>(base + entry->d_un.d_ptr); break;
            case DT_RELA: rela_table = reinterpret_cast<const void*>(base + entry->d_un.d_ptr); break;
            case DT_RELASZ: relasz = static_cast<size_t>(entry->d_un.d_val); break;
            case DT_REL: rel_table = reinterpret_cast<const void*>(base + entry->d_un.d_ptr); break;
            case DT_RELSZ: relsz = static_cast<size_t>(entry->d_un.d_val); break;
            case DT_PLTRELSZ: pltrelsz = static_cast<size_t>(entry->d_un.d_val); break;
            case DT_PLTREL: pltrel = static_cast<ElfW(Sword)>(entry->d_un.d_val); break;
        }
    }
    if (symtab == nullptr || strtab == nullptr) return 1;

    int matched = 0;
    int patched = 0;
    ElfW(Addr)* seen_slots[8] = {};
    size_t seen_count = 0;
    auto apply = [&](ElfW(Addr) offset, ElfW(Xword) info_value) {
        const auto type = ELF64_R_TYPE(info_value);
        if (type != R_AARCH64_JUMP_SLOT && type != R_AARCH64_GLOB_DAT) return;
        const size_t symbol_index = ELF64_R_SYM(info_value);
        const char* name = strtab + symtab[symbol_index].st_name;
        if (std::strcmp(name, "ZSTD_decompressDCtx") != 0) return;

        auto* slot = reinterpret_cast<ElfW(Addr)*>(base + offset);
        for (size_t i = 0; i < seen_count; ++i) if (seen_slots[i] == slot) return;
        if (seen_count < 8) seen_slots[seen_count++] = slot;
        ++matched;

        const auto current = reinterpret_cast<ZstdDecompressFn>(*slot);
        if (current == nullptr) return;
        if (current != hook_zstd_decompress) {
            g_original_decompress.store(current, std::memory_order_release);
            if (!replace_slot(slot, reinterpret_cast<void*>(hook_zstd_decompress))) return;
        }
        ++patched;
        LOGI("patched libshell ZSTD_decompressDCtx relocation type=%u",
                static_cast<unsigned>(type));
    };

    if (rela_table != nullptr && relasz != 0) {
        const auto* entries = static_cast<const ElfW(Rela)*>(rela_table);
        for (size_t i = 0; i < relasz / sizeof(ElfW(Rela)); ++i)
            apply(entries[i].r_offset, entries[i].r_info);
    }
    if (rel_table != nullptr && relsz != 0) {
        const auto* entries = static_cast<const ElfW(Rel)*>(rel_table);
        for (size_t i = 0; i < relsz / sizeof(ElfW(Rel)); ++i)
            apply(entries[i].r_offset, entries[i].r_info);
    }
    if (jmprel != nullptr && pltrelsz != 0) {
        if (pltrel == DT_RELA) {
            const auto* entries = static_cast<const ElfW(Rela)*>(jmprel);
            for (size_t i = 0; i < pltrelsz / sizeof(ElfW(Rela)); ++i)
                apply(entries[i].r_offset, entries[i].r_info);
        } else if (pltrel == DT_REL) {
            const auto* entries = static_cast<const ElfW(Rel)*>(jmprel);
            for (size_t i = 0; i < pltrelsz / sizeof(ElfW(Rel)); ++i)
                apply(entries[i].r_offset, entries[i].r_info);
        }
    }

    g_imports_seen.store(matched, std::memory_order_relaxed);
    g_slots_patched.store(patched, std::memory_order_relaxed);
    if (matched > 0 && patched == matched &&
            g_original_decompress.load(std::memory_order_acquire) != nullptr) {
        g_patched.store(true, std::memory_order_release);
        write_status("hooks_installed");
        LOGI("direct decoded-buffer hook installed");
    } else {
        const int report = g_incomplete_reports.fetch_add(1, std::memory_order_relaxed) + 1;
        if (report == 1 || report % 50 == 0) {
            LOGE("libshell ZSTD hook incomplete: matched=%d patched=%d", matched, patched);
            write_status("hook_incomplete");
        }
    }
    return 1;
}

void* worker(void*) {
    write_status("watcher_started");
    for (int attempt = 0; attempt < 600 && !g_patched.load(std::memory_order_acquire); ++attempt) {
        dl_iterate_phdr(patch_relocations, nullptr);
        if (!g_patched.load(std::memory_order_acquire)) usleep(100'000);
    }
    if (!g_patched.load(std::memory_order_acquire)) {
        LOGE("timed out waiting for libshell.so ZSTD_decompressDCtx");
        write_status("timeout_no_hooks");
    }
    return nullptr;
}

} // namespace

extern "C" JNIEXPORT void JNICALL
Java_dev_hidequestbloat_VrshellPathway_nativeSetLogging(JNIEnv*, jclass, jboolean enabled) {
    g_logging.store(enabled == JNI_TRUE, std::memory_order_relaxed);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_hidequestbloat_VrshellPathway_nativeSetTargetColor(JNIEnv*, jclass, jint rgb) {
    if (rgb < 0 || rgb > 0xFFFFFF) return;
    hqb_set_transition_color(static_cast<uint32_t>(rgb));
    __android_log_print(ANDROID_LOG_INFO, "LSPosed-Bridge",
            "HideQuestBloat/Pathway: target colour #%06X", rgb & 0xFFFFFF);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_hidequestbloat_VrshellPathway_nativeSetOptions(
        JNIEnv*, jclass, jboolean animation, jboolean snowflakes,
        jboolean upper_clouds, jboolean wind) {
    hqb_set_transition_options(animation == JNI_TRUE ? 1 : 0,
            snowflakes == JNI_TRUE ? 1 : 0,
            upper_clouds == JNI_TRUE ? 1 : 0,
            wind == JNI_TRUE ? 1 : 0);
    const bool enabled = animation == JNI_TRUE || snowflakes == JNI_TRUE ||
            upper_clouds == JNI_TRUE || wind == JNI_TRUE;
    g_decode_hook_enabled.store(enabled, std::memory_order_release);
    write_status("decode_options_set");
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_hidequestbloat_VrshellPathway_nativeStartDirectWatcher(JNIEnv*, jclass) {
    if (!g_decode_hook_enabled.load(std::memory_order_acquire)) return JNI_FALSE;
    if (g_started.exchange(true, std::memory_order_acq_rel)) return JNI_TRUE;
    pthread_t thread;
    const int result = pthread_create(&thread, nullptr, worker, nullptr);
    if (result != 0) {
        LOGE("pthread_create failed for direct decode watcher: %d", result);
        g_started.store(false, std::memory_order_release);
        return JNI_FALSE;
    }
    pthread_detach(thread);
    LOGI("direct Zstandard post-decompression watcher started");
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
class JavaStringArray {
public:
    explicit JavaStringArray(JNIEnv* env) : env_(env) {}
    JavaStringArray(const JavaStringArray&) = delete;
    JavaStringArray& operator=(const JavaStringArray&) = delete;
    ~JavaStringArray() {
        for (const Entry& entry : entries_) {
            if (entry.chars != nullptr) env_->ReleaseStringUTFChars(entry.value, entry.chars);
            if (entry.value != nullptr) env_->DeleteLocalRef(entry.value);
        }
    }
    bool read(jobjectArray array) {
        if (array == nullptr) return false;
        const jsize count = env_->GetArrayLength(array);
        if (env_->ExceptionCheck()) return false;
        entries_.reserve(static_cast<size_t>(count));
        views_.reserve(static_cast<size_t>(count));
        static const uint8_t empty[] = {0};
        for (jsize i = 0; i < count; ++i) {
            auto value = static_cast<jstring>(env_->GetObjectArrayElement(array, i));
            if (env_->ExceptionCheck()) return false;
            entries_.push_back(Entry{value, nullptr});
            if (value == nullptr) {
                views_.push_back(HqbStringView{empty, 0});
                continue;
            }
            const char* chars = env_->GetStringUTFChars(value, nullptr);
            if (chars == nullptr) return false;
            entries_.back().chars = chars;
            views_.push_back(HqbStringView{
                    reinterpret_cast<const uint8_t*>(chars), std::strlen(chars)});
        }
        return true;
    }
    const std::vector<HqbStringView>& views() const { return views_; }
private:
    struct Entry { jstring value; const char* chars; };
    JNIEnv* env_;
    std::vector<Entry> entries_;
    std::vector<HqbStringView> views_;
};
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeIsHiddenPackage(JNIEnv* env, jclass, jstring input) {
    if (input == nullptr) return JNI_FALSE;
    const char* chars = env->GetStringUTFChars(input, nullptr);
    if (chars == nullptr) return JNI_FALSE;
    const bool hidden = hqb_is_hidden_package(
            reinterpret_cast<const uint8_t*>(chars), std::strlen(chars)) != 0;
    env->ReleaseStringUTFChars(input, chars);
    return hidden ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeContainsHiddenPackage(JNIEnv* env, jclass, jstring input) {
    if (input == nullptr) return JNI_FALSE;
    const char* chars = env->GetStringUTFChars(input, nullptr);
    if (chars == nullptr) return JNI_FALSE;
    const bool contains = hqb_contains_hidden_package(
            reinterpret_cast<const uint8_t*>(chars), std::strlen(chars)) != 0;
    env->ReleaseStringUTFChars(input, chars);
    return contains ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeIsLightningPackage(JNIEnv* env, jclass, jstring input) {
    if (input == nullptr) return JNI_FALSE;
    const char* chars = env->GetStringUTFChars(input, nullptr);
    if (chars == nullptr) return JNI_FALSE;
    const bool lightning = hqb_is_lightning_package(
            reinterpret_cast<const uint8_t*>(chars), std::strlen(chars)) != 0;
    env->ReleaseStringUTFChars(input, chars);
    return lightning ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jbooleanArray JNICALL
Java_dev_hidequestbloat_DockLibraryHook_nativeFilterPackages(
        JNIEnv* env, jclass, jobjectArray package_names) {
    JavaStringArray package_strings(env);
    if (!package_strings.read(package_names)) return nullptr;
    const auto& packages = package_strings.views();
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
    JavaStringArray package_strings(env);
    JavaStringArray kind_strings(env);
    if (!package_strings.read(package_names) || !kind_strings.read(item_kind_names)) return nullptr;
    const auto& packages = package_strings.views();
    const auto& kinds = kind_strings.views();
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
    JavaStringArray kind_strings(env);
    if (!kind_strings.read(item_kind_names)) return nullptr;
    const auto& kinds = kind_strings.views();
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
    JavaStringArray package_strings(env);
    if (!package_strings.read(package_names)) return nullptr;
    const auto& packages = package_strings.views();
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

