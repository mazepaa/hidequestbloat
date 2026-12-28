#include <jni.h>

// The Rust static library contains every JNI entry point and the native runtime.
// This tiny load hook forces the JNI bridge object out of the static archive.
extern "C" void hqb_force_link_jni_bridge();

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM*, void*) {
    hqb_force_link_jni_bridge();
    return JNI_VERSION_1_6;
}
