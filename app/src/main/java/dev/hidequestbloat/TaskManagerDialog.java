package dev.hidequestbloat;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.concurrent.TimeUnit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * In-SystemUX task switcher opened by double-tapping the Library dock button.
 *
 * Uses only ActivityManager's live task list. UsageStats and process-list fallbacks are
 * intentionally not used: they include apps that were used earlier but are not running.
 * The close action removes the task and force-stops only non-system packages.
 */
final class TaskManagerDialog {
    private TaskManagerDialog() {}

    private static final int WIDTH_DP = 520;
    private static final int HEIGHT_DP = 400;

    private static View overlayRoot;
    private static WindowManager overlayWm;

    private static final class TaskEntry {
        final List<Integer> taskIds = new ArrayList<>();
        final String packageName;
        final String label;
        final Drawable icon;

        TaskEntry(String packageName, String label, Drawable icon) {
            this.packageName = packageName;
            this.label = label;
            this.icon = icon;
        }
    }

    /** Double-tap while the switcher is open closes it. */
    static void show(Context context) {
        if (context == null) return;
        if (overlayRoot != null) {
            dismiss();
            return;
        }
        try {
            ActivityManager manager =
                    (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            PackageManager pm = context.getPackageManager();
            List<TaskEntry> tasks = collectTasks(manager, pm);
            String selectedLanguage = Settings.System.getString(
                    context.getContentResolver(), Keys.APP_LANGUAGE);
            boolean ru = "ru".equals(selectedLanguage)
                    || (selectedLanguage == null
                    && "ru".equals(Locale.getDefault().getLanguage()));

            final LinearLayout root = new LinearLayout(context);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xF2161618);
            bg.setCornerRadius(dp(context, 16));
            root.setBackground(bg);

            final TextView title = new TextView(context);
            title.setTextColor(Color.WHITE);
            title.setTextSize(18);
            title.setPadding(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 10));
            setTitle(title, ru, tasks.size());
            root.addView(title);

            final TextView feedback = new TextView(context);
            feedback.setTextColor(0xFFFF9999);
            feedback.setTextSize(12);
            feedback.setPadding(dp(context, 8), dp(context, 2), dp(context, 8), dp(context, 8));
            feedback.setVisibility(View.GONE);
            root.addView(feedback);

            // The list consumes the available middle space. The Close button is outside
            // the ScrollView, so it remains visible even when the list is long or empty.
            final ScrollView scroll = new ScrollView(context);
            final LinearLayout rows = new LinearLayout(context);
            rows.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(rows);
            root.addView(scroll, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

            if (tasks.isEmpty()) {
                rows.addView(emptyText(context, ru
                        ? "Нет запущенных пользовательских приложений"
                        : "No running user apps"));
            }

            final int[] remaining = {tasks.size()};
            for (final TaskEntry task : tasks) {
                final LinearLayout item = new LinearLayout(context);
                item.setOrientation(LinearLayout.VERTICAL);
                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(context, 10), dp(context, 10), dp(context, 10), dp(context, 10));
                row.setBackground(pressedBackground(context));

                ImageView icon = new ImageView(context);
                icon.setImageDrawable(task.icon);
                LinearLayout.LayoutParams iconLp =
                        new LinearLayout.LayoutParams(dp(context, 42), dp(context, 42));
                iconLp.setMargins(0, 0, dp(context, 12), 0);
                row.addView(icon, iconLp);

                LinearLayout labels = new LinearLayout(context);
                labels.setOrientation(LinearLayout.VERTICAL);
                TextView name = new TextView(context);
                name.setText(task.label);
                name.setTextColor(Color.WHITE);
                name.setTextSize(16);
                name.setMaxLines(1);
                TextView pkgView = new TextView(context);
                pkgView.setText(task.packageName);
                pkgView.setTextColor(0xFFAAAAAA);
                pkgView.setTextSize(11);
                pkgView.setMaxLines(1);
                labels.addView(name);
                labels.addView(pkgView);
                row.addView(labels, new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                TextView closeApp = new TextView(context);
                closeApp.setText("×");
                closeApp.setTextColor(0xFFFF7777);
                closeApp.setTextSize(25);
                closeApp.setGravity(Gravity.CENTER);
                closeApp.setBackground(pressedBackground(context));
                closeApp.setContentDescription(ru ? "Закрыть приложение" : "Close app");
                final boolean ruFinal = ru;
                closeApp.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View view) {
                        String closeError = closeTask(view.getContext(), task);
                        if (closeError != null) {
                            feedback.setText((ruFinal ? "Ошибка: " : "Error: ") + closeError);
                            feedback.setVisibility(View.VISIBLE);
                            LogGate.log("Close app rejected for " + task.packageName + ": " + closeError);
                            return;
                        }
                        feedback.setVisibility(View.GONE);
                        rows.removeView(item);
                        remaining[0]--;
                        setTitle(title, ruFinal, remaining[0]);
                        if (remaining[0] <= 0) {
                            rows.addView(emptyText(view.getContext(), ruFinal
                                    ? "Нет запущенных пользовательских приложений"
                                    : "No running user apps"));
                        }
                    }
                });
                LinearLayout.LayoutParams closeLp =
                        new LinearLayout.LayoutParams(dp(context, 44), dp(context, 44));
                closeLp.leftMargin = dp(context, 8);
                row.addView(closeApp, closeLp);

                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View view) {
                        switchTo(view.getContext(), task);
                    }
                });
                item.addView(row, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                View divider = new View(context);
                divider.setBackgroundColor(0xFF383838);
                item.addView(divider, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1)));
                rows.addView(item, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            }

            TextView close = new TextView(context);
            close.setText(ru ? "Закрыть диспетчер" : "Close task switcher");
            close.setTextColor(Color.WHITE);
            close.setTextSize(14);
            close.setGravity(Gravity.CENTER);
            close.setMinHeight(dp(context, 48));
            close.setPadding(dp(context, 16), dp(context, 10), dp(context, 16), dp(context, 10));
            close.setBackground(pressedBackground(context));
            close.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    dismiss();
                }
            });
            LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            closeLp.topMargin = dp(context, 8);
            root.addView(close, closeLp);

            root.setOnTouchListener(new View.OnTouchListener() {
                @Override public boolean onTouch(View v, MotionEvent event) {
                    if (event.getAction() == MotionEvent.ACTION_OUTSIDE) {
                        dismiss();
                        return true;
                    }
                    return false;
                }
            });

            WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) throw new IllegalStateException("WindowManager unavailable");
            int windowType = addTopmostOverlay(wm, root, context);
            overlayRoot = root;
            overlayWm = wm;
            LogGate.log("Task switcher overlay added; type=" + windowType
                    + " actual_user_tasks=" + tasks.size());
        } catch (Throwable t) {
            overlayRoot = null;
            overlayWm = null;
            LogGate.log("Task switcher failed: " + t);
        }
    }

    static void dismiss() {
        View root = overlayRoot;
        WindowManager wm = overlayWm;
        overlayRoot = null;
        overlayWm = null;
        if (root == null || wm == null) return;
        try {
            wm.removeViewImmediate(root);
        } catch (Throwable t) {
            LogGate.log("Task switcher dismiss failed: " + t);
        }
    }

    private static void setTitle(TextView title, boolean ru, int count) {
        title.setText((ru ? "Запущенные приложения · " : "Running apps · ") + count);
    }

    private static TextView emptyText(Context context, String text) {
        TextView empty = new TextView(context);
        empty.setText(text);
        empty.setTextColor(Color.LTGRAY);
        empty.setTextSize(15);
        empty.setPadding(dp(context, 12), dp(context, 20), dp(context, 12), dp(context, 20));
        return empty;
    }

    private static boolean isExcluded(String pkg) {
        return pkg == null || pkg.length() == 0
                || "android".equals(pkg)
                || "com.android.systemui".equals(pkg)
                || "com.oculus.systemux".equals(pkg)
                || "com.oculus.vrshell".equals(pkg)
                || "dev.hidequestbloat".equals(pkg);
    }

    /**
     * getRunningTasks() is a recent-task list on modern Android, not a live-process list.
     * Intersect it with getRunningAppProcesses() so stale Recents entries are never shown.
     */
    private static List<TaskEntry> collectTasks(ActivityManager manager, PackageManager pm) {
        Map<String, List<Integer>> liveTaskIds = new LinkedHashMap<>();
        Map<String, ActivityManager.RunningAppProcessInfo> liveProcesses = new LinkedHashMap<>();
        if (manager == null) return new ArrayList<>();

        try {
            List<ActivityManager.RunningAppProcessInfo> processes = manager.getRunningAppProcesses();
            if (processes != null) {
                int ignoredCached = 0;
                for (ActivityManager.RunningAppProcessInfo process : processes) {
                    if (process == null) continue;
                    // Cached processes can remain resident long after the user last opened
                    // an app. They are not active tasks and must not appear in this switcher.
                    if (process.importance
                            > ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE) {
                        if (process.importance
                                <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED) {
                            ignoredCached++;
                        }
                        continue;
                    }
                    if (process.pkgList == null) continue;
                    for (String pkg : process.pkgList) {
                        if (!isExcluded(pkg)) liveProcesses.put(pkg, process);
                    }
                }
                LogGate.log("Ignored cached app processes=" + ignoredCached);
            }
            LogGate.log("Active app process packages=" + liveProcesses.size());
        } catch (Throwable t) {
            LogGate.log("getRunningAppProcesses failed: " + t);
            return new ArrayList<>();
        }

        try {
            List<ActivityManager.RunningTaskInfo> running = manager.getRunningTasks(100);
            LogGate.log("getRunningTasks returned " + (running == null ? "null" : running.size()));
            if (running != null) {
                for (ActivityManager.RunningTaskInfo task : running) {
                    if (task == null || task.id < 0 || task.numActivities <= 0) continue;
                    ComponentName component = task.topActivity != null ? task.topActivity : task.baseActivity;
                    if (component == null) continue;
                    String pkg = component.getPackageName();
                    if (!liveProcesses.containsKey(pkg)) continue;
                    List<Integer> ids = liveTaskIds.get(pkg);
                    if (ids == null) {
                        ids = new ArrayList<>();
                        liveTaskIds.put(pkg, ids);
                    }
                    if (!ids.contains(task.id)) ids.add(task.id);
                }
            }
        } catch (Throwable t) {
            LogGate.log("getRunningTasks failed: " + t);
        }

        Map<String, TaskEntry> unique = new LinkedHashMap<>();
        for (String pkg : liveProcesses.keySet()) {
            if (isExcluded(pkg)) continue;
            try {
                ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                if ((info.flags & (ApplicationInfo.FLAG_SYSTEM
                        | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0) continue;
                if (pm.getLaunchIntentForPackage(pkg) == null) continue;
                TaskEntry entry = new TaskEntry(pkg,
                        String.valueOf(pm.getApplicationLabel(info)), pm.getApplicationIcon(info));
                List<Integer> ids = liveTaskIds.get(pkg);
                if (ids != null) entry.taskIds.addAll(ids);
                unique.put(pkg, entry);
            } catch (Throwable ignored) {
                // Package disappeared or is not visible to PackageManager.
            }
        }
        LogGate.log("Task switcher collected " + unique.size()
                + " active user apps (cached processes excluded)");
        return new ArrayList<>(unique.values());
    }

    /**
     * Returns null only when force-stop was accepted. Removing a Recents entry alone is not
     * reported as closing the app. If SystemUX lacks FORCE_STOP_PACKAGES, try Magisk su.
     */
    private static String closeTask(Context context, TaskEntry task) {
        ActivityManager manager =
                (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (manager == null) return "ActivityManager unavailable";

        try {
            ApplicationInfo info = context.getPackageManager()
                    .getApplicationInfo(task.packageName, 0);
            if ((info.flags & (ApplicationInfo.FLAG_SYSTEM
                    | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0) {
                return "System apps are protected";
            }
        } catch (Throwable t) {
            return "Package lookup failed: " + shortError(t);
        }

        boolean stopped = false;
        String error = "permission denied";
        try {
            java.lang.reflect.Method forceStop =
                    ActivityManager.class.getDeclaredMethod("forceStopPackage", String.class);
            forceStop.setAccessible(true);
            forceStop.invoke(manager, task.packageName);
            stopped = true;
            LogGate.log("forceStopPackage accepted for " + task.packageName);
        } catch (Throwable t) {
            error = shortError(t);
            LogGate.log("forceStopPackage failed for " + task.packageName + ": " + error);
        }

        if (!stopped) {
            try {
                if (!task.packageName.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")) {
                    return "Invalid package name";
                }
                Process process = new ProcessBuilder("su", "-c",
                        "id && am force-stop --user 0 " + task.packageName)
                        .redirectErrorStream(true).start();
                if (!process.waitFor(5, TimeUnit.SECONDS)) {
                    process.destroy();
                    return "Root command timed out";
                }
                java.io.ByteArrayOutputStream captured = new java.io.ByteArrayOutputStream();
                java.io.InputStream stream = process.getInputStream();
                byte[] buffer = new byte[512];
                int read;
                while ((read = stream.read(buffer)) != -1) {
                    int keep = Math.min(read, Math.max(0, 2048 - captured.size()));
                    if (keep > 0) captured.write(buffer, 0, keep);
                }
                String commandOutput = captured.toString("UTF-8").trim();
                int exitCode = process.exitValue();
                if (exitCode == 0) {
                    stopped = true;
                    LogGate.log("Root force-stop accepted for " + task.packageName
                            + "; " + commandOutput);
                } else {
                    error = "su exit code " + exitCode
                            + (commandOutput.length() == 0 ? "" : ": " + commandOutput);
                    LogGate.log("Root force-stop rejected for " + task.packageName + ": " + error);
                }
            } catch (Throwable t) {
                error = shortError(t);
                LogGate.log("Root force-stop failed for " + task.packageName + ": " + error);
            }
        }

        if (!stopped) return error;

        // Clean up the task from Recents after the package stop request.
        for (int id : task.taskIds) {
            try {
                java.lang.reflect.Method removeTask =
                        ActivityManager.class.getDeclaredMethod("removeTask", int.class);
                removeTask.setAccessible(true);
                Object result = removeTask.invoke(manager, id);
                LogGate.log("removeTask(" + id + ") for " + task.packageName + " => " + result);
            } catch (Throwable t) {
                LogGate.log("removeTask failed for " + task.packageName + ": " + t);
            }
        }
        return null;
    }

    private static String shortError(Throwable t) {
        Throwable cause = t;
        if (t instanceof java.lang.reflect.InvocationTargetException
                && ((java.lang.reflect.InvocationTargetException) t).getCause() != null) {
            cause = ((java.lang.reflect.InvocationTargetException) t).getCause();
        }
        String message = cause.getMessage();
        String result = cause.getClass().getSimpleName()
                + (message == null || message.length() == 0 ? "" : ": " + message);
        return result.length() > 120 ? result.substring(0, 120) : result;
    }

    /**
     * SystemUX is a privileged system process. Prefer the system-error layer, which is above
     * normal application and VR app windows; fall back only when Horizon rejects that type.
     */
    private static int addTopmostOverlay(WindowManager wm, View root, Context context) {
        int[] types = {
                WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
                WindowManager.LayoutParams.TYPE_SYSTEM_DIALOG,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        };
        Throwable lastError = null;
        for (int type : types) {
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    dp(context, WIDTH_DP),
                    dp(context, HEIGHT_DP),
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.CENTER;
            lp.dimAmount = 0f;
            lp.setTitle("HideQuestBloat task switcher");
            try {
                wm.addView(root, lp);
                return type;
            } catch (Throwable t) {
                lastError = t;
                LogGate.log("Overlay type " + type + " rejected: " + t);
            }
        }
        throw new IllegalStateException("No permitted overlay window type", lastError);
    }

    private static void switchTo(final Context context, final TaskEntry task) {
        dismiss();
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() {
                boolean moved = false;
                try {
                    ActivityManager manager =
                            (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
                    if (manager != null && !task.taskIds.isEmpty()) {
                        manager.moveTaskToFront(task.taskIds.get(0), 0);
                        moved = true;
                        LogGate.log("Moved task to front: " + task.packageName);
                    }
                } catch (Throwable t) {
                    LogGate.log("moveTaskToFront failed for " + task.packageName + ": " + t);
                }
                if (!moved) {
                    try {
                        Intent launch = context.getPackageManager().getLaunchIntentForPackage(task.packageName);
                        if (launch != null) {
                            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                    | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                            context.startActivity(launch);
                            LogGate.log("Launched task fallback: " + task.packageName);
                        } else {
                            LogGate.log("No launch intent for task: " + task.packageName);
                        }
                    } catch (Throwable t) {
                        LogGate.log("task fallback launch failed for " + task.packageName + ": " + t);
                    }
                }
            }
        }, 120L);
    }

    private static StateListDrawable pressedBackground(Context context) {
        StateListDrawable states = new StateListDrawable();
        GradientDrawable pressed = new GradientDrawable();
        pressed.setColor(0xFF383838);
        pressed.setCornerRadius(dp(context, 8));
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(0xFF242424);
        normal.setCornerRadius(dp(context, 8));
        states.addState(new int[]{android.R.attr.state_pressed}, pressed);
        states.addState(new int[]{}, normal);
        return states;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}