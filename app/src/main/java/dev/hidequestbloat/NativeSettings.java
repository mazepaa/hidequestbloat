package dev.hidequestbloat;

/** Rust-owned settings policy shared by the Android adapter and hooked Quest processes. */
final class NativeSettings {
    static {
        // Prefs can be read (e.g. by LogGate.setContext) before any hook has loaded the
        // native library; loading it here makes the first settings snapshot reliable.
        // loadLibrary is idempotent for the same class loader.
        System.loadLibrary("vrshell_pathway");
    }

    private NativeSettings() {}

    static native int[] nativeNormalizeSettings(int[] values);
    static native int nativeNormalizeLanguage(String value);
}
