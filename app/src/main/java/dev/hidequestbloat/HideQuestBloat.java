package dev.hidequestbloat;

import android.app.Application;
import android.content.Context;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Stable LSPosed entry point plus an isolated VrShell transition asset hook. */
public class HideQuestBloat implements IXposedHookLoadPackage {

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null) {
            XposedBridge.log("HideQuestBloat: handleLoadPackage received null param");
            return;
        }

        if (!QuestHooks.isTarget(lpparam.packageName)) return;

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
                            LogGate.setContext(context);
                            LogGate.log("SystemUX Application.attach reached; process="
                                    + lpparam.processName);
                        } catch (Throwable t) {
                            XposedBridge.log("HideQuestBloat: SystemUX logger startup failed: " + t);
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
            XposedBridge.hookAllMethods(Application.class, "attach", new XC_MethodHook() {
                private boolean initialized;

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (initialized) return;
                    initialized = true;
                    try {
                        Context context = (Context) param.args[0];
                        LogGate.setContext(context);
                        LogGate.log("Application.attach reached for " + lpparam.packageName
                                + " process=" + lpparam.processName);
                        boolean animationEnabled = Prefs.vrShellAnimationEnabled(context);
                        boolean snowflakesDisabled = Prefs.vrShellSnowflakesDisabled(context);
                        boolean topCloudsDisabled = Prefs.vrShellTopCloudsDisabled(context);
                        boolean windDisabled = Prefs.vrShellWindDisabled(context);
                        boolean pulseDisabled = Prefs.vrShellPulseDisabled(context);
                        int pulseTint = Prefs.vrShellPulseTint(context);
                        LogGate.log("animation=" + animationEnabled
                                + " snowflakes_disabled=" + snowflakesDisabled
                                + " top_clouds_disabled=" + topCloudsDisabled
                                + " wind_disabled=" + windDisabled
                                + " pulse_disabled=" + pulseDisabled
                                + " pulse_tint=" + pulseTint);
                        if (animationEnabled || snowflakesDisabled
                                || topCloudsDisabled || windDisabled || pulseDisabled
                                || pulseTint != 0) {
                            LogGate.log("calling VrshellPathway.install");
                            VrshellPathway.install(context);
                        } else {
                            LogGate.log("VrShell FBCLAY patch skipped: animation and all effects are stock");
                        }
                    } catch (Throwable t) {
                        XposedBridge.log("HideQuestBloat: transition hook startup failed: " + t);
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log("HideQuestBloat: could not attach VrShell transition hook: " + t);
        }
    }
}
