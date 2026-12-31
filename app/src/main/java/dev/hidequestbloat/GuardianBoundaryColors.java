package dev.hidequestbloat;

import android.content.Context;

import de.robv.android.xposed.XposedBridge;

/** Applies the configured Guardian boundary colours inside the Guardian service process. */
final class GuardianBoundaryColors {
    private static final String TAG = "HideQuestBloat/Guardian";
    private static volatile boolean loaded;
    private static volatile boolean installed;
    private static volatile Context appContext;

    private GuardianBoundaryColors() {}

    /** Called once from Application startup in com.oculus.guardian. */
    static synchronized void install(Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        appContext = app == null ? context : app;
        if (installed) return;
        try {
            if (!loaded) {
                System.loadLibrary("vrshell_pathway");
                loaded = true;
            }
            installed = true;
            sync();
            XposedBridge.log(TAG + ": installed; roomscale="
                    + Prefs.guardianRoomscaleColorEnabled(appContext) + "#"
                    + Integer.toHexString(Prefs.guardianRoomscaleColor(appContext))
                    + " stationary=" + Prefs.guardianStationaryColorEnabled(appContext) + "#"
                    + Integer.toHexString(Prefs.guardianStationaryColor(appContext)));
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": native install failed: " + t);
        }
    }

    /** Called by Prefs' Settings.System observer in the Guardian process. */
    static void onSettingsChanged(Context context) {
        if (!installed) return;
        if (context != null) {
            Context app = context.getApplicationContext();
            appContext = app == null ? context : app;
        }
        sync();
    }

    private static void sync() {
        Context context = appContext;
        if (context == null) return;
        try {
            nativeSet(
                    Prefs.guardianRoomscaleColorEnabled(context) ? 1 : 0,
                    Prefs.guardianRoomscaleColor(context),
                    Prefs.guardianStationaryColorEnabled(context) ? 1 : 0,
                    Prefs.guardianStationaryColor(context));
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": native update failed: " + t);
        }
    }

    private static native void nativeSet(int roomscaleEnabled, int roomscaleColor,
            int stationaryEnabled, int stationaryColor);
}
