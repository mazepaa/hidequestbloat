package dev.hidequestbloat;

import android.content.Intent;
import android.content.res.AssetManager;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Read-only trace of the VrShell Travel Pathway Java/native boundary.
 * No arguments or return values are changed.
 */
final class TransitionProbe {
    private static final String TAG = "HideQuestBloat/TransitionProbe";
    private static final String VRSHELL = "com.oculus.vrshell";
    private static boolean installed;

    private TransitionProbe() {}

    static synchronized void install(XC_LoadPackage.LoadPackageParam lpparam) {
        if (installed) return;
        installed = true;
        ClassLoader cl = lpparam.classLoader;

        hookReceiver(cl);
        hookPathwayCommand(cl);
        hookAssetManagerBridge(cl);
    }

    private static void hookReceiver(ClassLoader cl) {
        try {
            Class<?> receiver = Class.forName(
                    "com.oculus.vrshell.TravelPathwayBroadcastReceiver", false, cl);
            XposedBridge.hookAllMethods(receiver, "onReceive", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        if (param.args == null || param.args.length < 2
                                || !(param.args[1] instanceof Intent)) return;
                        Intent intent = (Intent) param.args[1];
                        String action = intent.getAction();
                        if (action == null || (!action.endsWith("SHOW_TRAVEL_PATHWAY")
                                && !action.endsWith("DISMISS_TRAVEL_PATHWAY"))) return;
                        LogGate.log(TAG + ": receiver action=" + action
                                + " worldId_present=" + intent.hasExtra("worldId")
                                + " displayName_present=" + intent.hasExtra("displayName")
                                + " launchId_present=" + intent.hasExtra("launchId"));
                    } catch (Throwable t) {
                        LogGate.log(TAG + ": receiver trace failed: " + t);
                    }
                }
            });
            XposedBridge.log(TAG + ": hooked TravelPathwayBroadcastReceiver.onReceive");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": receiver hook unavailable: " + t);
        }
    }

    private static void hookPathwayCommand(ClassLoader cl) {
        try {
            Class<?> shell = Class.forName("com.oculus.vrshell.ShellApplication", false, cl);
            XposedBridge.hookAllMethods(shell, "A0P", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        if (param.args == null || param.args.length != 4) return;
                        LogGate.log(TAG + ": ShellApplication.A0P"
                                + " arg0_present=" + (param.args[0] != null)
                                + " arg1_present=" + (param.args[1] != null)
                                + " arg2_present=" + (param.args[2] != null)
                                + " show=" + param.args[3]);
                    } catch (Throwable t) {
                        LogGate.log(TAG + ": pathway command trace failed: " + t);
                    }
                }
            });
            XposedBridge.log(TAG + ": hooked ShellApplication.A0P");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": pathway command hook unavailable: " + t);
        }
    }

    private static void hookAssetManagerBridge(ClassLoader cl) {
        try {
            Class<?> helper = Class.forName(
                    "com.oculus.clay.app.AndroidAssetHelper", false, cl);
            XposedBridge.hookAllMethods(helper, "tryGetAssetManagerForPackage",
                    new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (param.args == null || param.args.length < 2
                                || !VRSHELL.equals(param.args[1])) return;
                        Object result = param.getResult();
                        String manager = result instanceof AssetManager
                                ? "AssetManager@" + Integer.toHexString(
                                        System.identityHashCode(result))
                                : (result == null ? "null" : result.getClass().getName());
                        LogGate.log(TAG + ": asset-manager bridge package=" + param.args[1]
                                + " result=" + manager
                                + " thread=" + Thread.currentThread().getName());
                    } catch (Throwable t) {
                        LogGate.log(TAG + ": asset-manager trace failed: " + t);
                    }
                }
            });
            XposedBridge.log(TAG + ": hooked AndroidAssetHelper.tryGetAssetManagerForPackage");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": asset-manager bridge hook unavailable: " + t);
        }
    }
}
