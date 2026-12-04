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
    private static native void nativeSetLogging(boolean enabled);

    private static void loadNative() {
        System.loadLibrary("vrshell_pathway");
    }

    private static void writeJavaStatus(String value) {
        // VrShell's private data directory is not writable by the LSPosed hook process.
        // Keep diagnostics in logcat instead of trying to create files under another UID.
        LogGate.log(TAG + ": JAVA_STATUS " + value);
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
            nativeSetLogging(Prefs.read(context, Keys.DIAGNOSTIC_LOGS) == 1);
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
                    "dir=/proc/$pid/root/data/user/0/com.oculus.vrshell/files; " +
                    "echo '[3] verifying target process namespace'; " +
                    "readlink /proc/$pid/ns/mnt; " +
                    "echo '[4] copying patched FBCLAY through the target process root'; " +
                    "cp '" + source + "' \"$target\"; " +
                    "echo '[5] setting owner, mode and SELinux label'; chown \"$uid:$uid\" \"$target\"; chmod 600 \"$target\"; " +
                    "dir_context=$(ls -Zd \"$dir\" | awk '{print $1}'); " +
                    "test -n \"$dir_context\" || { echo 'ERROR: could not read VrShell directory SELinux context'; exit 24; }; " +
                    "chcon \"$dir_context\" \"$target\" || { echo 'ERROR: could not set VrShell file SELinux context'; exit 25; }; " +
                    "file_context=$(ls -Zd \"$target\" | awk '{print $1}'); " +
                    "echo \"directory_context=$dir_context file_context=$file_context\"; " +
                    "test \"$file_context\" = \"$dir_context\" || { echo 'ERROR: SELinux context mismatch'; exit 26; }; " +
                    "echo '[6] verifying file from the target process root'; " +
                    "test -s \"$target\"; " +
                    "actual=$(stat -c '%s' \"$target\"); " +
                    "expected=$(stat -c '%s' '" + source + "'); " +
                    "echo \"target_size=$actual expected_size=$expected\"; " +
                    "test \"$actual\" = \"$expected\" || { echo 'ERROR: copied file size mismatch'; exit 23; }; " +
                    "source_hash=$(sha256sum '" + source + "' | cut -d' ' -f1); " +
                    "target_hash=$(sha256sum \"$target\" | cut -d' ' -f1); " +
                    "echo \"source_sha256=$source_hash target_sha256=$target_hash\"; " +
                    "test \"$source_hash\" = \"$target_hash\" || { echo 'ERROR: copied file hash mismatch'; exit 27; }; " +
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
        String command =
                "set -e; " +
                "pid=$(pidof com.oculus.vrshell 2>/dev/null | awk '{print $1}'); " +
                "test -n \"$pid\" || { echo 'ERROR: VrShell process is not running; refusing to claim restore'; exit 31; }; " +
                "target=/proc/$pid/root/data/user/0/com.oculus.vrshell/files/vrshell_override.fbclay; " +
                "echo \"restore_target=$target\"; " +
                "if [ -e \"$target\" ]; then rm -f \"$target\"; fi; " +
                "test ! -e \"$target\" || { echo 'ERROR: override still exists after removal'; exit 32; }; " +
                "echo 'restore_verified=original_resource_will_be_used_on_next VrShell start'";
        String error = rootError(command);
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
            // All app-private paths are inspected through VrShell's own mount namespace.
            // Looking at /data/user/0 from the root shell namespace produces a false ENOENT.
            String command =
                    "echo === hook settings ===; " +
                    "settings get system questalpha_module_enabled 2>/dev/null | sed 's/^/module_enabled=/' ; " +
                    "settings get system questalpha_systemux_enabled 2>/dev/null | sed 's/^/systemux_enabled=/' ; " +
                    "settings get system questalpha_vrshell_enabled 2>/dev/null | sed 's/^/vrshell_enabled=/' ; " +
                    "settings get system questalpha_vrshell_pathway_enabled 2>/dev/null | sed 's/^/pathway_enabled=/' ; " +
                    "settings get system questalpha_diagnostic_logs 2>/dev/null | sed 's/^/diagnostic_logs_enabled=/' ; " +
                    "echo === VrShell process ===; " +
                    "pid=$(pidof com.oculus.vrshell 2>/dev/null | awk '{print $1}'); echo pid=$pid; " +
                    "if [ -n \"$pid\" ]; then " +
                    "readlink /proc/$pid/ns/mnt 2>&1; " +
                    "dir=/proc/$pid/root/data/user/0/com.oculus.vrshell/files; " +
                    "target=$dir/vrshell_override.fbclay; " +
                    "echo === namespace directory ===; ls -ldZ \"$dir\" 2>&1; " +
                    "echo === namespace override ===; " +
                    "if [ -e \"$target\" ]; then " +
                    "ls -lZ \"$target\" 2>&1; stat -c 'owner=%u:%g mode=%a size=%s' \"$target\" 2>&1; " +
                    "dir_context=$(ls -Zd \"$dir\" 2>/dev/null | awk '{print $1}'); " +
                    "file_context=$(ls -Zd \"$target\" 2>/dev/null | awk '{print $1}'); " +
                    "echo \"directory_context=$dir_context file_context=$file_context\"; " +
                    "if [ \"$dir_context\" = \"$file_context\" ]; then echo selinux_context_match=yes; else echo selinux_context_match=no; fi; " +
                    "sha256sum \"$target\" 2>&1; " +
                    "else echo override_exists=no; fi; " +
                    "else echo 'VrShell process is not running'; fi; " +
                    "echo === native pathway state ===; " +
                    "logcat -d -t 1200 2>/dev/null | grep -E 'HideQuestBloat/Pathway|HideQuestBloat: safety gate|NATIVE_STATUS|native pathway|replacement FBCLAY|intercepted asset|timed out waiting|cannot open replacement|could not resolve required' | tail -n 90";
            process = new ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true).start();
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            try (InputStream in = process.getInputStream()) {
                byte[] buffer = new byte[2048];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    if (output.size() < 32768) {
                        output.write(buffer, 0, Math.min(n, 32768 - output.size()));
                    }
                }
            }
            if (!process.waitFor(12, java.util.concurrent.TimeUnit.SECONDS)) {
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
