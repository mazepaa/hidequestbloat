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

        // Keep all existing stable System UX / VrShell hooks independent from the
        // optional native FBCLAY replacement. A failure in the transition hook must
        // never disable the rest of the module.
        try {
            QuestHooks.install(lpparam);
        } catch (Throwable t) {
            XposedBridge.log("HideQuestBloat: QuestHooks.install failed for "
                    + lpparam.packageName + ": " + t);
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
                        // Only secondary environment effects are configurable.
                        boolean pathwayEnabled = false;
                        // Keep both primary sky layers stock; only secondary effects are configurable.
                        boolean exitSkyEnabled = false;
                        boolean homeSkyEffectsEnabled = false;
                        boolean windEnabled = Prefs.vrShellWindEnabled(context);
                        boolean snowEnabled = Prefs.vrShellSnowEnabled(context);
                        boolean pulseEnabled = Prefs.vrShellPulseEnabled(context);
                        LogGate.log("pathway=" + pathwayEnabled
                                + " exit_sky=" + exitSkyEnabled
                                + " home_sky_effects=" + homeSkyEffectsEnabled
                                + " wind=" + windEnabled + " snow=" + snowEnabled
                                + " pulse=" + pulseEnabled);
                        if (pathwayEnabled || windEnabled || snowEnabled || pulseEnabled) {
                            LogGate.log("calling VrshellPathway.install");
                            VrshellPathway.install(context);
                        } else {
                            LogGate.log("VrShell asset patch skipped: all scene and transition features disabled");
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
