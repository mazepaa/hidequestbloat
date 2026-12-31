package dev.hidequestbloat;

import android.content.Context;
import android.content.pm.ApplicationInfo;

import de.robv.android.xposed.XposedBridge;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Reads, patches and intercepts the VrShell FBCLAY asset in memory. */
final class VrshellPathway {
    private static final String TAG = "HideQuestBloat/Pathway";
    private static final String VR_SHELL = "com.oculus.vrshell";
    private static final String ASSET = "assets/main.1.com.oculus.vrshell.obb.png";
    private static volatile boolean started;
    /** Set once the native patch was applied to this process. */
    private static volatile boolean loaded = false;

    private VrshellPathway() {}

    /** Called by LogGate when diagnostic logging is toggled in this process. */
    static void updateLogging(boolean enabled) {
        if (loaded) nativeSetLogging(enabled);
    }

    private static native byte[] nativePatchPackage(byte[] source, boolean animationEnabled,
            boolean snowflakesDisabled, boolean topCloudsDisabled, boolean windDisabled);
    private static native boolean nativeInstallBuffer(byte[] replacement);
    private static native boolean nativeStartWatcher();
    private static native void nativeSetLogging(boolean enabled);
    private static native void nativeSetTargetColor(int rgb);
    private static native void nativeSetSphericalWipeConfig(int rgb, boolean enabled, boolean disabled);
    private static native int nativeGetPulseAppliedColor();
    private static native boolean nativePulseFellBackToStock();
    private static native String nativeGetStatus();

    private static void loadNative() {
        LogGate.log("loading native library libvrshell_pathway.so");
        XposedBridge.log(TAG + ": before loadLibrary");
        System.loadLibrary("vrshell_pathway");
        XposedBridge.log(TAG + ": after loadLibrary");
        LogGate.log("native library loaded");
    }

    private static void status(String value) {
        LogGate.log(TAG + ": " + value);
    }

