package dev.hidequestbloat;

/** Native AAsset hook for the VrShell pathway transition resource package. */
final class VrshellPathway {
    private static volatile boolean started;

    private VrshellPathway() {}

    static void install() {
        if (started) return;
        started = true;
        try {
            System.loadLibrary("vrshell_pathway");
            nativeInstall("/data/user/0/com.oculus.vrshell/files/vrshell_override.fbclay");
        } catch (Throwable t) {
            started = false;
            de.robv.android.xposed.XposedBridge.log(
                    "HideQuestBloat: VrShell pathway native hook failed: " + t);
        }
    }

    private static native void nativeInstall(String replacementPath);
}
