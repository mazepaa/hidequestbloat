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

        // Log every callback before filtering. The module's scope is intentionally limited
        // to this app plus SystemUX and VrShell, so this gives us a definitive record of
        // which scoped processes LSPosed actually dispatches to.
        XposedBridge.log("HideQuestBloat: handleLoadPackage package="
                + lpparam.packageName + " process=" + lpparam.processName);

        if ("com.meta.environment.prod.nuxd".equals(lpparam.packageName)) {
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
                            LogGate.log("NUX-D Application.attach reached; process=" + lpparam.processName);
                            if (Prefs.homeSkyEffectsEnabled(context)) {
                                VrshellPathway.installNuxd(context);
                            } else {
                                LogGate.log("NUX-D home sky patch disabled by setting");
                            }
                        } catch (Throwable t) {
                            XposedBridge.log("HideQuestBloat: NUX-D startup failed: " + t);
                        }
                    }
                });
                XposedBridge.log("HideQuestBloat: registered NUX-D Application.attach hook");
            } catch (Throwable t) {
                XposedBridge.log("HideQuestBloat: could not register NUX-D attach hook: " + t);
            }
            return;
        }

        if (!QuestHooks.isTarget(lpparam.packageName)) {
            XposedBridge.log("HideQuestBloat: ignored package=" + lpparam.packageName);
            return;
        }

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
                        boolean skyWispsEnabled = Prefs.vrShellSkyWispsEnabled(context);
                        boolean homeSkyEffectsEnabled = Prefs.homeSkyEffectsEnabled(context);
                        LogGate.log("pathway=" + pathwayEnabled + " sky_wisps=" + skyWispsEnabled
                                + " home_sky_effects=" + homeSkyEffectsEnabled);
                        if (pathwayEnabled || skyWispsEnabled || homeSkyEffectsEnabled) {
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
            XposedBridge.log("HideQuestBloat: registered Application.attach hook for "
                    + lpparam.packageName);
        } catch (Throwable t) {
            XposedBridge.log("HideQuestBloat: could not attach VrShell transition hook: " + t);
        }
    }
}
