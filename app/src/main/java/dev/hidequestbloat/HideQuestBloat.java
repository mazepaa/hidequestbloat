package dev.hidequestbloat;

import android.app.Application;
import android.content.Context;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Stable LSPosed entry point plus an isolated VrShell transition asset hook.
 * The native transition path is optional and cannot gate or disable the stable hooks.
 */
public class HideQuestBloat implements IXposedHookLoadPackage {

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || !QuestHooks.isTarget(lpparam.packageName)) return;

        // Keep all existing stable System UX / VrShell hooks independent from the
        // optional native FBCLAY replacement. A failure in the transition hook must
        // never disable the rest of the module.
        QuestHooks.install(lpparam);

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
                        if (Prefs.vrShellPathwayEnabled(context)) {
                            VrshellPathway.install(context);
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
