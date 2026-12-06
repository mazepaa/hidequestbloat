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
                        boolean pathwayEnabled = Prefs.vrShellPathwayEnabled(context);
                        boolean snowflakesEnabled = Prefs.snowflakesEnabled(context);
                        boolean windBandsEnabled = Prefs.windBandsEnabled(context);
                        boolean cloudsEnabled = Prefs.cloudsEnabled(context);
                        boolean pulseEnabled = Prefs.vrShellPulseEnabled(context);
                        int pulseColor = Prefs.vrShellPulseColor(context);
                        boolean pulsePatchNeeded = !pulseEnabled
                                || pulseColor != Prefs.DEFAULT_PULSE_COLOR;
                        LogGate.log("pathway=" + pathwayEnabled + " snowflakes=" + snowflakesEnabled
                                + " wind_bands=" + windBandsEnabled + " clouds=" + cloudsEnabled
                                + " pulse_enabled=" + pulseEnabled
                                + " pulse_patch=" + pulsePatchNeeded);
                        if (pathwayEnabled || !snowflakesEnabled || !windBandsEnabled
                                || !cloudsEnabled || pulsePatchNeeded) {
                            LogGate.log("calling VrshellPathway.install");
                            VrshellPathway.install(context);
                        } else {
                            LogGate.log("VrShell asset patch skipped: all features are stock or disabled");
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
