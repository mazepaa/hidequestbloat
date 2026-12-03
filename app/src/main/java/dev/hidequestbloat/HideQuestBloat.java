package dev.hidequestbloat;

import android.app.Application;
import android.content.Context;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * LSPosed entry point. Hooks are installed only after Application.attach provides a Context,
 * and only when the global switch plus the package-specific switch are explicitly enabled.
 * Missing, unreadable or unset settings always fail closed.
 */
public class HideQuestBloat implements IXposedHookLoadPackage {

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || !QuestHooks.isTarget(lpparam.packageName)) return;

        try {
            XposedBridge.hookAllMethods(Application.class, "attach", new XC_MethodHook() {
                private boolean initialized;

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (initialized) return;
                    initialized = true;

                    try {
                        Context context = (Context) param.args[0];
                        String pkg = lpparam.packageName;
                        boolean enabled = "com.oculus.systemux".equals(pkg)
                                ? Prefs.systemUxEnabled(context)
                                : Prefs.vrShellEnabled(context);

                        XposedBridge.log("HideQuestBloat: safety gate package=" + pkg
                                + " enabled=" + enabled);

                        if (!enabled) return;

                        if ("com.oculus.vrshell".equals(pkg)
                                && Prefs.vrShellPathwayEnabled(context)) {
                            VrshellPathway.install(context);
                        }

                        QuestHooks.install(lpparam);
                    } catch (Throwable t) {
                        XposedBridge.log("HideQuestBloat: guarded attach failed: " + t);
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log("HideQuestBloat: could not install safety gate: " + t);
        }
    }
}
