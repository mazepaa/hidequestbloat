package dev.hidequestbloat;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.util.Log;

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

    private static native byte[] nativePatchPackage(byte[] source, int effects);
    private static native boolean nativeInstallBuffer(byte[] replacement);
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

    /** Applies the patch in-process. Safe to call more than once; only the first run acts. */
    static void install(Context context) {
        if (!Prefs.vrShellPathwayEnabled(context)) {
            status("skipped: disabled");
            return;
        }
        if (started) {
            status("skipped: already started");
            return;
        }
        started = true;
        LogGate.log("install entered; pathway enabled");
        try {
            loadNative();
            nativeSetLogging(Prefs.read(context, Keys.DIAGNOSTIC_LOGS) == 1);
            nativeSetTargetColor(Prefs.vrShellPathwayColor(context));
            // Bit layout shared with the native patcher.
            final int FLAG_SNOWFLAKES = 1;   // both sphere particle groups
            final int FLAG_WIND = 2;
            final int FLAG_CLOUDS = 4;       // sky dome + sky_paint layer
            final int FLAG_PULSE = 8;
            int effects = 0;
            if (Prefs.read(context, Keys.VRSHELL_SNOWFLAKES, 0) == 1) effects |= FLAG_SNOWFLAKES;
            if (Prefs.read(context, Keys.VRSHELL_WIND, 0) == 1) effects |= FLAG_WIND;
            if (Prefs.read(context, Keys.VRSHELL_CLOUDS, 1) == 1) effects |= FLAG_CLOUDS;
            if (Prefs.read(context, Keys.VRSHELL_PULSE, 1) == 1) effects |= FLAG_PULSE;
            LogGate.log("transition effects mask=" + effects
                    + " (group1=" + ((effects & 1) != 0)
                    + ", group2=" + ((effects & 2) != 0)
                    + ", wind=" + ((effects & 4) != 0)
                    + ", sky_paint=" + ((effects & 8) != 0)
                    + ", upper_sky_dome=" + ((effects & 16) != 0) + ")");

            LogGate.log("native logging enabled="
                    + (Prefs.read(context, Keys.DIAGNOSTIC_LOGS) == 1));
            ApplicationInfo info = context.getPackageManager().getApplicationInfo(VR_SHELL, 0);
            LogGate.log("VrShell APK sourceDir=" + info.sourceDir
                    + " splits=" + (info.splitSourceDirs == null ? 0 : info.splitSourceDirs.length));
            byte[] original = readAsset(info);
            if (original.length < 1024 * 1024) {
                fail("VrShell resource is unexpectedly small (" + original.length + " bytes)");
                return;
            }

            LogGate.log("source FBCLAY read successfully: " + original.length + " bytes");
            byte[] patched = nativePatchPackage(original, effects);
            if (patched == null || patched.length < original.length / 2) {
                fail("FBCLAY patcher rejected this VrShell build");
                return;
            }

            LogGate.log("native FBCLAY patch returned " + patched.length + " bytes");
            if (!nativeInstallBuffer(patched)) {
                fail("native interceptor refused the replacement buffer");
                return;
            }
            status("replacement buffer accepted (" + patched.length + " bytes); GOT hook installation is pending");
            LogGate.log("nativeInstallBuffer accepted replacement; waiting for native hook status");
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
        }, "HideQuestBloat-PathwayStatus");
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
                     ByteArrayOutputStream out = new ByteArrayOutputStream()) {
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