    /** Applies all requested VrShell FBCLAY changes in-process. */
    static void install(Context context) {
        final boolean animationEnabled = Prefs.vrShellAnimationEnabled(context);
        final boolean snowflakesDisabled = Prefs.vrShellSnowflakesDisabled(context);
        final boolean topCloudsDisabled = Prefs.vrShellTopCloudsDisabled(context);
        final boolean windDisabled = Prefs.vrShellWindDisabled(context);
        final boolean pulseEnabled = Prefs.vrShellSphericalWipeEnabled(context);
        final boolean pulseDisabled = Prefs.vrShellSphericalWipeDisabled(context);
        final int pulseColor = Prefs.vrShellSphericalWipeColor(context);
        XposedBridge.log(TAG + ": install called animation=" + animationEnabled
                + " snowflakes=" + snowflakesDisabled + " clouds=" + topCloudsDisabled
                + " wind=" + windDisabled + " pulse=" + pulseEnabled
                + " pulseOff=" + pulseDisabled + " started=" + started);
        if (!animationEnabled && !snowflakesDisabled && !topCloudsDisabled
                && !windDisabled && !pulseEnabled && !pulseDisabled) {
            status("skipped: stock animation and all effects enabled");
            return;
        }
        if (started) {
            status("skipped: already started");
            return;
        }
        started = true;
        XposedBridge.log(TAG + ": entering try");
        LogGate.log("install entered; animation=" + animationEnabled
                + " snowflakes_disabled=" + snowflakesDisabled
                + " top_clouds_disabled=" + topCloudsDisabled
                + " wind_disabled=" + windDisabled);
        try {
            loadNative();
            nativeSetLogging(Prefs.read(context, Keys.DIAGNOSTIC_LOGS) == 1);
            if (animationEnabled) nativeSetTargetColor(Prefs.vrShellPathwayColor(context));
            nativeSetSphericalWipeConfig(pulseColor, pulseEnabled, pulseDisabled);

            ApplicationInfo info = context.getPackageManager().getApplicationInfo(VR_SHELL, 0);
            LogGate.log("VrShell APK sourceDir=" + info.sourceDir
                    + " splits=" + (info.splitSourceDirs == null ? 0 : info.splitSourceDirs.length));
            byte[] original = readAsset(info);
            if (original.length < 1024 * 1024) {
                throw new IllegalStateException("VrShell resource is unexpectedly small ("
                        + original.length + " bytes)");
            }

            LogGate.log("source FBCLAY read successfully: " + original.length + " bytes");
            byte[] patched = nativePatchPackage(original, animationEnabled,
                    snowflakesDisabled, topCloudsDisabled, windDisabled);
            if (patched == null || patched.length != original.length) {
                // The native side publishes the exact reason (which block, how many bytes
                // short); without it a rejection is undiagnosable from the logs.
                String reason = null;
                try {
                    reason = nativeGetStatus();
                } catch (Throwable ignored) { }
                throw new IllegalStateException("FBCLAY patcher rejected this VrShell build"
                        + (reason == null || reason.isEmpty() ? "" : "; " + reason));
            }

            LogGate.log("native FBCLAY patch returned " + patched.length
                    + "; animation=" + animationEnabled
                    + " snowflakes_disabled=" + snowflakesDisabled
                    + " top_clouds_disabled=" + topCloudsDisabled
                    + " wind_disabled=" + windDisabled);
            if (pulseEnabled || pulseDisabled) {
                final int applied = nativeGetPulseAppliedColor();
                LogGate.log("launch pulse packed applied="
                        + (applied < 0 ? "stock" : "#" + Integer.toHexString(applied & 0xFFFFFF))
                        + " fallback=" + nativePulseFellBackToStock());
            }
            if (!nativeInstallBuffer(patched)) {
                throw new IllegalStateException("native interceptor refused the FBCLAY replacement");
            }
            loaded = true;
            status("VrShell replacement accepted (" + patched.length
                    + " bytes); only requested transition resources were changed; waiting for native GOT hook confirmation");
            if (!nativeStartWatcher()) {
                throw new IllegalStateException("native asset watcher could not be started");
            }
            startStatusReporter();
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": install exception " + t.getClass().getName()
                    + ": " + t.getMessage());
            fail(t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    /** Records when the native asset hooks become ready. */
    private static void startStatusReporter() {
        Thread reporter = new Thread(() -> {
            final int[] delays = {1000, 4000, 10000, 15000, 30000, 60000, 120000, 300000};
            boolean confirmed = false;
            for (int delay : delays) {
                try {
                    Thread.sleep(delay);
                    String nativeStatus = nativeGetStatus();
                    LogGate.log("native pathway status: " + nativeStatus);
                    if (!confirmed && nativeStatus != null && nativeStatus.contains("state=3")) {
                        LogGate.log("native pathway confirmed: all expected GOT hooks installed");
                        confirmed = true;
                    }
                    if (nativeStatus != null && nativeStatus.contains("state=4")) {
                        LogGate.log("native pathway failed: native status reported state=4");
                        return;
                    }
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (Throwable t) {
                    LogGate.log("native status query failed: " + t.getClass().getSimpleName()
                            + ": " + t.getMessage());
                    return;
                }
            }
            if (!confirmed) {
                LogGate.log("native pathway not confirmed after " + delays.length
                        + " status polls; GOT hooks may be missing");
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

    private static volatile String lastFailure = "";

    /**
     * Native patch status for the copied diagnostics. Native logging is attached to the
     * process that performed the patch (VrShell), so querying it from here yields the exact
     * block and byte counts when a patch was rejected.
     */
    static String statusForDiagnostics() {
        if (!lastFailure.isEmpty()) return "failed: " + lastFailure;
        return "ok (loaded=" + loaded + ")";
    }

    private static byte[] readAsset(ApplicationInfo info) throws Exception {
        java.util.ArrayList<String> apkPaths = new java.util.ArrayList<>();
        apkPaths.add(info.sourceDir);
        if (info.splitSourceDirs != null) {
            java.util.Collections.addAll(apkPaths, info.splitSourceDirs);
        }
        Exception last = null;
        for (String apkPath : apkPaths) {
            try (ZipFile apk = new ZipFile(apkPath)) {
                ZipEntry entry = apk.getEntry(ASSET);
                if (entry == null) continue;
                try (InputStream in = apk.getInputStream(entry);
                     ByteArrayOutputStream out = new ByteArrayOutputStream(
                             entry.getSize() > 0
                                     ? (int) Math.min(entry.getSize(), 16L * 1024 * 1024)
                                     : 64 * 1024)) {
                    byte[] buffer = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
                    status("loaded asset from " + apkPath + " (" + out.size() + " bytes)");
                    LogGate.log("asset found: " + ASSET + " in " + apkPath
                            + " (" + out.size() + " bytes)");
                    return out.toByteArray();
                }
            } catch (Exception e) {
                last = e;
            }
        }
        throw new IllegalStateException("FBCLAY asset not found in VrShell APKs"
                + (last == null ? "" : "; last error: " + last.getMessage()), last);
    }
}
