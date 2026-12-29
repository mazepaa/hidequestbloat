package dev.hidequestbloat;

import android.content.Context;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XC_MethodHook;

/** Installs the in-process VrShell post-decompression transition hook. */
final class VrshellPathway {
    private static final String TAG = "HideQuestBloat/Pathway";
    private static volatile boolean started;
    private static volatile boolean nativeLibraryLoaded;
    private static volatile String lastFailure = "";
    private static volatile Context applicationContext;
    private static volatile boolean settingsObserverInstalled;
    private static ContentObserver settingsObserver;

    private VrshellPathway() {}

    private static native void nativeSetLogging(boolean enabled);
    private static native void nativeSetTargetColor(int rgb);
    private static native void nativeSetOptions(boolean animationEnabled,
            boolean snowflakesDisabled, boolean topCloudsDisabled, boolean windDisabled);
    private static native boolean nativeStartDirectWatcher();
    private static native void nativeNotifyLibraryLoad();
    private static volatile boolean loaderSignalsInstalled;
    private static volatile boolean nativeWatcherStarted;

    private static void status(String value) {
        String marker = "HQB_PATHWAY " + TAG + ": " + value;
        XposedBridge.log(marker);
        LogGate.log(marker);
    }

    static void updateLogging(boolean enabled) {
        if (!nativeLibraryLoaded) return;
        try {
            nativeSetLogging(enabled);
        } catch (Throwable ignored) {
            // Diagnostics must never destabilize the hooked VrShell process.
        }
    }

