package dev.hidequestbloat;

import android.content.Context;

import de.robv.android.xposed.XposedBridge;

/** Installs the in-process VrShell post-decompression transition hook. */
final class VrshellPathway {
    private static final String TAG = "HideQuestBloat/Pathway";
    private static volatile boolean started;
    private static volatile String lastFailure = "";

    private VrshellPathway() {}

    private static native void nativeSetLogging(boolean enabled);
    private static native void nativeSetTargetColor(int rgb);
    private static native void nativeSetOptions(boolean animationEnabled,
            boolean snowflakesDisabled, boolean topCloudsDisabled, boolean windDisabled);
    private static native boolean nativeStartDirectWatcher();

    private static void status(String value) {
        LogGate.log(TAG + ": " + value);
    }

    static synchronized void install(Context context) {
        final boolean animation = Prefs.vrShellAnimationEnabled(context);
        final boolean snowflakes = Prefs.vrShellSnowflakesDisabled(context);
        final boolean clouds = Prefs.vrShellTopCloudsDisabled(context);
        final boolean wind = Prefs.vrShellWindDisabled(context);
        if (!animation && !snowflakes && !clouds && !wind) {
            status("skipped: stock transition and effects are enabled");
            return;
        }
        if (started) return;
        started = true;
        try {
            LogGate.log("loading native library libvrshell_pathway.so");
            System.loadLibrary("vrshell_pathway");
            nativeSetLogging(Prefs.read(context, Keys.DIAGNOSTIC_LOGS) == 1);
            if (animation) nativeSetTargetColor(Prefs.vrShellPathwayColor(context));
            nativeSetOptions(animation, snowflakes, clouds, wind);
            if (!nativeStartDirectWatcher()) {
                throw new IllegalStateException("VrShell Zstd hook could not be started");
            }
            status("direct decoded-buffer hook requested; FBCLAY is not read or rebuilt");
        } catch (Throwable error) {
            started = false;
            lastFailure = error.getClass().getSimpleName() + ": " + error.getMessage();
            status("failed: " + lastFailure);
            try {
                XposedBridge.log(TAG + ": " + lastFailure);
            } catch (Throwable ignored) {
                // A logging failure must never affect VrShell.
            }
        }
    }

    static String statusForDiagnostics() {
        if (!lastFailure.isEmpty()) return "failed: " + lastFailure;
        return "process-local direct hook; see HQB PATHWAY logcat markers";
    }
}
