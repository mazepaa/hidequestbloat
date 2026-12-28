package dev.hidequestbloat;

import android.app.Application;
import android.content.Context;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Stable LSPosed entry point plus an isolated VrShell post-decompression hook. */
public class HideQuestBloat implements IXposedHookLoadPackage {

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null) {
            XposedBridge.log("HideQuestBloat: handleLoadPackage received null param");
            return;
        }

        if (!QuestHooks.isTarget(lpparam.packageName)) return;

        if ("com.oculus.vrshell".equals(lpparam.packageName)) {
            XposedBridge.log("HideQuestBloat: VRSHELL_LOAD_PACKAGE entered; process="
                    + lpparam.processName + "; classLoader=" + lpparam.classLoader);
        }
        if ("com.oculus.systemux".equals(lpparam.packageName)) {
            XposedBridge.log("HideQuestBloat: SYSTEMUX_LOAD_PACKAGE entered; process="
                    + lpparam.processName);
        }

        // Keep all existing stable System UX / VrShell hooks independent from the
        // optional native FBCLAY replacement. A failure in the transition hook must
        // never disable the rest of the module.
        try {
            QuestHooks.install(lpparam);
            if ("com.oculus.systemux".equals(lpparam.packageName)) {
                XposedBridge.log("HideQuestBloat: SYSTEMUX_QUEST_HOOKS_INSTALL returned");
            }
        } catch (Throwable t) {
            XposedBridge.log("HideQuestBloat: QuestHooks.install failed for "
                    + lpparam.packageName + ": " + t);
        }

        if ("com.oculus.systemux".equals(lpparam.packageName)) {
            try {
                XposedBridge.hookAllMethods(Application.class, "attach", new XC_MethodHook() {
                    private boolean initialized;

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (initialized) return;
                        initialized = true;
                        try {
                            Context context = (Context) param.args[0];
                            DockLibraryHook.setApplicationContext(context);
                            LogGate.setContext(context);
                            XposedBridge.log("HideQuestBloat: SYSTEMUX_APPLICATION_ATTACH process="
                                    + lpparam.processName);
                            LogGate.log("SystemUX Application.attach reached; process="
                                    + lpparam.processName);
                        } catch (Throwable t) {
                            XposedBridge.log("HideQuestBloat: SYSTEMUX_APPLICATION_ATTACH_FAILED "
                                    + android.util.Log.getStackTraceString(t));
                        }
                    }
                });
            } catch (Throwable t) {
                XposedBridge.log("HideQuestBloat: could not attach SystemUX logger: " + t);
            }
            return;
        }

        if (!"com.oculus.vrshell".equals(lpparam.packageName)) return;

        try {
            XposedBridge.log("HideQuestBloat: VRSHELL_STARTUP_HOOKS_INSTALLING; process="
                    + lpparam.processName);
            XC_MethodHook startupHook = new XC_MethodHook() {
                private boolean initialized;

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (initialized) return;
                    Context context = null;
                    if (param.args != null && param.args.length > 0
                            && param.args[0] instanceof Context) {
                        context = (Context) param.args[0];
                    } else if (param.thisObject instanceof Context) {
                        context = (Context) param.thisObject;
                    }
                    if (context == null) return;
                    initialized = true;
                    try {
                        XposedBridge.log("HideQuestBloat: VRSHELL_APPLICATION_STARTUP reached; process="
                                + lpparam.processName);
                        LogGate.setContext(context);
                        LogGate.log("Application startup reached for " + lpparam.packageName
                                + " process=" + lpparam.processName);
                        boolean animationEnabled = Prefs.vrShellAnimationEnabled(context);
                        boolean snowflakesDisabled = Prefs.vrShellSnowflakesDisabled(context);
                        boolean topCloudsDisabled = Prefs.vrShellTopCloudsDisabled(context);
                        boolean windDisabled = Prefs.vrShellWindDisabled(context);
                        LogGate.log("animation=" + animationEnabled
                                + " snowflakes_disabled=" + snowflakesDisabled
                                + " top_clouds_disabled=" + topCloudsDisabled
                                + " wind_disabled=" + windDisabled);
                        if (animationEnabled || snowflakesDisabled
                                || topCloudsDisabled || windDisabled) {
                            LogGate.log("calling VrshellPathway.install");
                            VrshellPathway.install(context);
                        } else {
                            LogGate.log("VrShell transition hook skipped: animation and all effects are stock");
                        }
                    } catch (Throwable t) {
                        XposedBridge.log("HideQuestBloat: transition hook startup failed: " + t);
                    }
                }
            };
            java.util.Set<XC_MethodHook.Unhook> attachHooks =
                    XposedBridge.hookAllMethods(Application.class, "attach", startupHook);
            // Some Android builds may bypass the expected attach callback; onCreate is
            // a second, still-early lifecycle signal before VrShell activities are started.
            java.util.Set<XC_MethodHook.Unhook> createHooks =
                    XposedBridge.hookAllMethods(Application.class, "onCreate", startupHook);
            XposedBridge.log("HideQuestBloat: VRSHELL_STARTUP_HOOKS_INSTALLED attach="
                    + (attachHooks == null ? 0 : attachHooks.size())
                    + " onCreate=" + (createHooks == null ? 0 : createHooks.size()));
        } catch (Throwable t) {
            XposedBridge.log("HideQuestBloat: could not install VrShell startup hooks: " + t);
        }
    }
}
