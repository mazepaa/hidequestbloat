package dev.hidequestbloat;

import android.app.Activity;
import android.app.Instrumentation;
import android.view.View;
import android.view.ViewTreeObserver;

import java.util.HashSet;
import java.util.Set;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Process lifecycle coordinator. Feature-specific behavior lives in dedicated hook classes.
 */
public final class QuestHooks {
    private static final String TAG = "HideQuestBloat";
    private static final String PKG_SYSTEMUX = "com.oculus.systemux";
    private static final String PKG_VRSHELL = "com.oculus.vrshell";
    private static final String PKG_GUARDIAN = "com.oculus.guardian";
    private static final int TAG_LAYOUT_WATCHER = 0x7ffa0203;
    private static final int TAG_APPLY_PENDING = 0x7ffa0208;
    // Access is already guarded by the class monitor in install().
    private static final Set<String> INSTALLED_PACKAGES = new HashSet<String>();
    private static final Set<String> REPORTED_FEATURES = new HashSet<String>();
    private static boolean settingsSnapshotLogged;

    private QuestHooks() {}

    static String targetPackage(String packageName, String processName) {
        if (PKG_SYSTEMUX.equals(packageName) || PKG_VRSHELL.equals(packageName)
                || PKG_GUARDIAN.equals(packageName)) {
            return packageName;
        }
        if (processName != null) {
            if (processName.equals(PKG_SYSTEMUX) || processName.startsWith(PKG_SYSTEMUX + ":")) {
                return PKG_SYSTEMUX;
            }
            if (processName.equals(PKG_VRSHELL) || processName.startsWith(PKG_VRSHELL + ":")) {
                return PKG_VRSHELL;
            }
            if (processName.equals(PKG_GUARDIAN) || processName.startsWith(PKG_GUARDIAN + ":")) {
                return PKG_GUARDIAN;
            }
            /* existing VrShell branch handled above */ 
            if (false) {
                return PKG_VRSHELL;
            }
        }
        return null;
    }

