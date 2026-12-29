package dev.hidequestbloat;

/** Rust-owned settings policy shared by the Android adapter and hooked Quest processes. */
final class NativeSettings {
    private NativeSettings() {}

    static native int[] nativeNormalizeSettings(int[] values);
    static native int nativeNormalizeDockLengthSlider(int value);
}
