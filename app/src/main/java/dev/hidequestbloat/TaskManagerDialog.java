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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** In-SystemUX task switcher opened by double-tapping the Library dock button. */
final class TaskManagerDialog {
    private TaskManagerDialog() {}

    private static final int WIDTH_DP = 520;
    private static final int LIST_MAX_DP = 280;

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
            boolean ru = isRussian(context);

            final LinearLayout root = new LinearLayout(context);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12));
            GradientDrawable background = new GradientDrawable();
            background.setColor(0xF2161618);
            background.setCornerRadius(dp(context, 16));
            root.setBackground(background);

            final TextView title = new TextView(context);
            title.setTextColor(Color.WHITE);
            title.setTextSize(18);
            title.setPadding(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 10));
            setTitle(title, ru, tasks.size());
            root.addView(title);

            final ScrollView scroll = new ScrollView(context);
            final LinearLayout rows = new LinearLayout(context);
            rows.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(rows);
            int listHeight = Math.min(LIST_MAX_DP, Math.max(80, tasks.size() * 64 + 8));
            root.addView(scroll, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(context, listHeight)));

            if (tasks.isEmpty()) {
                rows.addView(emptyText(context, ru
                        ? "Нет запущенных приложений"
                        : "No running apps"));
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
                LinearLayout.LayoutParams iconParams =
                        new LinearLayout.LayoutParams(dp(context, 42), dp(context, 42));
                iconParams.setMargins(0, 0, dp(context, 12), 0);
                row.addView(icon, iconParams);

                LinearLayout labels = new LinearLayout(context);
                labels.setOrientation(LinearLayout.VERTICAL);

                TextView name = new TextView(context);
                name.setText(task.label);
                name.setTextColor(Color.WHITE);
                name.setTextSize(16);
                name.setMaxLines(1);

                TextView packageName = new TextView(context);
                packageName.setText(task.packageName);
                packageName.setTextColor(0xFFAAAAAA);
                packageName.setTextSize(11);
                packageName.setMaxLines(1);

                labels.addView(name);
                labels.addView(packageName);
                row.addView(labels, new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                TextView closeApp = new TextView(context);
                closeApp.setText("×");
                closeApp.setTextColor(0xFFFF7777);
                closeApp.setTextSize(25);
                closeApp.setGravity(Gravity.CENTER);
                closeApp.setBackground(pressedBackground(context));
                closeApp.setContentDescription(ru ? "Закрыть приложение" : "Close app");
                final boolean russian = ru;
                closeApp.setOnClickListener(view -> {
                    if (!closeTask(view.getContext(), task)) return;
                    rows.removeView(item);
                    remaining[0]--;
                    setTitle(title, russian, remaining[0]);
                    if (remaining[0] <= 0) {
                        rows.addView(emptyText(view.getContext(), russian
                                ? "Нет запущенных приложений"
                                : "No running apps"));
                    }
                });
                LinearLayout.LayoutParams closeParams =
                        new LinearLayout.LayoutParams(dp(context, 44), dp(context, 44));
                closeParams.leftMargin = dp(context, 8);
                row.addView(closeApp, closeParams);

                row.setOnClickListener(view -> switchTo(view.getContext(), task));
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
            close.setText(ru ? "Закрыть" : "Close");
            close.setTextColor(Color.WHITE);
            close.setTextSize(14);
            close.setGravity(Gravity.CENTER);
            close.setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 12));
            close.setBackground(pressedBackground(context));
            close.setOnClickListener(view -> dismiss());
            LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            closeParams.topMargin = dp(context, 8);
            root.addView(close, closeParams);

            root.setOnTouchListener((view, event) -> {
                if (event.getAction() == MotionEvent.ACTION_OUTSIDE) {
                    dismiss();
                    return true;
                }
                return false;
            });

            WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    dp(context, WIDTH_DP),
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.CENTER;
            params.dimAmount = 0f;
            params.setTitle("HideQuestBloat task switcher");
            wm.addView(root, params);
            overlayRoot = root;
            overlayWm = wm;
            LogGate.log("Task switcher overlay added; user_apps=" + tasks.size());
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

    private static boolean isRussian(Context context) {
        try {
            String selected = Settings.System.getString(
                    context.getContentResolver(), Keys.APP_LANGUAGE);
            if ("ru".equals(selected)) return true;
            if ("en".equals(selected)) return false;
        } catch (Throwable t) {
            LogGate.log("Could not read app language: " + t);
        }
        return "ru".equals(Locale.getDefault().getLanguage());
    }

    private static void setTitle(TextView title, boolean ru, int count) {
        title.setText((ru ? "Запущенные приложения · " : "Running apps · ") + count);
    }

    private static TextView emptyText(Context context, String value) {
        TextView text = new TextView(context);
        text.setText(value);
        text.setTextColor(Color.LTGRAY);
        text.setTextSize(15);
        text.setPadding(dp(context, 12), dp(context, 20), dp(context, 12), dp(context, 20));
        return text;
    }

    private static boolean isExcluded(String pkg) {
        return pkg == null || pkg.length() == 0
                || "android".equals(pkg)
                || "com.android.systemui".equals(pkg)
                || "com.oculus.systemux".equals(pkg)
                || "com.oculus.vrshell".equals(pkg)
                || "dev.hidequestbloat".equals(pkg);
    }

    private static boolean isSystemApp(ApplicationInfo info) {
        return info == null || (info.flags & (ApplicationInfo.FLAG_SYSTEM
                | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
    }

    private static Map<String, Integer> livePackages(ActivityManager manager) {
        try {
            List<ActivityManager.RunningAppProcessInfo> processes = manager.getRunningAppProcesses();
            if (processes == null) return null;
            Map<String, Integer> best = new HashMap<>();
            for (ActivityManager.RunningAppProcessInfo process : processes) {
                if (process == null || process.pkgList == null
                        || process.importance >= ActivityManager.RunningAppProcessInfo.IMPORTANCE_GONE) {
                    continue;
                }
                for (String pkg : process.pkgList) {
                    Integer old = best.get(pkg);
                    if (old == null || process.importance < old) {
                        best.put(pkg, process.importance);
                    }
                }
            }
            // SystemUX may be restricted to seeing only its own process.
            return best.size() <= 1 ? null : best;
        } catch (Throwable t) {
            LogGate.log("getRunningAppProcesses failed: " + t);
            return null;
        }
    }

    private static List<TaskEntry> collectTasks(ActivityManager manager, PackageManager pm) {
        Map<String, TaskEntry> unique = new LinkedHashMap<>();
        if (manager == null) return new ArrayList<>();
        Map<String, Integer> live = livePackages(manager);

        try {
            List<ActivityManager.RunningTaskInfo> running = manager.getRunningTasks(100);
            LogGate.log("getRunningTasks returned " + (running == null ? "null" : running.size()));
            if (running != null) {
                for (ActivityManager.RunningTaskInfo task : running) {
                    if (task == null) continue;
                    ComponentName component = task.topActivity != null
                            ? task.topActivity : task.baseActivity;
                    if (component == null) continue;
                    String pkg = component.getPackageName();
                    if (isExcluded(pkg) || unique.containsKey(pkg)) continue;
                    if (live != null && !live.containsKey(pkg)) continue;

                    try {
                        ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                        if (isSystemApp(info)) {
                            LogGate.log("Skipping system app from task list: " + pkg);
                            continue;
                        }
                        TaskEntry entry = new TaskEntry(pkg,
                                String.valueOf(pm.getApplicationLabel(info)),
                                pm.getApplicationIcon(info));
                        entry.taskIds.add(task.id);
                        unique.put(pkg, entry);
                    } catch (Throwable ignored) {
                        // Ignore removed or unavailable packages.
                    }
                }
            }
        } catch (Throwable t) {
            LogGate.log("getRunningTasks failed: " + t);
        }

        // If Horizon hides the task list, show only live user-app processes.
        if (unique.isEmpty() && live != null) {
            for (Map.Entry<String, Integer> entry : live.entrySet()) {
                String pkg = entry.getKey();
                if (isExcluded(pkg)
                        || entry.getValue() > ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE) {
                    continue;
                }
                try {
                    if (pm.getLaunchIntentForPackage(pkg) == null) continue;
                    ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                    if (isSystemApp(info)) {
                        LogGate.log("Skipping system app from process list: " + pkg);
                        continue;
                    }
                    unique.put(pkg, new TaskEntry(pkg,
                            String.valueOf(pm.getApplicationLabel(info)), pm.getApplicationIcon(info)));
                } catch (Throwable ignored) {
                    // Skip packages that are no longer installed or visible.
                }
            }
        }
        LogGate.log("Task switcher collected " + unique.size() + " user apps");
        return new ArrayList<>(unique.values());
    }

    private static boolean closeTask(Context context, TaskEntry task) {
        boolean closed = false;
        ActivityManager manager =
                (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (manager != null) {
            for (int id : task.taskIds) {
                try {
                    java.lang.reflect.Method removeTask =
                            ActivityManager.class.getDeclaredMethod("removeTask", int.class);
                    removeTask.setAccessible(true);
                    Object result = removeTask.invoke(manager, id);
                    if (!(result instanceof Boolean) || ((Boolean) result).booleanValue()) closed = true;
                    LogGate.log("Removed task: " + task.packageName + " id=" + id);
                } catch (Throwable t) {
                    LogGate.log("removeTask failed for " + task.packageName + ": " + t);
                }
            }
        }
        if (!closed && manager != null) {
            try {
                ApplicationInfo info = context.getPackageManager()
                        .getApplicationInfo(task.packageName, 0);
                if (isSystemApp(info)) {
                    LogGate.log("Refusing to force-stop system package: " + task.packageName);
                    return false;
                }
                java.lang.reflect.Method forceStop =
                        ActivityManager.class.getDeclaredMethod("forceStopPackage", String.class);
                forceStop.setAccessible(true);
                forceStop.invoke(manager, task.packageName);
                closed = true;
                LogGate.log("Force-stopped package: " + task.packageName);
            } catch (Throwable t) {
                LogGate.log("Could not close " + task.packageName + ": " + t);
            }
        }
        return closed;
    }

    private static void switchTo(Context context, TaskEntry task) {
        dismiss();
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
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
                    Intent launch = context.getPackageManager()
                            .getLaunchIntentForPackage(task.packageName);
                    if (launch != null) {
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                        context.startActivity(launch);
                        LogGate.log("Launched task fallback: " + task.packageName);
                    }
                } catch (Throwable t) {
                    LogGate.log("Task launch failed for " + task.packageName + ": " + t);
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
