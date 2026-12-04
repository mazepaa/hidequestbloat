package dev.hidequestbloat;

import android.app.Application;
import android.content.Context;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** LSPosed entry point for the stable Quest hooks and read-only transition tracing. */
public class HideQuestBloat implements IXposedHookLoadPackage {
    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || !QuestHooks.isTarget(lpparam.packageName)) return;

        QuestHooks.install(lpparam);
        if (!"com.oculus.vrshell".equals(lpparam.packageName)) return;

        // Seed the diagnostic gate after VrShell's Application is attached.
        try {
            XposedBridge.hookAllMethods(Application.class, "attach", new XC_MethodHook() {
                private boolean initialized;
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (initialized) return;
                    initialized = true;
                    try {
                        LogGate.setContext((Context) param.args[0]);
                    } catch (Throwable t) {
                        XposedBridge.log("HideQuestBloat: could not initialize transition diagnostics: " + t);
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log("HideQuestBloat: Application.attach diagnostic hook failed: " + t);
        }

        // These hooks only observe the existing Java path. They do not alter arguments,
        // return values, assets, native imports, process state, or restart behavior.
        TransitionProbe.install(lpparam);
    }
}
