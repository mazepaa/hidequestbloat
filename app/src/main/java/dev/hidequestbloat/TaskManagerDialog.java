package dev.hidequestbloat;

import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.StateListDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.os.Handler;
import android.os.Looper;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Small in-SystemUX task switcher opened by double-tapping the Library dock button. */
final class TaskManagerDialog {
    private TaskManagerDialog() {}

    private static final class TaskEntry {
        final int taskId;
        final String packageName;
        final String label;
        final Drawable icon;

        TaskEntry(int taskId, String packageName, String label, Drawable icon) {
            this.taskId = taskId;
            this.packageName = packageName;
            this.label = label;
            this.icon = icon;
        }
    }

    static void show(Context context) {
        if (context == null) return;
        try {
            ActivityManager manager =
                    (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            PackageManager pm = context.getPackageManager();
            List<TaskEntry> tasks = collectTasks(context, manager, pm);
            boolean ru = "ru".equals(Locale.getDefault().getLanguage());

            LinearLayout content = new LinearLayout(context);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 4));
            final AlertDialog[] dialogRef = new AlertDialog[1];
            ScrollView scroll = new ScrollView(context);
            scroll.setFillViewport(true);
            LinearLayout rows = new LinearLayout(context);
            rows.setOrientation(LinearLayout.VERTICAL);

            if (tasks.isEmpty()) {
                TextView empty = new TextView(context);
                empty.setText(ru
                        ? "Нет доступных активных задач. Возможно, Horizon ограничил доступ к списку."
                        : "No active tasks are available. Horizon may have restricted task-list access.");
                empty.setTextColor(Color.LTGRAY);
                empty.setTextSize(15);
                empty.setPadding(dp(context, 12), dp(context, 20), dp(context, 12), dp(context, 20));
                rows.addView(empty);
            } else {
                for (final TaskEntry task : tasks) {
                    LinearLayout row = new LinearLayout(context);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(context, 10), dp(context, 10), dp(context, 10), dp(context, 10));
                    row.setBackground(neutralPressedBackground(context));

                    ImageView icon = new ImageView(context);
                    icon.setImageDrawable(task.icon);
                    LinearLayout.LayoutParams iconLp =
                            new LinearLayout.LayoutParams(dp(context, 42), dp(context, 42));
                    iconLp.setMargins(0, 0, dp(context, 12), 0);
                    row.addView(icon, iconLp);

                    LinearLayout labels = new LinearLayout(context);
                    labels.setOrientation(LinearLayout.VERTICAL);
                    TextView title = new TextView(context);
                    title.setText(task.label);
                    title.setTextColor(Color.WHITE);
                    title.setTextSize(16);
                    title.setMaxLines(1);
                    TextView packageName = new TextView(context);
                    packageName.setText(task.packageName);
                    packageName.setTextColor(0xFFAAAAAA);
                    packageName.setTextSize(11);
                    packageName.setMaxLines(1);
                    labels.addView(title);
                    labels.addView(packageName);
                    row.addView(labels, new LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                    TextView closeApp = new TextView(context);
                    closeApp.setText("×");
                    closeApp.setTextColor(0xFFFF7777);
                    closeApp.setTextSize(25);
                    closeApp.setGravity(Gravity.CENTER);
                    closeApp.setMinWidth(dp(context, 44));
                    closeApp.setMinHeight(dp(context, 44));
                    closeApp.setBackground(neutralPressedBackground(context));
                    closeApp.setContentDescription(ru ? "Закрыть приложение" : "Close app");
                    closeApp.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View view) {
                            closeTask(context, task);
                            rows.removeView(row);
                            if (rows.getChildCount() == 0) {
                                TextView empty = new TextView(context);
                                empty.setText(ru ? "Нет открытых приложений" : "No open apps");
                                empty.setTextColor(Color.LTGRAY);
                                empty.setPadding(dp(context, 12), dp(context, 20), dp(context, 12), dp(context, 20));
                                rows.addView(empty);
                            }
                        }
                    });
                    LinearLayout.LayoutParams closeAppLp = new LinearLayout.LayoutParams(
                            dp(context, 44), dp(context, 44));
                    closeAppLp.leftMargin = dp(context, 8);
                    row.addView(closeApp, closeAppLp);

