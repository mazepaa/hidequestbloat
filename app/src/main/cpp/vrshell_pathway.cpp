#include <jni.h>
#include <android/log.h>

// The Rust static library contains every JNI entry point and the native runtime.
// This tiny load hook forces the JNI bridge object out of the static archive.
extern "C" void hqb_force_link_jni_bridge();

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    if (vm == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, "HideQuestBloat", "HQB_NATIVE JNI_OnLoad failed: JavaVM is null");
        return JNI_ERR;
    }
    hqb_force_link_jni_bridge();
    __android_log_print(ANDROID_LOG_INFO, "HideQuestBloat",
            "HQB_NATIVE JNI_OnLoad success abi=arm64-v8a jni=1.6");
    return JNI_VERSION_1_6;
}
