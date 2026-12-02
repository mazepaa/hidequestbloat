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
        // TEMPORARY: capture activity view trees and drawable/background state for diagnostics.
        Diag.install(lpparam.packageName);
    }
}