    /** Installs the lifecycle observer once for each target process. */
    public static void install(final XC_LoadPackage.LoadPackageParam lpparam,
            final String packageName) {
        XposedBridge.log(TAG + ": " + packageName.toUpperCase(java.util.Locale.ROOT)
                + "_HOOKS_BEGIN process=" + lpparam.processName + " classLoader=" + lpparam.classLoader);
        synchronized (QuestHooks.class) {
            if (!INSTALLED_PACKAGES.add(packageName)) {
                XposedBridge.log(TAG + ": hooks already installed for " + packageName);
                return;
            }
        }

        // Guardian is a service process, not a SystemUX-style Activity host.
        // Keep its LSPosed scope active without installing unrelated UI lifecycle hooks.
        if (PKG_GUARDIAN.equals(packageName)) {
            XposedBridge.log(TAG + ": GUARDIAN_TARGET_READY process=" + lpparam.processName);
            return;
        }

        XC_MethodHook resumeHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                onResume(param, packageName);
            }
        };

        // Instrumentation covers activities whose onResume implementation skips super.
        try {
            Set<XC_MethodHook.Unhook> hooks = XposedBridge.hookAllMethods(
                    Instrumentation.class, "callActivityOnResume", resumeHook);
            String marker = TAG + ": " + packageName + " INSTRUMENTATION_HOOKS="
                    + (hooks == null ? 0 : hooks.size());
            XposedBridge.log(marker); LogGate.log(marker);
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": INSTRUMENTATION_HOOK_FAILED package=" + packageName
                    + " error=" + android.util.Log.getStackTraceString(t));
        }

        // Activity.performResume dispatches through Instrumentation.callActivityOnResume,
        // including when an Activity override skips super.onResume(); one hook covers both.

        if (PKG_SYSTEMUX.equals(packageName)) {
            DockLibraryHook.install(lpparam);
            PauseCardHook.install(lpparam.classLoader);
        }
        XposedBridge.log(TAG + ": " + packageName.toUpperCase(java.util.Locale.ROOT)
                + "_HOOKS_INSTALL_COMPLETE");
    }

    private static void onResume(XC_MethodHook.MethodHookParam param, String packageName) {
        try {
            Activity activity = activityOf(param);
            if (activity == null || activity.getWindow() == null
                    || !packageName.equals(activity.getPackageName())) return;

            final View decor = activity.getWindow().getDecorView();
            if (decor == null) return;
            resetLayoutWatch(decor);
            scheduleApply(decor, packageName);
        } catch (Throwable t) {
            LogGate.log(TAG + ": resume hook failed: " + t);
        }
    }

    private static Activity activityOf(XC_MethodHook.MethodHookParam param) {
        if (param.thisObject instanceof Activity) return (Activity) param.thisObject;
        if (param.args != null && param.args.length > 0
                && param.args[0] instanceof Activity) return (Activity) param.args[0];
        return null;
    }

    private static void apply(final View decor, final String packageName) {
        final android.content.Context context = decor.getContext();
        logSettingsSnapshotOnce(context, packageName);
        // VrShell owns its transition settings lifecycle in VrshellPathway. Do not
        // evaluate SystemUX preferences in that process before its native core loads.
        if (!PKG_SYSTEMUX.equals(packageName)) return;
        runFeature("profile", () -> { if (Prefs.hideProfile(context)) ProfileHook.apply(decor, packageName); });
        runFeature("callbar", () -> { if (Prefs.hideCallBar(context)) CallBarHook.apply(decor, packageName); });
        runFeature("dock-layout", () -> DockLibraryHook.applyDockLayout(decor, packageName));
        runFeature("library", () -> { if (Prefs.libraryRemap(context)) DockLibraryHook.apply(decor, packageName); });
        runFeature("notifications", () -> NotificationHook.apply(decor, packageName,
                Prefs.hideNotifications(context), Prefs.hideNotificationBadge(context)));
        runFeature("passthrough", () -> { if (Prefs.hidePassthrough(context)) PassthroughHook.apply(decor, packageName); });
        runFeature("battery", () -> {
            if (Prefs.batteryPercent(context) || Prefs.hideBatteryIcon(context)) BatteryPercentHook.apply(decor, packageName);
        });
        runFeature("layout-observer", () -> { if (needsLayoutUpdates(context)) watchLayout(decor); });
    }

    private static void logSettingsSnapshotOnce(android.content.Context context, String packageName) {
        synchronized (QuestHooks.class) { if (settingsSnapshotLogged) return; settingsSnapshotLogged = true; }
        String snapshot = TAG + ": SYSTEMUX_SETTINGS_SNAPSHOT package=" + packageName
                + " profile=" + Prefs.read(context, Keys.HIDE_PROFILE, 1)
                + " callbar=" + Prefs.read(context, Keys.HIDE_CALLBAR, 1)
                + " library=" + Prefs.read(context, Keys.LIBRARY_REMAP, 1)
                + " battery_percent=" + Prefs.read(context, Keys.BATTERY_PERCENT, 1)
                + " hide_battery_icon=" + Prefs.read(context, Keys.HIDE_BATTERY_ICON, 0)
                + " notifications=" + Prefs.read(context, Keys.HIDE_NOTIFICATIONS, 0)
                + " notification_badge=" + Prefs.read(context, Keys.HIDE_NOTIFICATION_BADGE, 1)
                + " passthrough=" + Prefs.read(context, Keys.HIDE_PASSTHROUGH, 0)
                + " pin_limit=" + Prefs.read(context, Keys.DOCK_PIN_LIMIT, 8)
                + " dock_mode=" + Prefs.read(context, Keys.DOCK_LAYOUT_MODE, 0)
                + " dock_length=" + Prefs.read(context, Keys.DOCK_LENGTH, 0);
        XposedBridge.log(snapshot); LogGate.log(snapshot);
    }

    private static void runFeature(String name, Runnable feature) {
        try {
            feature.run();
            synchronized (REPORTED_FEATURES) {
                if (REPORTED_FEATURES.add(name)) {
                    String marker = TAG + ": SYSTEMUX_FEATURE_FIRST_PASS name=" + name;
                    XposedBridge.log(marker); LogGate.log(marker);
                }
            }
        } catch (Throwable t) {
            String marker = TAG + ": SYSTEMUX_FEATURE_FAILED name=" + name
                    + " error=" + android.util.Log.getStackTraceString(t);
            XposedBridge.log(marker); LogGate.log(marker);
        }
    }
    private static boolean needsLayoutUpdates(android.content.Context context) {
        return Prefs.hideProfile(context)
                || Prefs.hideCallBar(context)
                || Prefs.libraryRemap(context)
                || DockLibraryHook.configuredDockLayoutMode() == 1
                || Prefs.hideNotifications(context)
                || Prefs.hideNotificationBadge(context)
                || Prefs.hidePassthrough(context)
                || Prefs.batteryPercent(context)
                || Prefs.hideBatteryIcon(context);
    }

    /** Coalesce duplicate lifecycle callbacks onto one main-thread apply. */
    private static void scheduleApply(final View decor, final String packageName) {
        if (decor.getTag(TAG_APPLY_PENDING) != null) return;
        decor.setTag(TAG_APPLY_PENDING, Boolean.TRUE);
        decor.post(() -> {
            decor.setTag(TAG_APPLY_PENDING, null);
            try {
                apply(decor, packageName);
            } catch (Throwable t) {
                LogGate.log(TAG + ": apply failed: " + t);
            }
        });
    }

    /** Remove the previous one-shot observer before arming it for the next resume. */
    private static void resetLayoutWatch(View decor) {
        Object previous = decor.getTag(TAG_LAYOUT_WATCHER);
        if (previous instanceof ViewTreeObserver.OnGlobalLayoutListener) {
            ViewTreeObserver observer = decor.getViewTreeObserver();
            if (observer.isAlive()) {
                observer.removeOnGlobalLayoutListener(
                        (ViewTreeObserver.OnGlobalLayoutListener) previous);
            }
        }
        decor.setTag(TAG_LAYOUT_WATCHER, null);
    }

    /** One extra pass after the next layout catches views inflated after onResume. */
    private static void watchLayout(final View decor) {
        if (decor.getTag(TAG_LAYOUT_WATCHER) != null) return;
        final ViewTreeObserver.OnGlobalLayoutListener listener =
                new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() {
                ViewTreeObserver observer = decor.getViewTreeObserver();
                if (observer.isAlive()) observer.removeOnGlobalLayoutListener(this);
                if (decor.getTag(TAG_LAYOUT_WATCHER) == this) {
                    decor.setTag(TAG_LAYOUT_WATCHER, Boolean.TRUE);
                }
                scheduleApply(decor, decor.getContext().getPackageName());
            }
        };
        try {
            decor.setTag(TAG_LAYOUT_WATCHER, listener);
            decor.getViewTreeObserver().addOnGlobalLayoutListener(listener);
        } catch (Throwable t) {
            decor.setTag(TAG_LAYOUT_WATCHER, null);
            LogGate.log(TAG + ": layout listener failed: " + t);
        }
    }
}
