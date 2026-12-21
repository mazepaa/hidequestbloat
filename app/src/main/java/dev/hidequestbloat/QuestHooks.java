package dev.hidequestbloat;

import android.app.Activity;
import android.app.Instrumentation;
import android.view.View;
import android.view.ViewTreeObserver;

import java.util.Collections;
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
    private static final int TAG_LAYOUT_WATCHER = 0x7ffa0203;
    private static final Set<String> INSTALLED_PACKAGES =
            Collections.synchronizedSet(new HashSet<String>());

    private QuestHooks() {}

    static boolean isTarget(String packageName) {
        return PKG_SYSTEMUX.equals(packageName) || PKG_VRSHELL.equals(packageName);
    }

    /** Installs the lifecycle observer once for each target process. */
    public static void install(final XC_LoadPackage.LoadPackageParam lpparam) {
        final String packageName = lpparam.packageName;
        XposedBridge.log(TAG + ": install package=" + packageName
                + " process=" + lpparam.processName);
        synchronized (QuestHooks.class) {
            if (!INSTALLED_PACKAGES.add(packageName)) {
                XposedBridge.log(TAG + ": hooks already installed for " + packageName);
                return;
            }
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
            LogGate.log(TAG + ": instrumentation hooks="
                    + (hooks == null ? 0 : hooks.size()) + " for " + packageName);
        } catch (Throwable t) {
            LogGate.log(TAG + ": instrumentation hook failed for " + packageName + ": " + t);
        }

        // Activity.onResume is retained as a compatibility fallback.
        try {
            Set<XC_MethodHook.Unhook> hooks =
                    XposedBridge.hookAllMethods(Activity.class, "onResume", resumeHook);
            LogGate.log(TAG + ": activity hooks=" + (hooks == null ? 0 : hooks.size())
                    + " for " + packageName);
        } catch (Throwable t) {
            LogGate.log(TAG + ": activity hook failed for " + packageName + ": " + t);
        }

        if (PKG_SYSTEMUX.equals(packageName)) {
            DockLibraryHook.install(lpparam);
            PauseCardHook.install(lpparam.classLoader);
        }
    }

    private static void onResume(XC_MethodHook.MethodHookParam param, String packageName) {
        try {
            Activity activity = activityOf(param);
            if (activity == null || activity.getWindow() == null
                    || !packageName.equals(activity.getPackageName())) return;

            final View decor = activity.getWindow().getDecorView();
            if (decor == null) return;
            decor.post(() -> {
                try {
                    apply(decor, packageName);
                } catch (Throwable t) {
                    LogGate.log(TAG + ": apply failed: " + t);
                }
            });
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

    private static void apply(View decor, String packageName) {
        android.content.Context context = decor.getContext();

        if (Prefs.hideProfile(context)) ProfileHook.apply(decor, packageName);
        if (Prefs.hideCallBar(context)) CallBarHook.apply(decor, packageName);
        if (Prefs.libraryRemap(context)) DockLibraryHook.apply(decor, packageName);

        NotificationHook.apply(decor, packageName,
                Prefs.hideNotifications(context), Prefs.hideNotificationBadge(context));
        if (Prefs.hidePassthrough(context)) PassthroughHook.apply(decor, packageName);
        if (Prefs.batteryPercent(context) || Prefs.hideBatteryIcon(context)) {
            BatteryPercentHook.apply(decor, packageName);
        }

        if (needsLayoutUpdates(context)) watchLayout(decor);
    }

    private static boolean needsLayoutUpdates(android.content.Context context) {
        return Prefs.hideProfile(context)
                || Prefs.hideCallBar(context)
                || Prefs.libraryRemap(context)
                || Prefs.hideNotifications(context)
                || Prefs.hideNotificationBadge(context)
                || Prefs.hidePassthrough(context)
                || Prefs.batteryPercent(context)
                || Prefs.hideBatteryIcon(context);
    }

    /** Reapplies enabled features when Horizon recreates dock views during layout. */
    private static void watchLayout(final View decor) {
        if (decor.getTag(TAG_LAYOUT_WATCHER) != null) return;
        decor.setTag(TAG_LAYOUT_WATCHER, Boolean.TRUE);
        try {
            decor.getViewTreeObserver().addOnGlobalLayoutListener(
                    new ViewTreeObserver.OnGlobalLayoutListener() {
                        @Override
                        public void onGlobalLayout() {
                            try {
                                apply(decor, decor.getContext().getPackageName());
                            } catch (Throwable t) {
                                LogGate.log(TAG + ": layout pass failed: " + t);
                            }
                        }
                    });
        } catch (Throwable t) {
            LogGate.log(TAG + ": layout listener failed: " + t);
        }
    }
}
