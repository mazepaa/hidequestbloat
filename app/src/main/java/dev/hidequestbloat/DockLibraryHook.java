package dev.hidequestbloat;

import android.view.View;

import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Owns the complete System UX Dock + Library feature boundary.
 *
 * The Dock and Library share the same native container and lifecycle. Pin filtering,
 * recent-app updates, adaptive width, Library remapping and Library gesture handling
 * are therefore installed and reapplied as one coordinated feature.
 *
 * Implementation is being migrated here incrementally from the legacy hook host;
 * callers must use this class rather than installing Dock or Library pieces separately.
 */
final class DockLibraryHook {
    private DockLibraryHook() {}

    static void install(XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || !"com.oculus.systemux".equals(lpparam.packageName)) return;
        try {
            QuestHooks.installDockLibraryFeature(lpparam);
            LogGate.log("DockLibraryHook installed as one coordinated feature");
        } catch (Throwable t) {
            LogGate.log("DockLibraryHook installation failed: " + t);
        }
    }

    static void apply(View decor, String packageName) {
        if (decor == null || !"com.oculus.systemux".equals(packageName)) return;
        try {
            QuestHooks.applyDockLibraryFeature(decor, packageName);
        } catch (Throwable t) {
            LogGate.log("DockLibraryHook apply failed: " + t);
        }
    }
}
