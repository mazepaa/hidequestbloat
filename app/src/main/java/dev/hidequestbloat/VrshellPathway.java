package dev.hidequestbloat;

import android.content.Context;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XC_MethodHook;

/** Installs the in-process VrShell post-decompression transition hook. */
final class VrshellPathway {
    private static final String TAG = "HideQuestBloat/Pathway";
    private static volatile boolean started;
    private static volatile boolean nativeLibraryLoaded;
    private static volatile String lastFailure = "";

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
        LogGate.log(TAG + ": " + value);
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
     * Runtime's Java loading wrappers provide an immediate signal when a library is
     * loaded through System.load/System.loadLibrary. Native dlopen callers may bypass
     * these wrappers, so Rust retains a bounded adaptive fallback scan.
     */
    private static void installLibraryLoadSignals() {
        if (loaderSignalsInstalled) return;
        XC_MethodHook signal = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                nativeNotifyLibraryLoad();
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
        final boolean animation = Prefs.vrShellAnimationEnabled(context);
        final boolean snowflakes = Prefs.vrShellSnowflakesDisabled(context);
        final boolean clouds = Prefs.vrShellTopCloudsDisabled(context);
        final boolean wind = Prefs.vrShellWindDisabled(context);
        if (!animation && !snowflakes && !clouds && !wind) {
            status("skipped: stock transition and effects are enabled");
            return;
        }
        if (started) return;
        started = true;
        try {
            LogGate.log("loading native library libvrshell_pathway.so");
            System.loadLibrary("vrshell_pathway");
            nativeLibraryLoaded = true;
            nativeSetLogging(Prefs.read(context, Keys.DIAGNOSTIC_LOGS) == 1);
            if (animation) nativeSetTargetColor(Prefs.vrShellPathwayColor(context));
            nativeSetOptions(animation, snowflakes, clouds, wind);
            installLibraryLoadSignals();
            if (!nativeStartDirectWatcher()) {
                throw new IllegalStateException("VrShell Zstd hook could not be started");
            }
            nativeWatcherStarted = true;
            lastFailure = "";
            status("direct decoded-buffer hook requested; FBCLAY is not read or rebuilt");
        } catch (Throwable error) {
            started = false;
            lastFailure = error.getClass().getSimpleName() + ": " + error.getMessage();
            status("failed: " + lastFailure);
            try {
                XposedBridge.log(TAG + ": " + lastFailure);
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
                    + "; javaLoadSignals=" + loaderSignalsInstalled;
        }
        return "nativeLibraryLoaded=" + nativeLibraryLoaded
                + "; watcherStarted=" + nativeWatcherStarted
                + "; javaLoadSignals=" + loaderSignalsInstalled
                + "; hook installation is not proof of decoded-resource patching; see NATIVE_STATUS";
    }
}
