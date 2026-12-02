package dev.hidequestbloat;

import java.lang.reflect.Method;
import java.util.LinkedHashSet;
import java.util.Set;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * TEMPORARY diagnostics for the Destination UI "last app" card.
 *
 * Observes only the candidate PauseDestinationView methods. Nothing is replaced.
 * Remove this class once the artwork setter is identified.
 */
final class DestinationProbe {
    private static final String TAG = "DestinationProbe";
    private static final String VIEW_CLASS =
            "com.oculus.panelapp.destinationui.pause.PauseDestinationView";
    private static final Set<String> TARGET_METHODS =
            new LinkedHashSet<>(java.util.Arrays.asList("A00", "A01", "A03", "A04"));

    private static final int MAX_LOGS = 40;
    private static int logCount;

    private DestinationProbe() {}

    static void install(XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || !QuestHooks.isTarget(lpparam.packageName)) return;

        final Class<?> view;
        try {
            view = Class.forName(VIEW_CLASS, false, lpparam.classLoader);
        } catch (Throwable t) {
            log("class missing: " + t);
            return;
        }

        Set<String> found = new LinkedHashSet<>();
        for (Method method : view.getDeclaredMethods()) {
            String name = method.getName();
            if (TARGET_METHODS.contains(name)) found.add(name);
        }

        int hooked = 0;
        for (String name : found) {
            try {
                XposedBridge.hookAllMethods(view, name, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        log("ENTER " + name + " " + describe(param.args));
                    }
                });
                hooked++;
            } catch (Throwable t) {
                log("hook " + name + " failed: " + t);
            }
        }

        log("INSTALL class=" + VIEW_CLASS + " methods=" + found + " hooked=" + hooked);
    }

    private static String describe(Object[] args) {
        if (args == null) return "()";
        StringBuilder out = new StringBuilder("(");
        for (int i = 0; i < args.length; i++) {
            if (i > 0) out.append(", ");
            Object arg = args[i];
            if (arg == null) {
                out.append("null");
            } else if (arg instanceof CharSequence) {
                out.append('"').append(arg).append('"');
            } else if (arg instanceof android.net.Uri) {
                out.append('"').append(arg.toString()).append('"');
            } else if (arg instanceof android.view.View) {
                android.view.View view = (android.view.View) arg;
                out.append(arg.getClass().getSimpleName())
                        .append("{id=").append(view.getId()).append('}');
            } else {
                out.append(arg.getClass().getName());
            }
        }
        return out.append(')').toString();
    }

    private static synchronized void log(String message) {
        if (logCount >= MAX_LOGS) return;
        logCount++;
        XposedBridge.log(TAG + ": " + message);
    }
}
