package dev.hidequestbloat;

import android.content.Context;
import android.content.pm.ApplicationInfo;

import de.robv.android.xposed.XposedBridge;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Builds and installs the VrShell transition patch entirely in memory.
 *
 * <p>Everything happens inside the VrShell process, which the LSPosed hook already owns:
 * the FBCLAY container is read from the installed APK, patched in native code, and handed
 * back to the native interceptor as a buffer. No file is written, no {@code su} is spawned
 * and no other process root is touched, so a failure here cannot stall or kill the shell.
 */
final class VrshellPathway {
    private static final String TAG = "HideQuestBloat/Pathway";
    private static final String VR_SHELL = "com.oculus.vrshell";
    private static final String ASSET = "assets/main.1.com.oculus.vrshell.obb.png";
    private static volatile boolean started;

    private VrshellPathway() {}

    private static native byte[] nativePatchPackage(byte[] source, boolean pathwayEnabled,
            boolean snowflakesEnabled, boolean windBandsEnabled, boolean cloudsEnabled,
            boolean pulsePatchNeeded, boolean pulseEnabled, int pulseRgb);
    private static native boolean nativeInstallBuffer(byte[] replacement);
    private static native boolean nativeStartWatcher();
    private static native void nativeSetLogging(boolean enabled);
    private static native void nativeSetTargetColor(int rgb);
    private static native String nativeGetStatus();

    private static void loadNative() {
        LogGate.log("loading native library libvrshell_pathway.so");
        System.loadLibrary("vrshell_pathway");
        LogGate.log("native library loaded");
    }

    private static void status(String value) {
        LogGate.log(TAG + ": " + value);
    }

    /** Applies all requested VrShell FBCLAY changes in-process. */
    static void install(Context context) {
        final boolean pathwayEnabled = Prefs.vrShellPathwayEnabled(context);
        final boolean snowflakesEnabled = Prefs.snowflakesEnabled(context);
        final boolean windBandsEnabled = Prefs.windBandsEnabled(context);
        final boolean cloudsEnabled = Prefs.cloudsEnabled(context);
        final boolean pulseEnabled = Prefs.vrShellPulseEnabled(context);
        final int pulseColor = Prefs.vrShellPulseColor(context);
        final boolean pulsePatchNeeded = !pulseEnabled
                || pulseColor != Prefs.DEFAULT_PULSE_COLOR;
        if (!pathwayEnabled && snowflakesEnabled && windBandsEnabled && cloudsEnabled
                && !pulsePatchNeeded) {
            status("skipped: all scene, transition and pulse patches disabled or stock");
            return;
        }
        if (started) {
            status("skipped: already started");
            return;
        }
        started = true;
        LogGate.log("install entered; pathway=" + pathwayEnabled
                + " snowflakes=" + snowflakesEnabled
                + " wind_bands=" + windBandsEnabled
                + " clouds=" + cloudsEnabled
                + " pulse_enabled=" + pulseEnabled
                + " pulse_patch=" + pulsePatchNeeded
                + " pulse_color=#" + String.format(java.util.Locale.US, "%06X", pulseColor));
        try {
            loadNative();
            nativeSetLogging(Prefs.read(context, Keys.DIAGNOSTIC_LOGS) == 1);
            // Cloud-only changes also recolour the sky layers when transition customization is off.
            nativeSetTargetColor(Prefs.vrShellPathwayColor(context));

            ApplicationInfo info = context.getPackageManager().getApplicationInfo(VR_SHELL, 0);
            LogGate.log("VrShell APK sourceDir=" + info.sourceDir
                    + " splits=" + (info.splitSourceDirs == null ? 0 : info.splitSourceDirs.length));
            byte[] original = readAsset(info);
            if (original.length < 1024 * 1024) {
                throw new IllegalStateException("VrShell resource is unexpectedly small ("
                        + original.length + " bytes)");
            }

            LogGate.log("source FBCLAY read successfully: " + original.length + " bytes");
            byte[] patched = nativePatchPackage(original, pathwayEnabled,
                    snowflakesEnabled, windBandsEnabled, cloudsEnabled,
                    pulsePatchNeeded, pulseEnabled, pulseColor);
            if (patched == null || patched.length != original.length) {
                throw new IllegalStateException("FBCLAY patcher rejected this VrShell build");
            }

            LogGate.log("native FBCLAY patch returned " + patched.length + " bytes"
                    + "; snowflakes=" + snowflakesEnabled
                    + "; wind_bands=" + windBandsEnabled
                    + "; clouds=" + cloudsEnabled
                    + "; pulse_patch=" + pulsePatchNeeded
                    + "; pulse_enabled=" + pulseEnabled);
            if (!nativeInstallBuffer(patched)) {
                throw new IllegalStateException("native interceptor refused the FBCLAY replacement");
            }
            status("VrShell replacement accepted (" + patched.length
                    + " bytes); snow/wind/cloud options applied"
                    + "; GOT hook installation is pending");
            if (!nativeStartWatcher()) {
                throw new IllegalStateException("native asset watcher could not be started");
            }
            startStatusReporter();
        } catch (Throwable t) {
            fail(t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    /**
     * Native hook installation is asynchronous: accepting the FBCLAY buffer does not mean
     * libshell.so has been found or its GOT entries have been replaced. Capture real counters
     * from the native watcher so the copied diagnostics distinguish each stage.
     */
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
        status("failed: " + message);
        try {
            XposedBridge.log(TAG + ": " + message);
        } catch (Throwable ignored) {
            // logging must never take the shell down
        }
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
