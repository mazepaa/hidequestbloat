package dev.hidequestbloat;

/** Shared Rust-backed numeric settings policy used by the UI and SystemUX hooks. */
final class NativeSettings {
    private NativeSettings() {}

    static native int nativeClampDockInset(int value);
    static native int nativeNormalizeDockLayoutMode(int value);
    static native int nativeClampDockPinLimit(int value);
    static native int nativeClampDockRecentLimit(int value);
    static native int nativeNormalizeDockLengthSlider(int value);
}
