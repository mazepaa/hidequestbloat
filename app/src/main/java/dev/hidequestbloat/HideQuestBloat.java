package dev.hidequestbloat;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** LSPosed entry point: installs the Quest hooks only in the two Horizon OS packages. */
public class HideQuestBloat implements IXposedHookLoadPackage {

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null) return;
        if (!QuestHooks.isTarget(lpparam.packageName)) return;
        String process = lpparam.processName == null ? "(unknown)" : lpparam.processName;
        XposedBridge.log("HideQuestBloat: ENTRY package=" + lpparam.packageName
                + " process=" + process);
        // Start the VrShell asset hook before unrelated UI hooks can fail.
        if ("com.oculus.vrshell".equals(lpparam.packageName)) {
            try {
                VrshellPathway.install();
                XposedBridge.log("HideQuestBloat: VrShell pathway install() returned");
            } catch (Throwable t) {
                XposedBridge.log("HideQuestBloat: VrShell pathway entry failed: " + t);
            }
        }
        QuestHooks.install(lpparam);
        // Pause destination surface hook clears only the card background drawable.
    }
}
