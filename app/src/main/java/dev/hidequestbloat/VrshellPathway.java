package dev.hidequestbloat;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.util.Log;

import de.robv.android.xposed.XposedBridge;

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
    private static volatile String lastError = "";

    private VrshellPathway() {}

    private static native byte[] nativePatchPackage(byte[] source);
    private static native void nativeInstall(String replacementPath);

    private static void loadNative() {
        System.loadLibrary("vrshell_pathway");
    }

    private static void writeJavaStatus(String value) {
        // VrShell's private data directory is not writable by the LSPosed hook process.
        // Keep diagnostics in logcat instead of trying to create files under another UID.
        Log.i(TAG, "JAVA_STATUS " + value);
        XposedBridge.log(TAG + ": JAVA_STATUS " + value);
    }

    static void install(android.content.Context context) {
        if (!Prefs.vrShellPathwayEnabled(context)) {
            writeJavaStatus("install_skipped_safety_gate_disabled");
            return;
        }
        File override = new File(DEST);
        writeJavaStatus("install_entered started=" + started
                + " override_exists=" + override.isFile()
                + " override_readable=" + override.canRead());
        if (started) {
            writeJavaStatus("install_skipped_already_started");
            return;
        }
        // Do not trust File.isFile()/canRead() here: LSPosed runs inside VrShell,
        // but SELinux may hide a root-created file even when root can stat it.
        // Let native open(2) make the attempt and report the exact errno.
        started = true;
        try {
            loadNative();
            writeJavaStatus("native_library_loaded");
            nativeInstall(DEST);
            writeJavaStatus("native_install_called");
        } catch (Throwable t) {
            started = false;
            writeJavaStatus("native_install_failed " + t.getClass().getSimpleName()
                    + ": " + String.valueOf(t.getMessage()));
            XposedLog(t);
        }
    }

    /** Returns null on success, otherwise a concise actionable diagnostic. */
    static String apply(Context context) {
        File staged = null;
        String stage = "initialization";
        try {
            stage = "loading native patcher";
            loadNative();

            stage = "locating VrShell package";
            ApplicationInfo info = context.getPackageManager().getApplicationInfo(VR_SHELL, 0);

            stage = "reading FBCLAY resource";
            byte[] original = readAsset(info);
            if (original.length < 1024 * 1024) {
                return "VrShell resource is unexpectedly small (" + original.length + " bytes)";
            }

            stage = "patching FBCLAY resource";
            byte[] patched = nativePatchPackage(original);
            if (patched == null || patched.length < original.length / 2) {
                return "FBCLAY patcher rejected this VrShell version. Details: logcat tag " + TAG;
            }

            stage = "writing temporary patched resource";
            staged = new File(context.getFilesDir(), "vrshell_override.fbclay");
            try (FileOutputStream out = new FileOutputStream(staged, false)) {
                out.write(patched);
                out.getFD().sync();
            }

            stage = "installing resource with root";
            String source = staged.getAbsolutePath();
            String command = "set -e; " +
                    "dir=/data/user/0/com.oculus.vrshell/files; " +
                    "echo '[1] resolving VrShell UID'; " +
                    "uid=$(cmd package list packages -U 2>/dev/null | sed -n 's/^package:com\\.oculus\\.vrshell uid:\\([0-9][0-9]*\\).*$/\\1/p' | head -n 1); " +
                    "if [ -z \"$uid\" ]; then uid=$(dumpsys package com.oculus.vrshell 2>/dev/null | grep -Eo '(userId|appId)=[0-9]+' | head -n 1 | cut -d= -f2); fi; " +
                    "echo \"resolved_uid=$uid\"; " +
                    "test -n \"$uid\" || { echo 'ERROR: could not resolve VrShell UID'; exit 21; }; " +
                    "echo '[2] locating the exact VrShell process'; " +
                    "pid=; attempt=0; while [ $attempt -lt 20 ] && [ -z \"$pid\" ]; do " +
                    "for candidate in $(pidof com.oculus.vrshell 2>/dev/null); do " +
                    "name=$(tr '\\000' ' ' < /proc/$candidate/cmdline 2>/dev/null | cut -d' ' -f1); " +
                    "if [ \"$name\" = 'com.oculus.vrshell' ] && [ -d /proc/$candidate/root/data/user/0/com.oculus.vrshell/files ]; then pid=$candidate; break; fi; " +
                    "done; " +
                    "if [ -z \"$pid\" ]; then sleep 1; fi; attempt=$((attempt+1)); done; " +
                    "echo \"resolved_pid=$pid\"; " +
                    "test -n \"$pid\" || { echo 'ERROR: VrShell process not found or its private files directory is not mounted'; exit 22; }; " +
                    "target=/proc/$pid/root/data/user/0/com.oculus.vrshell/files/vrshell_override.fbclay; " +
                    "echo '[3] verifying target process namespace'; " +
                    "readlink /proc/$pid/ns/mnt; " +
                    "echo '[4] copying patched FBCLAY through the target process root'; " +
                    "cp '" + source + "' \"$target\"; " +
                    "echo '[5] setting file owner and mode'; chown \"$uid:$uid\" \"$target\"; chmod 600 \"$target\"; " +
                    "echo '[6] verifying file from the target process root'; " +
                    "test -s \"$target\"; " +
                    "actual=$(stat -c '%s' \"$target\"); " +
                    "expected=$(stat -c '%s' '" + source + "'); " +
                    "echo \"target_size=$actual expected_size=$expected\"; " +
                    "test \"$actual\" = \"$expected\" || { echo 'ERROR: copied file size mismatch'; exit 23; }; " +
                    "ls -lZ \"$target\"; " +
                    "echo '[7] verifying the same path through the target root'; " +
                    "test -s /proc/$pid/root/data/user/0/com.oculus.vrshell/files/vrshell_override.fbclay";
            String rootError = rootError(command);
            if (rootError != null) return "Root install step failed: " + rootError;
            return null;
        } catch (Throwable t) {
            Log.e(TAG, "Pathway failed during " + stage, t);
            String detail = t.getClass().getSimpleName();
            if (t.getMessage() != null) detail += ": " + t.getMessage();
            return "Failed at " + stage + " (" + detail + ")";
        } finally {
            if (staged != null) {
                //noinspection ResultOfMethodCallIgnored
                staged.delete();
            }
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
                    Log.i(TAG, "Loaded pathway asset from " + apkPath + " (" + out.size() + " bytes)");
                    return out.toByteArray();
                }
            } catch (Exception e) {
                last = e;
            }
        }
        if (last != null) throw new IllegalStateException(
                "FBCLAY asset not found in base or split APKs; last error: " + last.getMessage(), last);
        throw new IllegalStateException("FBCLAY asset " + ASSET + " not found in base or split VrShell APKs");
    }

    private static boolean root(String command) {
        return rootError(command) == null;
    }

    private static String rootError(String command) {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", command).redirectErrorStream(true).start();
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            try (InputStream in = process.getInputStream()) {
                byte[] buffer = new byte[1024];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    if (output.size() < 65536) output.write(buffer, 0, Math.min(n, 65536 - output.size()));
                }
            }
            if (!process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)) {
                process.destroy();
                return "su command timed out";
            }
            int code = process.exitValue();
            String detail = output.toString("UTF-8").trim();
            return code == 0 ? null : "exit " + code + (detail.isEmpty() ? "" : ": " + detail);
        } catch (Throwable t) {
            Log.e(TAG, "Root command failed", t);
            if (process != null) process.destroy();
            return t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    static boolean restore() {
        String error = rootError("rm -f '" + DEST + "'; test ! -e '" + DEST + "'");
        if (error != null) {
            lastError = "Could not remove VrShell override: " + error;
            Log.e(TAG, lastError);
            return false;
        }
        started = false;
        lastError = "";
        return true;
    }

    static String getRuntimeStatus() {
        Process process = null;
        try {
            String command = "echo === override directory ===; ls -ldZ /data/user/0/com.oculus.vrshell/files 2>&1"
                    + "; echo === override file ===; ls -lZ " + DEST + " 2>&1"
                    + "; stat -c 'owner=%u:%g mode=%a size=%s readable=%A' '" + DEST + "' 2>&1"
                    + "; echo === package uid ===; cmd package list packages -U 2>&1 | grep 'package:com.oculus.vrshell' || dumpsys package com.oculus.vrshell | grep -E 'userId=|appId=' | head -n 3"
                    + "; echo === selinux ===; ls -ldZ /data/user/0/com.oculus.vrshell /data/user/0/com.oculus.vrshell/files 2>&1"
                    + "; ls -lZ '" + DEST + "' 2>&1"
                    + "; echo === process namespace view ===; pid=$(pidof com.oculus.vrshell | awk '{print $1}'); echo pid=$pid; if [ -n \"$pid\" ]; then readlink /proc/$pid/ns/mnt 2>&1; ls -ldZ /proc/$pid/root/data/user/0/com.oculus.vrshell/files 2>&1; ls -lZ /proc/$pid/root/data/user/0/com.oculus.vrshell/files/vrshell_override.fbclay 2>&1; ls -lZ /proc/$pid/root/data/data/com.oculus.vrshell/files/vrshell_override.fbclay 2>&1; grep -E ' /data(/| )' /proc/$pid/mountinfo 2>/dev/null | head -n 12; fi"
                    + "; echo === data alias ===; ls -ldZ /data/data/com.oculus.vrshell/files 2>&1; ls -lZ /data/data/com.oculus.vrshell/files/vrshell_override.fbclay 2>&1"
                    + "; echo === pathway logcat ===; logcat -d -t 1800 2>&1 | grep -E 'HideQuestBloat|LSPosed|lspd' | tail -n 160 || true"
                    + "; echo === process ===; ps -A -o USER,PID,NAME | grep com.oculus.vrshell";
            process = new ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true).start();
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            try (InputStream in = process.getInputStream()) {
                byte[] buffer = new byte[1024];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    if (output.size() < 8192) output.write(buffer, 0, n);
                }
            }
            if (!process.waitFor(8, java.util.concurrent.TimeUnit.SECONDS)) {
                process.destroy();
                return "Root status read timed out";
            }
            String result = output.toString("UTF-8").trim();
            return process.exitValue() == 0 ? result : "Root status read failed: " + result;
        } catch (Throwable t) {
            if (process != null) process.destroy();
            return "Status read error: " + t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    static String getLastError() {
        return lastError;
    }

    private static void XposedLog(Throwable t) {
        Log.e(TAG, "Could not install VrShell asset hook", t);
    }
}
