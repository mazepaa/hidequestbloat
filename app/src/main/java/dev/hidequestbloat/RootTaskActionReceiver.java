package dev.hidequestbloat;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

/**
 * Receives close requests from the LSPosed-injected SystemUX process and performs the
 * privileged operation in HideQuestBloat's own UID, where Magisk authorization is managed.
 */
public final class RootTaskActionReceiver extends BroadcastReceiver {
    static final String PACKAGE_NAME = "dev.hidequestbloat";
    static final String ACTION_CLOSE = "dev.hidequestbloat.action.CLOSE_USER_TASK";
    static final String EXTRA_PACKAGE = "package";

    private static final String TAG = "HideQuestBloatRoot";
    private static final long ROOT_TIMEOUT_SECONDS = 8L;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_CLOSE.equals(intent.getAction())) return;

        if (Build.VERSION.SDK_INT < 34) {
            fail("Android 14 or newer is required for sender verification");
            return;
        }

        final int senderUid = getSentFromUid();
        final int systemUxUid;
        try {
            // Compare UIDs directly. getPackagesForUid() can return an incomplete
            // package list for privileged/shared-UID processes on vendor builds.
            systemUxUid = context.getPackageManager()
                    .getApplicationInfo("com.oculus.systemux", 0).uid;
        } catch (PackageManager.NameNotFoundException e) {
            fail("SystemUX package is not visible to HideQuestBloat");
            return;
        }
        if (senderUid < 0 || senderUid != systemUxUid) {
            fail("Sender UID mismatch (received=" + senderUid
                    + ", expected SystemUX UID=" + systemUxUid + ")");
            return;
        }

        String packageName = intent.getStringExtra(EXTRA_PACKAGE);
        if (!isSafeUserPackage(context, packageName)) {
            fail("Invalid or protected package");
            return;
        }

        java.lang.Process root = null;
        try {
            // Validate packageName before adding it to the shell command; package names
            // cannot contain shell metacharacters.
            root = new ProcessBuilder("su", "-c",
                    "am force-stop --user current " + packageName)
                    .redirectErrorStream(true)
                    .start();

            if (!root.waitFor(ROOT_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                root.destroyForcibly();
                fail("Magisk authorization timed out");
                return;
            }

            String output = readOutput(root.getInputStream());
            int exitCode = root.exitValue();
            if (exitCode == 0) {
                Log.i(TAG, "Force-stopped " + packageName);
                setResultCode(Activity.RESULT_OK);
                setResultData(null);
            } else {
                String reason = "su exit " + exitCode;
                if (output.length() > 0) reason += ": " + output;
                Log.e(TAG, "Force-stop failed for " + packageName + ": " + reason);
                fail(reason);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (root != null) root.destroyForcibly();
            fail("Interrupted");
        } catch (Throwable t) {
            if (root != null) root.destroyForcibly();
            fail(t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage()));
        }
    }

    private static boolean isSafeUserPackage(Context context, String packageName) {
        if (packageName == null
                || !packageName.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")
                || "android".equals(packageName)
                || "com.android.systemui".equals(packageName)
                || "com.oculus.systemux".equals(packageName)
                || "com.oculus.vrshell".equals(packageName)
                || PACKAGE_NAME.equals(packageName)) {
            return false;
        }
        try {
            int flags = context.getPackageManager()
                    .getApplicationInfo(packageName, 0).flags;
            return (flags & (android.content.pm.ApplicationInfo.FLAG_SYSTEM
                    | android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void fail(String message) {
        Log.e(TAG, message);
        setResultCode(Activity.RESULT_CANCELED);
        setResultData(message);
    }

    private static String readOutput(InputStream input) {
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[256];
            int count;
            while ((count = input.read(buffer)) != -1 && output.size() < 1024) {
                output.write(buffer, 0, count);
            }
            return output.toString("UTF-8").trim();
        } catch (Throwable ignored) {
            return "";
        }
    }
}
