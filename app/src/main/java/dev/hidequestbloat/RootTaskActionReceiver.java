package dev.hidequestbloat;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

/** Executes force-stop inside HideQuestBloat's own privileged UID. */
public final class RootTaskActionReceiver extends BroadcastReceiver {
    static final String PACKAGE_NAME = "dev.hidequestbloat";
    static final String ACTION_CLOSE = "dev.hidequestbloat.action.CLOSE_USER_TASK";
    static final String EXTRA_PACKAGE = "package";

    private static final String TAG = "HideQuestBloatTask";
    private static final long COMMAND_TIMEOUT_SECONDS = 8L;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_CLOSE.equals(intent.getAction())) return;

        String packageName = intent.getStringExtra(EXTRA_PACKAGE);
        if (!isSafeUserPackage(context, packageName)) {
            fail("Invalid or protected package");
            return;
        }

        java.lang.Process command = null;
        try {
            // The am process inherits this app's UID. The priv-app allowlist grants
            // FORCE_STOP_PACKAGES, so ActivityManager authorizes this without Magisk.
            command = new ProcessBuilder("am", "force-stop", "--user", "current", packageName)
                    .redirectErrorStream(true)
                    .start();

            if (!command.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                command.destroyForcibly();
                fail("ActivityManager force-stop timed out");
                return;
            }

            String output = readOutput(command.getInputStream());
            int exitCode = command.exitValue();
            if (exitCode == 0) {
                Log.i(TAG, "Force-stopped " + packageName);
                setResultCode(Activity.RESULT_OK);
                setResultData(null);
            } else {
                String reason = "am force-stop exit " + exitCode;
                if (!output.isEmpty()) reason += ": " + output;
                fail(reason);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (command != null) command.destroyForcibly();
            fail("Interrupted");
        } catch (Throwable t) {
            if (command != null) command.destroyForcibly();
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
            int flags = context.getPackageManager().getApplicationInfo(packageName, 0).flags;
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
            while ((count = input.read(buffer)) != -1 && output.size() < 1024) output.write(buffer, 0, count);
            return output.toString("UTF-8").trim();
        } catch (Throwable ignored) {
            return "";
        }
    }
}
