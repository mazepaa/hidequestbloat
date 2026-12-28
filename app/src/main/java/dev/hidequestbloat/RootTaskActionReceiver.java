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
 * Receives a close request from the SystemUX task switcher, then asks Magisk
 * for root from this app's own process. The su request is deliberately not
 * executed inside the injected SystemUX process.
 */
public final class RootTaskActionReceiver extends BroadcastReceiver {
    static final String PACKAGE_NAME = "dev.hidequestbloat";
    static final String ACTION_CLOSE = "dev.hidequestbloat.action.CLOSE_USER_TASK";
    static final String EXTRA_PACKAGE = "package";
    static final String EXTRA_TASK_IDS = "task_ids";

    private static final String TRUSTED_SENDER = "com.oculus.systemux";

    private static final String TAG = "HideQuestBloatTask";
    private static final long COMMAND_TIMEOUT_SECONDS = 8L;

    @Override
    public void onReceive(final Context context, Intent intent) {
        if (intent == null || !ACTION_CLOSE.equals(intent.getAction())) return;

        // Android exposes authenticated sender identity on API 34+ only when the
        // sender opts in with BroadcastOptions#setShareIdentityEnabled(true).
        // Fail closed on older builds: this exported root receiver must never trust
        // an unverified package name supplied in the Intent.
        if (Build.VERSION.SDK_INT < 34) {
            Log.w(TAG, "Rejected close request: sender identity unavailable on this Android version");
            setResultCode(Activity.RESULT_CANCELED);
            setResultData("Android 14 or newer is required for verified sender identity");
            return;
        }
        final String sender;
        try {
            sender = getSentFromPackage();
        } catch (Throwable t) {
            Log.e(TAG, "Could not verify broadcast sender", t);
            setResultCode(Activity.RESULT_CANCELED);
            setResultData("Could not verify request sender");
            return;
        }
        if (!TRUSTED_SENDER.equals(sender)) {
            Log.w(TAG, "Rejected close request from " + sender);
            setResultCode(Activity.RESULT_CANCELED);
            setResultData("Request is not from System UX");
            return;
        }

        final String packageName = intent.getStringExtra(EXTRA_PACKAGE);
        final int[] requestedTaskIds = intent.getIntArrayExtra(EXTRA_TASK_IDS);
        if (!isSafeUserPackage(context, packageName)) {
            setResultCode(Activity.RESULT_CANCELED);
            setResultData("Invalid or protected package");
            return;
        }

        final PendingResult pending = goAsync();
        Thread worker = new Thread(new Runnable() {
            @Override public void run() {
                java.lang.Process command = null;
                try {
                    // This receiver runs under dev.hidequestbloat's app UID.
                    // Magisk therefore authorizes root for HideQuestBloat itself.
                    StringBuilder shell = new StringBuilder();
                    if (requestedTaskIds != null) {
                        int accepted = 0;
                        for (int taskId : requestedTaskIds) {
                            if (taskId <= 0 || taskId > 10000000 || accepted >= 32) continue;
                            // Removing a task can legitimately fail after force-stop or
                            // when Horizon has already evicted it. That must not turn a
                            // successful app close into a user-visible failure.
                            shell.append("am task remove ").append(taskId)
                                    .append(" >/dev/null 2>&1 || true; ");
                            accepted++;
                        }
                    }
                    shell.append("am force-stop --user current ").append(packageName);
                    String shellCommand = shell.toString();
                    command = new ProcessBuilder("su", "-c", shellCommand)
                            .redirectErrorStream(true)
                            .start();

                    if (!command.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                        command.destroyForcibly();
                        finish(pending, Activity.RESULT_CANCELED,
                                "Magisk su timed out (check root permission for HideQuestBloat)");
                        return;
                    }

                    String output = readOutput(command.getInputStream());
                    int exitCode = command.exitValue();
                    if (exitCode == 0) {
                        Log.i(TAG, "Root force-stop succeeded for " + packageName);
                        finish(pending, Activity.RESULT_OK, null);
                    } else {
                        String reason = "su exit " + exitCode;
                        if (!output.isEmpty()) reason += ": " + output;
                        Log.e(TAG, "Root force-stop failed for " + packageName + ": " + reason);
                        finish(pending, Activity.RESULT_CANCELED, reason);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    if (command != null) command.destroyForcibly();
                    finish(pending, Activity.RESULT_CANCELED, "Interrupted");
                } catch (Throwable t) {
                    if (command != null) command.destroyForcibly();
                    String reason = t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage());
                    Log.e(TAG, "Could not execute Magisk su for " + packageName, t);
                    finish(pending, Activity.RESULT_CANCELED, reason);
                }
            }
        }, "HideQuestBloat-RootTaskAction");
        worker.start();
    }

    private static void finish(PendingResult pending, int resultCode, String resultData) {
        try {
            pending.setResultCode(resultCode);
            pending.setResultData(resultData);
        } finally {
            pending.finish();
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
            // Do not reject an app merely because Android marks it as a system or
            // updated-system package. Quest ships user-facing Meta apps with those
            // flags too. The explicit core-shell denylist above remains protected.
            context.getPackageManager().getApplicationInfo(packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private static String readOutput(InputStream input) {
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[256];
            int count;
            while ((count = input.read(buffer)) != -1 && output.size() < 2048) {
                output.write(buffer, 0, count);
            }
            return output.toString("UTF-8").trim();
        } catch (Throwable ignored) {
            return "";
        }
    }
}
