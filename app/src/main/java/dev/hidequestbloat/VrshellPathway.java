package dev.hidequestbloat;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Builds and installs the VrShell transition patch entirely on the headset. */
final class VrshellPathway {
    private static final String TAG = "HideQuestBloat/Pathway";
    private static final String VR_SHELL = "com.oculus.vrshell";
    private static final String ASSET = "assets/main.1.com.oculus.vrshell.obb.png";
    private static final String DEST = "/data/user/0/com.oculus.vrshell/files/vrshell_override.fbclay";
    private static volatile boolean started;

    private VrshellPathway() {}

    private static native byte[] nativePatchPackage(byte[] source);
    private static native void nativeInstall(String replacementPath);

    private static void loadNative() {
        System.loadLibrary("vrshell_pathway");
    }

    static void install() {
        if (started || !new File(DEST).isFile()) return;
        started = true;
        try {
            loadNative();
            nativeInstall(DEST);
        } catch (Throwable t) {
            started = false;
            XposedLog(t);
        }
    }

    static boolean apply(Context context) {
        File staged = null;
        try {
            loadNative();
            ApplicationInfo info = context.getPackageManager().getApplicationInfo(VR_SHELL, 0);
            byte[] original = readAsset(info.sourceDir);
            byte[] patched = nativePatchPackage(original);
            if (patched == null || patched.length < original.length / 2) {
                Log.e(TAG, "Native FBCLAY patcher rejected the VrShell asset");
                return false;
            }

            staged = new File(context.getFilesDir(), "vrshell_override.fbclay");
            try (FileOutputStream out = new FileOutputStream(staged, false)) {
                out.write(patched);
                out.getFD().sync();
            }
            String source = staged.getAbsolutePath();
            String command = "set -e; " +
                    "test -d /data/user/0/com.oculus.vrshell/files; " +
                    "owner=$(stat -c %u /data/user/0/com.oculus.vrshell); " +
                    "group=$(stat -c %g /data/user/0/com.oculus.vrshell); " +
                    "cp '" + source + "' '" + DEST + "'; " +
                    "chown \"$owner:$group\" '" + DEST + "'; " +
                    "chmod 600 '" + DEST + "'; " +
                    "restorecon '" + DEST + "' 2>/dev/null || true; " +
                    "test -s '" + DEST + "'";
            return root(command);
        } catch (Throwable t) {
            Log.e(TAG, "Could not prepare/install pathway", t);
            return false;
        } finally {
            if (staged != null) {
                // Keep no extra resource file in the app's private directory.
                //noinspection ResultOfMethodCallIgnored
                staged.delete();
            }
        }
    }

    static boolean restore() {
        return root("rm -f '" + DEST + "'");
    }

    static boolean isInstalled() {
        return root("test -s '" + DEST + "'");
    }

    private static byte[] readAsset(String apkPath) throws Exception {
        try (ZipFile apk = new ZipFile(apkPath)) {
            ZipEntry entry = apk.getEntry(ASSET);
            if (entry == null) throw new IllegalStateException("VrShell pathway asset not found");
            try (InputStream in = apk.getInputStream(entry);
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[64 * 1024];
                int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
                return out.toByteArray();
            }
        }
    }

    private static boolean root(String command) {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", command).redirectErrorStream(true).start();
            try (InputStream in = process.getInputStream()) {
                byte[] buffer = new byte[4096];
                while (in.read(buffer) != -1) { /* drain root output */ }
            }
            return process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)
                    && process.exitValue() == 0;
        } catch (Throwable t) {
            Log.e(TAG, "Root command failed", t);
            if (process != null) process.destroy();
            return false;
        }
    }

    private static void XposedLog(Throwable t) {
        try {
            de.robv.android.xposed.XposedBridge.log(
                    "HideQuestBloat: VrShell pathway native hook failed: " + t);
        } catch (Throwable ignored) {
            Log.e(TAG, "Native hook failed", t);
        }
    }
}
