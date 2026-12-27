package dev.hidequestbloat;

import android.content.Context;

import de.robv.android.xposed.XposedBridge;

/** Installs a post-decompression hook for VrShell transition resources. */
final class VrshellPathway {
    private static final String TAG = "HideQuestBloat/Pathway";
    private static volatile boolean started;
    private static volatile boolean loaded;
    private static volatile String lastFailure = "";

    private VrshellPathway() {}

    private static native void nativeSetLogging(boolean enabled);
    private static native void nativeSetTargetColor(int rgb);
    private static native void nativeSetOptions(boolean animationEnabled,
            boolean snowflakesDisabled, boolean topCloudsDisabled, boolean windDisabled);
    private static native boolean nativeStartDirectWatcher();
    private static native String nativeGetStatus();

    private static void loadNative() {
        LogGate.log("loading native library libvrshell_pathway.so");
        System.loadLibrary("vrshell_pathway");
        LogGate.log("native library loaded");
    }

    private static void status(String value) {
        LogGate.log(TAG + ": " + value);
    }

    /** Applies transition changes to decoded buffers without rebuilding FBCLAY. */
    static void install(Context context) {
        final boolean animationEnabled = Prefs.vrShellAnimationEnabled(context);
        final boolean snowflakesDisabled = Prefs.vrShellSnowflakesDisabled(context);
        final boolean topCloudsDisabled = Prefs.vrShellTopCloudsDisabled(context);
        final boolean windDisabled = Prefs.vrShellWindDisabled(context);
        if (!animationEnabled && !snowflakesDisabled && !topCloudsDisabled && !windDisabled) {
            status("skipped: stock animation and all effects enabled");
            return;
        }
        if (started) {
            status("skipped: already started");
            return;
        }
        started = true;
        try {
            loadNative();
            nativeSetLogging(Prefs.read(context, Keys.DIAGNOSTIC_LOGS) == 1);
            if (animationEnabled) nativeSetTargetColor(Prefs.vrShellPathwayColor(context));
            nativeSetOptions(animationEnabled, snowflakesDisabled, topCloudsDisabled, windDisabled);

            if (!nativeStartDirectWatcher()) {
                throw new IllegalStateException("direct Zstandard decode hook could not be started");
            }
            loaded = true;
            status("direct post-decompression hook started; FBCLAY is not read, rebuilt or replaced");
            startStatusReporter();
        } catch (Throwable t) {
            fail(t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    /** Records when libshell's Zstandard import has been redirected successfully. */
    private static void startStatusReporter() {
        Thread reporter = new Thread(() -> {
            final int[] delays = {1000, 4000, 10000, 15000, 30000, 60000, 120000, 300000};
            for (int delay : delays) {
                try {
                    Thread.sleep(delay);
                    String nativeStatus = nativeGetStatus();
                    LogGate.log("native direct pathway status: " + nativeStatus);
                    if (nativeStatus != null && nativeStatus.contains("state=3")) {
                        LogGate.log("direct Zstandard decode hook confirmed");
                        return;
                    }
                    if (nativeStatus != null && nativeStatus.contains("state=4")) return;
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (Throwable t) {
                    LogGate.log("native status query failed: " + t.getClass().getSimpleName()
                            + ": " + t.getMessage());
                    return;
                }
            }
        }, "HideQuestBloat-VrShellStatus");
        reporter.setDaemon(true);
        reporter.start();
    }

    private static void fail(String message) {
        started = false;
        lastFailure = message;
        status("failed: " + message);
        try {
            XposedBridge.log(TAG + ": " + message);
        } catch (Throwable ignored) {
            // logging must never take the shell down
        }
    }

    static String statusForDiagnostics() {
        // SettingsActivity and VrShell run in different processes. Static fields here
        // are not shared, so this method must never report the app process's false default.
        return "process-local status; see HQB PATHWAY logcat markers";
    }
}
