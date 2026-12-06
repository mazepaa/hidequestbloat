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

    private static native byte[] nativePatchPackage(byte[] source, boolean pathwayEnabled, boolean skyWispsEnabled);
    private static native boolean nativeInstallBuffer(byte[] replacement);
    private static native boolean nativeInstallSceneBuffer(byte[] replacement);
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

    /** Applies the patch in-process. Safe to call more than once; only the first run acts. */
    static void install(Context context) {
        final boolean pathwayEnabled = Prefs.vrShellPathwayEnabled(context);
        final boolean skyWispsEnabled = Prefs.vrShellSkyWispsEnabled(context);
        final boolean homeSkyEffectsEnabled = Prefs.homeSkyEffectsEnabled(context);
        if (!pathwayEnabled && !skyWispsEnabled && !homeSkyEffectsEnabled) {
            status("skipped: all scene and transition patches disabled");
            return;
        }
        if (started) {
            status("skipped: already started");
            return;
        }
        started = true;
        LogGate.log("install entered; pathway=" + pathwayEnabled
                + " sky_wisps=" + skyWispsEnabled
                + " home_sky_effects=" + homeSkyEffectsEnabled);
        try {
            loadNative();
            nativeSetLogging(Prefs.read(context, Keys.DIAGNOSTIC_LOGS) == 1);
            if (pathwayEnabled) nativeSetTargetColor(Prefs.vrShellPathwayColor(context));

            boolean watcherStarted = false;

            // NUX-D is a separate APK scene archive. Patch its nine verified visual
            // meshes in a ZIP copy, then let libshell serve it only when the original
            // scene.zip asset has the exact NUX-D size from the supplied firmware.
            if (homeSkyEffectsEnabled) {
                try {
                    byte[] originalScene = readNuxdScene(context);
                    byte[] patchedScene = patchNuxdScene(originalScene);
                    if (patchedScene == null || patchedScene.length < 1024 * 1024) {
                        throw new IllegalStateException("patched NUX-D scene is unexpectedly small");
                    }
                    if (!nativeInstallSceneBuffer(patchedScene)) {
                        throw new IllegalStateException("native NUX-D scene interceptor refused the buffer");
                    }
                    status("NUX-D scene replacement accepted (" + patchedScene.length
                            + " bytes); waiting for libshell asset hook");
                    LogGate.log("NUX-D scene patched in memory: source=" + originalScene.length
                            + " replacement=" + patchedScene.length);
                    watcherStarted = true;
                } catch (Throwable t) {
                    status("NUX-D scene failed: " + t.getClass().getSimpleName()
                            + ": " + t.getMessage());
                    LogGate.log("NUX-D scene patch failed: " + t);
                }
            }


            // Keep the existing FBCLAY transition path isolated from the home-scene patch.
            if (pathwayEnabled || skyWispsEnabled) {
                try {
                    ApplicationInfo info = context.getPackageManager()
                            .getApplicationInfo(VR_SHELL, 0);
                    LogGate.log("VrShell APK sourceDir=" + info.sourceDir
                            + " splits=" + (info.splitSourceDirs == null ? 0 : info.splitSourceDirs.length));
                    byte[] original = readAsset(info);
                    if (original.length < 1024 * 1024) {
                        throw new IllegalStateException("VrShell resource is unexpectedly small ("
                                + original.length + " bytes)");
                    }

                    LogGate.log("source FBCLAY read successfully: " + original.length + " bytes");
                    byte[] patched = nativePatchPackage(original, pathwayEnabled, skyWispsEnabled);
                    if (patched == null || patched.length < original.length / 2) {
                        throw new IllegalStateException("FBCLAY patcher rejected this VrShell build");
                    }

                    LogGate.log("native FBCLAY patch returned " + patched.length + " bytes");
                    if (!nativeInstallBuffer(patched)) {
                        throw new IllegalStateException("native interceptor refused the FBCLAY replacement");
                    }
                    status("VrShell transition replacement accepted (" + patched.length
                            + " bytes); GOT hook installation is pending");
                    watcherStarted = true;
                } catch (Throwable t) {
                    status("VrShell transition patch failed: " + t.getClass().getSimpleName()
                            + ": " + t.getMessage());
                    LogGate.log("VrShell transition patch failed: " + t);
                }
            }


            if (watcherStarted) {
                if (!nativeStartWatcher()) {
                    throw new IllegalStateException("native asset watcher could not be started");
                }
                startStatusReporter();
            } else {
                started = false;
            }
        } catch (Throwable t) {
            fail(t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    /** Runs only inside com.meta.environment.prod.nuxd, not inside VrShell. */
    static void installNuxd(Context context) {
        if (context == null || started) return;
        started = true;
        try {
            LogGate.log("NUX-D scene pathway entered");
            loadNative();
            nativeSetLogging(Prefs.read(context, Keys.DIAGNOSTIC_LOGS) == 1);
            byte[] originalScene = readNuxdScene(context);
            byte[] patchedScene = patchNuxdScene(originalScene);
            LogGate.log("NUX-D archive patched: original=" + originalScene.length
                    + " replacement=" + patchedScene.length);
            if (!nativeInstallSceneBuffer(patchedScene)) {
                throw new IllegalStateException("native NUX-D scene interceptor refused buffer");
            }
            LogGate.log("NUX-D replacement buffer staged; starting process-local asset watcher");
            if (!nativeStartWatcher()) {
                throw new IllegalStateException("native NUX-D asset watcher could not start");
            }
            status("NUX-D scene buffer staged; waiting for native asset imports");
            startStatusReporter();
        } catch (Throwable t) {
            started = false;
            LogGate.log("NUX-D scene pathway failed: " + t);
            status("NUX-D scene pathway failed: " + t.getClass().getSimpleName()
                    + ": " + t.getMessage());
        }
    }

    private static byte[] readNuxdScene(Context context) throws Exception {
        ApplicationInfo info = context.getPackageManager()
                .getApplicationInfo("com.meta.environment.prod.nuxd", 0);
        java.util.ArrayList<String> apkPaths = new java.util.ArrayList<>();
        apkPaths.add(info.sourceDir);
        if (info.splitSourceDirs != null) {
            java.util.Collections.addAll(apkPaths, info.splitSourceDirs);
        }
        Exception last = null;
        for (String apkPath : apkPaths) {
            try (ZipFile apk = new ZipFile(apkPath)) {
                ZipEntry entry = apk.getEntry("assets/scene.zip");
                if (entry == null) continue;
                try (InputStream in = apk.getInputStream(entry);
                     ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
                    if (out.size() != 10063087) {
                        throw new IllegalStateException("unexpected NUX-D scene size: " + out.size());
                    }
                    LogGate.log("loaded NUX-D scene.zip from " + apkPath
                            + " (" + out.size() + " bytes)");
                    return out.toByteArray();
                }
            } catch (Exception e) {
                last = e;
            }
        }
        throw new IllegalStateException("assets/scene.zip not found in NUX-D APK"
                + (last == null ? "" : "; last error: " + last.getMessage()), last);
    }

    private static byte[] patchNuxdScene(byte[] source) throws Exception {
        final String templatePath = "content/meta/nux/nux_d/nux_d.hstf/template";
        try (java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream(
                     new java.io.ByteArrayInputStream(source));
             ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(bytes)) {
            boolean patchedTemplate = false;
            java.util.zip.ZipEntry entry;
            byte[] buffer = new byte[64 * 1024];
            while ((entry = in.getNextEntry()) != null) {
                byte[] content;
                try (ByteArrayOutputStream item = new ByteArrayOutputStream()) {
                    int n;
                    while ((n = in.read(buffer)) != -1) item.write(buffer, 0, n);
                    content = item.toByteArray();
                }
                if (templatePath.equals(entry.getName())) {
                    if (patchedTemplate) throw new IllegalStateException("duplicate NUX-D scene template");
                    content = patchNuxdTemplate(content);
                    patchedTemplate = true;
                }
                java.util.zip.ZipEntry copy = new java.util.zip.ZipEntry(entry.getName());
                if (entry.getTime() >= 0) copy.setTime(entry.getTime());
                // NUX-D's stock scene archive stores every member uncompressed. Keep that
                // layout: the native world loader can memory-map these assets directly.
                java.util.zip.CRC32 crc = new java.util.zip.CRC32();
                crc.update(content);
                copy.setMethod(java.util.zip.ZipEntry.STORED);
                copy.setSize(content.length);
                copy.setCompressedSize(content.length);
                copy.setCrc(crc.getValue());
                out.putNextEntry(copy);
                if (!entry.isDirectory()) out.write(content);
                out.closeEntry();
                in.closeEntry();
            }
            if (!patchedTemplate) throw new IllegalStateException("NUX-D scene template not found");
            out.finish();
            return bytes.toByteArray();
        }
    }

    private static byte[] patchNuxdTemplate(byte[] source) {
        String template = new String(source, java.nio.charset.StandardCharsets.UTF_8);
        String[] names = {
                "prism_wave_a_01", "motes_c_04", "dome_c_top_01",
                "dome_c_bottom_01", "dome_c_bottom_02", "dome_c_bottom_03",
                "dome_c_bottom_04", "dome_c_bottom_05", "dome_c_bottom_06"
        };
        String markerPrefix = "\"name\":\"";
        String meshMarker = "\"class\":\"horizon::platform_api::MeshPlatformComponent\"";
        String visible = "\"isVisibleSelf\":true";
        String hidden = "\"isVisibleSelf\":false";
        StringBuilder result = new StringBuilder(template);
        for (String name : names) {
            String marker = markerPrefix + name + "\"";
            int nameAt = result.indexOf(marker);
            if (nameAt < 0 || result.indexOf(marker, nameAt + marker.length()) >= 0) {
                throw new IllegalStateException("NUX-D entity missing or duplicated: " + name);
            }
            int nextEntity = result.indexOf("{\"id\":", nameAt + marker.length());
            if (nextEntity < 0) nextEntity = result.length();
            int meshAt = result.indexOf(meshMarker, nameAt);
            if (meshAt < 0 || meshAt >= nextEntity) {
                throw new IllegalStateException("NUX-D mesh component missing: " + name);
            }
            int visibleAt = result.indexOf(visible, meshAt);
            if (visibleAt < 0 || visibleAt >= nextEntity) {
                throw new IllegalStateException("NUX-D visibility field missing: " + name);
            }
            result.replace(visibleAt, visibleAt + visible.length(), hidden);
        }
        return result.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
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