    /**
     * Runtime's Java loading wrappers notify the native watcher after
     * System.load/System.loadLibrary completes. An immediate ELF scan covers libraries
     * loaded before LSPosed attached; subsequent discovery is event-driven, without polling.
     */
    private static void installLibraryLoadSignals() {
        if (loaderSignalsInstalled) return;
        XC_MethodHook signal = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                try { nativeNotifyLibraryLoad(); }
                catch (Throwable error) { status("NATIVE_LOAD_SIGNAL_FAILED " + error); }
            }
        };
        int hooked = 0;
        for (String method : new String[]{"loadLibrary0", "load0"}) {
            try {
                java.util.Set<XC_MethodHook.Unhook> hooks =
                        XposedBridge.hookAllMethods(Runtime.class, method, signal);
                if (hooks != null) hooked += hooks.size();
            } catch (Throwable error) {
                LogGate.log(TAG + ": Runtime." + method + " hook unavailable: " + error);
            }
        }
        loaderSignalsInstalled = hooked > 0;
        LogGate.log(TAG + ": Java native-load signals=" + hooked
                + "; adaptive native-loader fallback remains enabled");
    }

    static synchronized void install(Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        applicationContext = app != null ? app : context;
        registerSettingsObserver(applicationContext);
        applySettings(applicationContext);
    }

    /** Settings changes are event-driven; no timer or process restart is required. */
    private static void registerSettingsObserver(Context context) {
        if (settingsObserverInstalled || context == null) return;
        try {
            ContentObserver observer = new ContentObserver(new Handler(Looper.getMainLooper())) {
                @Override public void onChange(boolean selfChange, Uri uri) {
                    Prefs.invalidate();
                    Context current = applicationContext;
                    if (current != null) applySettings(current);
                }
            };
            context.getContentResolver().registerContentObserver(
                    Settings.System.CONTENT_URI, true, observer);
            settingsObserver = observer;
            settingsObserverInstalled = true;
            status("SETTINGS_OBSERVER_READY");
        } catch (Throwable error) {
            status("SETTINGS_OBSERVER_FAILED " + error);
        }
    }

    private static synchronized void applySettings(Context context) {
        if (context == null) return;

        // A raw read is needed only to decide whether loading the native library is worthwhile.
        // The authoritative defaults and normalized values are read from Rust after loading.
        final boolean requestedAnimation =
                Prefs.read(context, Keys.VRSHELL_ANIMATION_ENABLED, 1) == 1;
        final boolean requestedSnowflakes =
                Prefs.read(context, Keys.VRSHELL_SNOWFLAKES_DISABLED, 0) == 1;
        final boolean requestedClouds =
                Prefs.read(context, Keys.VRSHELL_TOP_CLOUDS_DISABLED, 1) == 1;
        final boolean requestedWind =
                Prefs.read(context, Keys.VRSHELL_WIND_DISABLED, 1) == 1;
        final boolean requestedActive = requestedAnimation || requestedSnowflakes
                || requestedClouds || requestedWind;

        if (!requestedActive) {
            if (nativeLibraryLoaded) {
                try {
                    nativeSetOptions(false, false, false, false);
                    status("SETTINGS_UPDATED all transition patches disabled");
                } catch (Throwable error) {
                    status("SETTINGS_UPDATE_FAILED " + error);
                }
            } else {
                status("stock transition and effects selected; observer remains active");
            }
            return;
        }

        try {
            if (!nativeLibraryLoaded) {
                status("NATIVE_LOAD_BEGIN library=libvrshell_pathway.so abi="
                        + android.os.Build.SUPPORTED_ABIS[0]
                        + " process64=" + android.os.Process.is64Bit());
                System.loadLibrary("vrshell_pathway");
                nativeLibraryLoaded = true;
                status("NATIVE_LOAD_OK library=libvrshell_pathway.so");
            }

            // The Rust settings snapshot is now available. It owns defaults, flag
            // semantics, colour validation and numeric bounds for every runtime option.
            final boolean animation = Prefs.vrShellAnimationEnabled(context);
            final boolean snowflakes = Prefs.vrShellSnowflakesDisabled(context);
            final boolean clouds = Prefs.vrShellTopCloudsDisabled(context);
            final boolean wind = Prefs.vrShellWindDisabled(context);
            final boolean active = animation || snowflakes || clouds || wind;
            final int color = Prefs.vrShellPathwayColor(context);

            if (!active) {
                nativeSetOptions(false, false, false, false);
                status("Rust settings normalized all transition patches disabled");
                return;
            }

            nativeSetLogging(Prefs.read(context, Keys.DIAGNOSTIC_LOGS) == 1);
            if (nativeWatcherStarted) {
                if (animation) nativeSetTargetColor(color);
                nativeSetOptions(animation, snowflakes, clouds, wind);
                status("SETTINGS_UPDATED animation=" + animation
                        + " snowflakes_disabled=" + snowflakes
                        + " top_clouds_disabled=" + clouds
                        + " wind_disabled=" + wind
                        + " color=" + Integer.toHexString(color));
                return;
            }
            if (started) return;

            started = true;
            status("VRSHELL_SETTINGS_SNAPSHOT animation=" + animation
                    + " snowflakes_disabled=" + snowflakes
                    + " top_clouds_disabled=" + clouds
                    + " wind_disabled=" + wind
                    + " color=" + Integer.toHexString(color)
                    + " diagnostic_logs=" + Prefs.read(context, Keys.DIAGNOSTIC_LOGS, 0));
            if (animation) nativeSetTargetColor(color);
            nativeSetOptions(animation, snowflakes, clouds, wind);
            status("NATIVE_JNI_CALLS_OK animation=" + animation + " snowflakes=" + snowflakes
                    + " clouds=" + clouds + " wind=" + wind
                    + " color=" + Integer.toHexString(color));
            installLibraryLoadSignals();
            boolean watcherStarted = nativeStartDirectWatcher();
            status("NATIVE_WATCHER_RESULT started=" + watcherStarted);
            if (!watcherStarted) {
                throw new IllegalStateException("VrShell Zstd hook could not be started");
            }
            nativeWatcherStarted = true;
            lastFailure = "";
            status("PATHWAY_INSTALL_COMPLETE decoded-buffer hook requested");
        } catch (Throwable error) {
            started = false;
            lastFailure = error.getClass().getSimpleName() + ": " + error.getMessage();
            status("NATIVE_INIT_FAILED " + lastFailure
                    + " nativeLibraryLoaded=" + nativeLibraryLoaded
                    + " watcherStarted=" + nativeWatcherStarted);
            try {
                XposedBridge.log(TAG + ": " + android.util.Log.getStackTraceString(error));
            } catch (Throwable ignored) {
                // A logging failure must never affect VrShell.
            }
        }
    }

    static String statusForDiagnostics() {
        if (!lastFailure.isEmpty()) {
            return "failed: " + lastFailure
                    + "; nativeLibraryLoaded=" + nativeLibraryLoaded
                    + "; watcherStarted=" + nativeWatcherStarted
                    + "; javaLoadSignals=" + loaderSignalsInstalled
                    + "; settingsObserver=" + settingsObserverInstalled;
        }
        return "nativeLibraryLoaded=" + nativeLibraryLoaded
                + "; watcherStarted=" + nativeWatcherStarted
                + "; javaLoadSignals=" + loaderSignalsInstalled
                + "; settingsObserver=" + settingsObserverInstalled
                + "; hook installation is not proof of decoded-resource patching; see NATIVE_STATUS";
    }
}
