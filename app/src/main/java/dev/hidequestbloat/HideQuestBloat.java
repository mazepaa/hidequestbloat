package dev.hidequestbloat;

import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** LSPosed entry point and process-start lifecycle integration for Quest system apps. */
public class HideQuestBloat implements IXposedHookLoadPackage {

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null) {
            XposedBridge.log("HideQuestBloat: handleLoadPackage received null param");
            return;
        }

        final String packageName = lpparam.packageName;
        final String processName = lpparam.processName;
        XposedBridge.log("HideQuestBloat: MODULE_LOAD_PACKAGE_RECEIVED package="
                + packageName + " process=" + processName);

        final String target = QuestHooks.targetPackage(packageName, processName);
        if (target == null) return;

        XposedBridge.log("HideQuestBloat: " + target.toUpperCase(java.util.Locale.ROOT)
                + "_LOAD_PACKAGE entered; process=" + processName
                + "; classLoader=" + lpparam.classLoader);

        try {
            QuestHooks.install(lpparam, target);
            XposedBridge.log("HideQuestBloat: " + target.toUpperCase(java.util.Locale.ROOT)
                    + "_QUEST_HOOKS_INSTALL returned");
        } catch (Throwable t) {
            XposedBridge.log("HideQuestBloat: QuestHooks.install failed for "
                    + target + ": " + android.util.Log.getStackTraceString(t));
        }

        installApplicationStartupHook(lpparam, target);
    }

    /**
     * Instrumentation.callApplicationOnCreate is the framework's single dispatch point
     * after Application.attach has supplied the base Context and before Activities start.
     * Hooking this one boundary avoids relying on app overrides calling super.onCreate().
     */
    private static void installApplicationStartupHook(
            final XC_LoadPackage.LoadPackageParam lpparam, final String targetPackage) {
        try {
            java.util.Set<XC_MethodHook.Unhook> hooks = XposedBridge.hookAllMethods(
                    Instrumentation.class, "callApplicationOnCreate", new XC_MethodHook() {
                private boolean initialized;

                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length == 0
                            || !(param.args[0] instanceof Application)) return;
                    Application application = (Application) param.args[0];
                    if (!targetPackage.equals(application.getPackageName())) return;
                    Context context = application.getApplicationContext();
                    if (context == null) context = application;
                    LogGate.setContext(context);
                    if ("com.oculus.systemux".equals(targetPackage)) {
                        DockLibraryHook.setApplicationContext(context);
                    } else if ("com.oculus.vrshell".equals(targetPackage)) {
                        boolean animation = Prefs.vrShellAnimationEnabled(context);
                        boolean snowflakes = Prefs.vrShellSnowflakesDisabled(context);
                        boolean clouds = Prefs.vrShellTopCloudsDisabled(context);
                        boolean wind = Prefs.vrShellWindDisabled(context);
                        if (animation || snowflakes || clouds || wind) {
                            VrshellPathway.install(context);
                        }
                    }
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (initialized || param.args == null || param.args.length == 0
                            || !(param.args[0] instanceof Application)) return;
                    Application application = (Application) param.args[0];
                    if (!targetPackage.equals(application.getPackageName())) return;
                    initialized = true;
                    Context context = application.getApplicationContext();
                    if (context == null) context = application;
                    try {
                        if ("com.oculus.systemux".equals(targetPackage)) {
                            XposedBridge.log("HideQuestBloat: SYSTEMUX_APPLICATION_STARTUP "
                                    + "process=" + lpparam.processName);
                            LogGate.log("SystemUX Application startup reached; process="
                                    + lpparam.processName);
                        } else if ("com.oculus.vrshell".equals(targetPackage)) {
                            XposedBridge.log("HideQuestBloat: VRSHELL_APPLICATION_STARTUP "
                                    + "process=" + lpparam.processName);
                            LogGate.log("VrShell Application startup reached; process="
                                    + lpparam.processName);
                            boolean animation = Prefs.vrShellAnimationEnabled(context);
                            boolean snowflakes = Prefs.vrShellSnowflakesDisabled(context);
                            boolean clouds = Prefs.vrShellTopCloudsDisabled(context);
                            boolean wind = Prefs.vrShellWindDisabled(context);
                            LogGate.log("transition settings animation=" + animation
                                    + " snowflakes_disabled=" + snowflakes
                                    + " top_clouds_disabled=" + clouds
                                    + " wind_disabled=" + wind);
                            if (animation || snowflakes || clouds || wind) {
                                VrshellPathway.install(context);
                            } else {
                                XposedBridge.log("HideQuestBloat: VrShell transition hook skipped; "
                                        + "all transition options are stock");
                            }
                        }
                    } catch (Throwable t) {
                        XposedBridge.log("HideQuestBloat: application startup initialization failed "
                                + "for " + targetPackage + ": "
                                + android.util.Log.getStackTraceString(t));
                    }
                }
            });
            XposedBridge.log("HideQuestBloat: " + targetPackage.toUpperCase(java.util.Locale.ROOT)
                    + "_APPLICATION_STARTUP_HOOKS=" + (hooks == null ? 0 : hooks.size()));
        } catch (Throwable t) {
            XposedBridge.log("HideQuestBloat: could not install Application startup hook for "
                    + targetPackage + ": " + android.util.Log.getStackTraceString(t));
        }
    }
}
