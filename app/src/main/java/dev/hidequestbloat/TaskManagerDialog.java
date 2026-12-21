package dev.hidequestbloat;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.BroadcastReceiver;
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
import java.util.List;
import java.util.Locale;

/**
 * In-SystemUX task switcher opened by double-tapping the Library dock button.
 *
 * Prefers ActivityManager's live task list and uses only foreground/visible/perceptible/service
 * processes as a fallback when Horizon denies task enumeration. Rust owns package exclusion,
 * grouping and duplicate task-ID policy. The close action requests a background-process kill
 * and removes the Recents task.
 */
final class TaskManagerDialog {
    private TaskManagerDialog() {}

    private static native int[] nativeGroupTaskCandidates(String[] packageNames, int[] taskIds);

    private static final class TaskGroup {
        final String packageName;
        final List<Integer> taskIds = new ArrayList<>();
        TaskGroup(String packageName) { this.packageName = packageName; }
    }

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
                        final Context systemContext = view.getContext();
                        closeApp.setEnabled(false);
                        feedback.setText(ruFinal ? "Запрашиваю закрытие…" : "Requesting close…");
                        feedback.setVisibility(View.VISIBLE);
                        Intent request = new Intent(RootTaskActionReceiver.ACTION_CLOSE)
                                .setPackage(RootTaskActionReceiver.PACKAGE_NAME)
                                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                                .putExtra(RootTaskActionReceiver.EXTRA_PACKAGE, task.packageName)
                                .putExtra(RootTaskActionReceiver.EXTRA_TASK_IDS, toTaskIdArray(task.taskIds));
                        final Handler resultHandler = new Handler(Looper.getMainLooper());
                        final boolean[] completed = {false};
                        final Runnable resultTimeout = new Runnable() {
                            @Override public void run() {
                                if (completed[0]) return;
                                completed[0] = true;
                                closeApp.setEnabled(true);
                                feedback.setText(ruFinal
                                        ? "Нет ответа от системного сервиса (таймаут)"
                                        : "No response from System UX (timeout)");
                                feedback.setVisibility(View.VISIBLE);
                                LogGate.log("Root close request timed out for " + task.packageName);
                            }
                        };
                        try {
                            android.app.BroadcastOptions options =
                                    android.app.BroadcastOptions.makeBasic();
                            options.setShareIdentityEnabled(true);
                            resultHandler.postDelayed(resultTimeout, 10000L);
                            systemContext.sendOrderedBroadcast(request, null, options.toBundle(),
                                    new BroadcastReceiver() {
                                        @Override public void onReceive(Context resultContext, Intent resultIntent) {
                                            if (completed[0]) return;
                                            completed[0] = true;
                                            resultHandler.removeCallbacks(resultTimeout);
                                            if (getResultCode() == Activity.RESULT_OK) {
                                                feedback.setVisibility(View.GONE);
                                                rows.removeView(item);
                                                remaining[0]--;
                                                setTitle(title, ruFinal, remaining[0]);
                                                if (remaining[0] <= 0) {
                                                    rows.addView(emptyText(resultContext, ruFinal
                                                            ? "Нет запущенных пользовательских приложений"
                                                            : "No running user apps"));
                                                }
                                            } else {
                                                closeApp.setEnabled(true);
                                                String reason = getResultData();
                                                if (reason == null || reason.length() == 0) {
                                                    reason = ruFinal ? "Не удалось закрыть приложение"
                                                            : "Could not close app";
                                                }
                                                feedback.setText((ruFinal ? "Ошибка: " : "Error: ") + reason);
                                                feedback.setVisibility(View.VISIBLE);
                                            }
                                        }
                                    }, new Handler(Looper.getMainLooper()),
                                    Activity.RESULT_CANCELED, null, null);
                        } catch (Throwable t) {
                            completed[0] = true;
                            resultHandler.removeCallbacks(resultTimeout);
                            closeApp.setEnabled(true);
                            feedback.setText((ruFinal ? "Ошибка: " : "Error: ")
                                    + t.getClass().getSimpleName());
                            feedback.setVisibility(View.VISIBLE);
                            LogGate.log("Root close request dispatch failed for "
                                    + task.packageName + ": " + t);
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

    private static int[] toTaskIdArray(List<Integer> taskIds) {
        if (taskIds == null || taskIds.isEmpty()) return new int[0];
        int[] result = new int[taskIds.size()];
        for (int i = 0; i < taskIds.size(); i++) {
            Integer id = taskIds.get(i);
            result[i] = id == null ? -1 : id;
        }
        return result;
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

    /**
     * Android supplies the live task/process records; Rust owns package exclusion,
     * stable grouping and duplicate task-ID policy. This keeps framework access here
     * while keeping the task-selection rules in the native core.
     */
    private static List<TaskEntry> collectTasks(ActivityManager manager, PackageManager pm) {
        if (manager == null) return new ArrayList<>();
        List<String> packages = new ArrayList<>();
        List<Integer> ids = new ArrayList<>();
        try {
            List<ActivityManager.RunningTaskInfo> running = manager.getRunningTasks(100);
            LogGate.log("getRunningTasks returned " + (running == null ? "null" : running.size()));
            if (running != null) {
                for (ActivityManager.RunningTaskInfo task : running) {
                    if (task == null || task.id < 0 || task.numActivities <= 0 || !task.isRunning)
                        continue;
                    ComponentName component = task.topActivity != null
                            ? task.topActivity : task.baseActivity;
                    if (component == null) continue;
                    packages.add(component.getPackageName());
                    ids.add(task.id);
                }
            }
        } catch (Throwable t) {
            LogGate.log("getRunningTasks failed: " + t);
        }

        List<TaskGroup> groups = groupTaskCandidates(packages, ids);
        if (groups.isEmpty()) {
            // Horizon may deny task enumeration. Only foreground/visible/perceptible/service
            // processes are considered; cached processes are deliberately excluded.
            packages.clear();
            ids.clear();
            try {
                List<ActivityManager.RunningAppProcessInfo> processes =
                        manager.getRunningAppProcesses();
                if (processes != null) {
                    for (ActivityManager.RunningAppProcessInfo process : processes) {
                        if (process == null || process.pkgList == null
                                || process.importance
                                > ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE)
                            continue;
                        for (String pkg : process.pkgList) {
                            packages.add(pkg);
                            ids.add(-1);
                        }
                    }
                }
                groups = groupTaskCandidates(packages, ids);
                LogGate.log("Rust process fallback produced " + groups.size() + " packages");
            } catch (Throwable t) {
                LogGate.log("getRunningAppProcesses fallback failed: " + t);
            }
        }

        List<TaskEntry> result = new ArrayList<>();
        for (TaskGroup group : groups) {
            String pkg = group.packageName;
            try {
                // Do not filter FLAG_SYSTEM: Quest's user-facing Library apps are often system apps.
                if (pm.getLaunchIntentForPackage(pkg) == null) continue;
                ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                TaskEntry entry = new TaskEntry(pkg,
                        String.valueOf(pm.getApplicationLabel(info)), pm.getApplicationIcon(info));
                entry.taskIds.addAll(group.taskIds);
                result.add(entry);
            } catch (Throwable ignored) {
                // Package disappeared or is not visible to PackageManager.
            }
        }
        LogGate.log("Task switcher collected " + result.size()
                + " active apps (Rust grouped; task-list-first)");
        return result;
    }

    private static List<TaskGroup> groupTaskCandidates(List<String> packages, List<Integer> taskIds) {
        if (packages == null || taskIds == null || packages.size() != taskIds.size())
            return new ArrayList<>();
        String[] packageArray = packages.toArray(new String[0]);
        int[] idArray = new int[taskIds.size()];
        for (int i = 0; i < taskIds.size(); i++) {
            Integer id = taskIds.get(i);
            idArray[i] = id == null ? -1 : id;
        }
        final int[] plan;
        try {
            plan = nativeGroupTaskCandidates(packageArray, idArray);
        } catch (Throwable t) {
            LogGate.log("Rust task grouping failed: " + t);
            return new ArrayList<>();
        }
        if (plan == null || plan.length != packageArray.length + 1 || plan[0] < 0
                || plan[0] > packageArray.length) {
            LogGate.log("Rust task grouping returned invalid plan");
            return new ArrayList<>();
        }

        List<TaskGroup> groups = new ArrayList<>(plan[0]);
        for (int i = 0; i < plan[0]; i++) groups.add(null);
        for (int i = 0; i < packageArray.length; i++) {
            int groupIndex = plan[i + 1];
            if (groupIndex < 0 || groupIndex >= groups.size()) continue;
            TaskGroup group = groups.get(groupIndex);
            if (group == null) {
                group = new TaskGroup(packageArray[i]);
                groups.set(groupIndex, group);
            }
            if (idArray[i] >= 0 && !group.taskIds.contains(idArray[i]))
                group.taskIds.add(idArray[i]);
        }
        List<TaskGroup> compact = new ArrayList<>();
        for (TaskGroup group : groups) if (group != null) compact.add(group);
        return compact;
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
                final ActivityManager manager =
                        (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
                boolean requested = false;
                if (manager != null) {
                    for (Integer taskId : task.taskIds) {
                        if (taskId == null || taskId < 0) continue;
                        try {
                            manager.moveTaskToFront(taskId, 0);
                            requested = true;
                            LogGate.log("Requested task to front: " + task.packageName
                                    + " id=" + taskId);
                            break;
                        } catch (Throwable t) {
                            LogGate.log("moveTaskToFront failed for " + task.packageName
                                    + " id=" + taskId + ": " + t);
                        }
                    }
                }
                if (!requested) {
                    launchTaskFallback(context, task);
                    return;
                }

                // moveTaskToFront() returns void and can be accepted without actually
                // foregrounding a VR panel. Verify the top task before considering it done.
                new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                    @Override public void run() {
                        boolean inFront = false;
                        try {
                            if (manager != null) {
                                List<ActivityManager.RunningTaskInfo> top = manager.getRunningTasks(5);
                                if (top != null && !top.isEmpty()) {
                                    ComponentName component = top.get(0).topActivity != null
                                            ? top.get(0).topActivity : top.get(0).baseActivity;
                                    inFront = component != null
                                            && task.packageName.equals(component.getPackageName());
                                }
                            }
                        } catch (Throwable t) {
                            LogGate.log("Could not verify foreground task "
                                    + task.packageName + ": " + t);
                        }
                        if (inFront) {
                            LogGate.log("Task is foreground: " + task.packageName);
                        } else {
                            LogGate.log("Task did not become foreground; using launch fallback: "
                                    + task.packageName);
                            launchTaskFallback(context, task);
                        }
                    }
                }, 650L);
            }
        }, 120L);
    }

    private static void launchTaskFallback(Context context, TaskEntry task) {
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
            LogGate.log("Task fallback launch failed for " + task.packageName + ": " + t);
        }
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