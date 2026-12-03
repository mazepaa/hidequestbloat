package dev.hidequestbloat;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** LSPosed entry point: installs the Quest hooks only in the two Horizon OS packages. */
public class HideQuestBloat implements IXposedHookLoadPackage {

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null) return;
        if (!QuestHooks.isTarget(lpparam.packageName)) return;
        QuestHooks.install(lpparam);
        // Pause destination surface hook clears only the card background drawable.
        // The broad activity-tree Diag hook is intentionally not installed.
    }
}