                    row.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View view) {
                            switchTo(context, task, dialogRef[0]);
                        }
                    });
                    rows.addView(row, new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                    View divider = new View(context);
                    divider.setBackgroundColor(0xFF383838);
                    rows.addView(divider, new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1)));
                }
            }

            scroll.addView(rows);
            content.addView(scroll, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(context, Math.min(440, Math.max(100, tasks.size() * 64 + 24)))));
            TextView close = new TextView(context);
            close.setText(ru ? "Закрыть" : "Close");
            close.setTextColor(Color.WHITE);
            close.setTextSize(14);
            close.setGravity(Gravity.CENTER);
            close.setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 12));
            close.setBackground(neutralPressedBackground(context));
            LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            closeLp.topMargin = dp(context, 8);
            content.addView(close, closeLp);

            AlertDialog dialog = new AlertDialog.Builder(context,
                    android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle((ru ? "Открытые приложения · " : "Open apps · ") + tasks.size())
                    .setView(content)
                    .create();
            dialogRef[0] = dialog;
            close.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    dialog.dismiss();
                }
            });

            // SystemUX invokes this from the dock, whose window is only dock-height.
            // Use a separate system overlay window so the task switcher is not clipped
            // to the dock's bounds.
            Window window = dialog.getWindow();
            if (window != null) {
                window.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
                // Keep SystemUX and the dock visible. A dim-behind layer made the
                // entire shell appear to disappear on Horizon OS.
                window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
                window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                WindowManager.LayoutParams attrs = window.getAttributes();
                attrs.gravity = Gravity.CENTER;
                attrs.width = dp(context, 520);
                attrs.height = dp(context, 400);
                attrs.dimAmount = 0f;
                window.setAttributes(attrs);
            }
            dialog.show();
            if (dialog.getWindow() != null) {
                Window shownWindow = dialog.getWindow();
                shownWindow.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
                shownWindow.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
                shownWindow.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                shownWindow.setLayout(dp(context, 520), dp(context, 400));
                shownWindow.setGravity(Gravity.CENTER);
            }
            LogGate.log("Task switcher displayed as centered overlay, unique_tasks=" + tasks.size());
        } catch (Throwable t) {
            LogGate.log("Task switcher failed: " + t);
        }
    }

    private static List<TaskEntry> collectTasks(Context context, ActivityManager manager, PackageManager pm) {
        Map<String, TaskEntry> unique = new LinkedHashMap<>();
        if (manager == null) return new ArrayList<>(unique.values());
        try {
            List<ActivityManager.RunningTaskInfo> running = manager.getRunningTasks(100);
            LogGate.log("getRunningTasks returned " + (running == null ? "null" : running.size()));
            if (running != null) for (ActivityManager.RunningTaskInfo task : running) {
                if (task == null) continue;
                ComponentName component = task.topActivity != null ? task.topActivity : task.baseActivity;
                if (component == null) continue;
                String pkg = component.getPackageName();
                if (pkg == null || pkg.length() == 0
                        || "android".equals(pkg)
                        || "com.android.systemui".equals(pkg)
                        || "com.oculus.systemux".equals(pkg)
                        || "com.oculus.vrshell".equals(pkg)
                        || "dev.hidequestbloat".equals(pkg)
                        || unique.containsKey(pkg)) continue;
                try {
                    ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                    String label = String.valueOf(pm.getApplicationLabel(info));
                    Drawable icon = pm.getApplicationIcon(info);
                    unique.put(pkg, new TaskEntry(task.id, pkg, label, icon));
                } catch (Throwable ignored) {
                    // Ignore tasks whose package disappeared or is not visible to PackageManager.
                }
            }
        } catch (Throwable t) {
            LogGate.log("getRunningTasks failed: " + t);
        }

        // Horizon may deny the task list to SystemUX on some OS builds. Fall back
        // to recent foreground usage; these entries can still be reopened directly.
        if (unique.isEmpty()) {
            try {
                UsageStatsManager usageManager =
                        (UsageStatsManager) context.getSystemService(Context.USAGE_STATS_SERVICE);
                long now = System.currentTimeMillis();
                List<UsageStats> stats = usageManager == null ? null
                        : usageManager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY,
                                now - 24L * 60L * 60L * 1000L, now);
                LogGate.log("UsageStats fallback returned " + (stats == null ? "null" : stats.size()));
                if (stats != null) {
                    Collections.sort(stats, new Comparator<UsageStats>() {
                        @Override public int compare(UsageStats a, UsageStats b) {
                            return Long.compare(b.getLastTimeUsed(), a.getLastTimeUsed());
                        }
                    });
                    for (UsageStats stat : stats) {
                        if (stat == null || stat.getLastTimeUsed() <= 0) continue;
                        String pkg = stat.getPackageName();
                        if (pkg == null || pkg.length() == 0
                                || "android".equals(pkg)
                                || "com.android.systemui".equals(pkg)
                                || "com.oculus.systemux".equals(pkg)
                                || "com.oculus.vrshell".equals(pkg)
                                || "dev.hidequestbloat".equals(pkg)
                                || unique.containsKey(pkg)) continue;
                        try {
                            Intent launch = pm.getLaunchIntentForPackage(pkg);
                            if (launch == null) continue;
                            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                            String label = String.valueOf(pm.getApplicationLabel(info));
                            Drawable icon = pm.getApplicationIcon(info);
                            unique.put(pkg, new TaskEntry(-1, pkg, label, icon));
                            if (unique.size() >= 30) break;
                        } catch (Throwable ignored) {
                            // Skip packages that are no longer installed or visible.
                        }
                    }
                }
            } catch (Throwable t) {
                LogGate.log("UsageStats fallback failed: " + t);
            }
        }
        LogGate.log("Task switcher collected " + unique.size() + " entries");
        return new ArrayList<>(unique.values());
    }

    private static void closeTask(Context context, TaskEntry task) {
        boolean closed = false;
        try {
            ActivityManager manager =
                    (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (manager != null && task.taskId >= 0) {
                java.lang.reflect.Method removeTask =
                        ActivityManager.class.getDeclaredMethod("removeTask", int.class);
                removeTask.setAccessible(true);
                Object result = removeTask.invoke(manager, task.taskId);
                closed = !(result instanceof Boolean) || ((Boolean) result).booleanValue();
                LogGate.log("Removed task: " + task.packageName + " id=" + task.taskId);
            }
        } catch (Throwable t) {
            LogGate.log("removeTask failed for " + task.packageName + ": " + t);
        }
        // UsageStats fallback entries have no task id. SystemUX may have the
        // privileged FORCE_STOP_PACKAGES permission, so try its hidden API.
        if (!closed) {
            try {
                ActivityManager manager =
                        (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
                java.lang.reflect.Method method =
                        ActivityManager.class.getDeclaredMethod("forceStopPackage", String.class);
                method.setAccessible(true);
                method.invoke(manager, task.packageName);
                closed = true;
                LogGate.log("Force-stopped fallback package: " + task.packageName);
            } catch (Throwable t) {
                LogGate.log("Could not close " + task.packageName + ": " + t);
            }
        }
    }

    private static void switchTo(final Context context, final TaskEntry task, final AlertDialog dialog) {
        // Remove the overlay before foregrounding another task; Horizon may ignore
        // moveTaskToFront while this window is still visible.
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() {
                boolean moved = false;
                try {
                    ActivityManager manager =
                            (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
                    if (manager != null && task.taskId >= 0) {
                        manager.moveTaskToFront(task.taskId, 0);
                        moved = true;
                        LogGate.log("Moved task to front: " + task.packageName + " id=" + task.taskId);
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
        }, 180L);
    }

    private static StateListDrawable neutralPressedBackground(Context context) {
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
