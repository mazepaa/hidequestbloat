package dev.hidequestbloat;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * TEMPORARY diagnostics for the Destination UI "last app" card.
 *
 * <p>Observes which {@code PauseDestinationView} methods are called and with which
 * arguments. Nothing is replaced. Logs go to the normal LSPosed / logcat stream
 * via {@link XposedBridge#log(String)}.
 *
 * <p>Remove this class once the artwork setter is identified.
 */
final class DestinationProbe {
    private static final String TAG = "DestinationProbe";
    private static final String VIEW_CLASS =
            "com.oculus.panelapp.destinationui.pause.PauseDestinationView";

    /** Soft limit so repeated card opens do not flood the log. */
    private static final int MAX_LOGS = 40;
    private static int logCount = 0;

    private DestinationProbe() {}

    static void install(XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || !QuestHooks.isTarget(lpparam.packageName)) return;

        Class<?> view;
        try {
            view = Class.forName(VIEW_CLASS, false, lpparam.classLoader);
        } catch (Throwable t) {
            log("class missing: " + t);
            return;
        }

        int hooked = 0;
        for (java.lang.reflect.Method m : view.getDeclaredMethods()) {
            final String name = m.getName();
            if (!name.startsWith("A0")) continue;
            try {
                XposedBridge.hookAllMethods(view, name, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        log("ENTER " + name);
                        log("ARGS " + name + describe(param.args));
                    }
                });
                hooked++;
            } catch (Throwable t) {
                log("hook " + name + " failed: " + t);
            }
        }

        log("INSTALL methods_hooked=" + hooked);
    }

    private static String describe(Object[] args) {
        if (args == null) return "()";
        StringBuilder out = new StringBuilder("(");
        for (int i = 0; i < args.length; i++) {
            if (i > 0) out.append(", ");
            Object a = args[i];
            if (a == null) {
                out.append("null");
            } else if (a instanceof String) {
                out.append('"').append(a).append('"');
            } else if (a instanceof CharSequence) {
                out.append('"').append(a).append('"');
            } else {
                out.append(a.getClass().getSimpleName());
            }
        }
        return out.append(')').toString();
    }

    private static synchronized void log(String msg) {
        if (logCount >= MAX_LOGS) return;
        logCount++;
        XposedBridge.log(TAG + ": " + msg);
    }
}
