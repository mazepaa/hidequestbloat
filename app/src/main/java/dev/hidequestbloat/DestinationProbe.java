package dev.hidequestbloat;

import java.util.ArrayList;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * TEMPORARY diagnostics for the Destination UI "last app" card.
 *
 * <p>Records which {@code PauseDestinationView} method receives the card artwork and with which
 * arguments. Nothing is replaced: the hooks only observe and append to a small ring buffer in a
 * plain file. {@code Settings.System} cannot be used here because the hooks run inside
 * {@code com.oculus.systemux}, which has no write access to it.
 *
 * <p>The probe is removed once the artwork setter is identified.
 */
final class DestinationProbe {
    private static final String LOG_PATH = "/data/local/tmp/hqb_destination_probe.txt";
    /** Last calls kept in the buffer; each entry is capped so the file stays readable. */
    private static final int MAX_ENTRIES = 12;
    private static final int MAX_ENTRY_CHARS = 140;

    private static final String VIEW_CLASS =
            "com.oculus.panelapp.destinationui.pause.PauseDestinationView";

    private static final List<String> buffer = new ArrayList<>();

    private DestinationProbe() {}

    static void install(XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || !QuestHooks.isTarget(lpparam.packageName)) return;
        Class<?> view;
        try {
            view = Class.forName(VIEW_CLASS, false, lpparam.classLoader);
        } catch (Throwable t) {
            note("class missing: " + t);
            return;
        }
        int hooked = 0;
        for (java.lang.reflect.Method m : view.getDeclaredMethods()) {
            final String name = m.getName();
            if (!name.startsWith("A0")) continue;
            try {
                XposedBridge.hookAllMethods(view, name, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            note(name + describe(param.args));
                        } catch (Throwable ignored) {
                            // probe must never disturb the card
                        }
                    }
                });
                hooked++;
            } catch (Throwable t) {
                note("hook " + name + " failed: " + t);
            }
        }
        note("probe armed, methods hooked=" + hooked);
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
            } else {
                out.append(a.getClass().getSimpleName()).append('=').append(a);
            }
        }
        return out.append(')').toString();
    }

    private static synchronized void note(String entry) {
        try {
            String line = entry.length() > MAX_ENTRY_CHARS
                    ? entry.substring(0, MAX_ENTRY_CHARS) : entry;
            buffer.add(line);
            while (buffer.size() > MAX_ENTRIES) buffer.remove(0);
            writeBuffer();
        } catch (Throwable ignored) {
            // diagnostics are best effort
        }
    }

    private static void writeBuffer() {
        StringBuilder out = new StringBuilder();
        for (String line : buffer) out.append(line).append('\n');
        writeViaSu(out.toString());
    }

    /**
     * systemux cannot write to shared storage, so the buffer is pushed through a shell command
     * running as root. The content is base64-encoded to avoid any quoting problems.
     */
    private static void writeViaSu(String content) {
        try {
            String b64 = android.util.Base64.encodeToString(
                    content.getBytes("UTF-8"), android.util.Base64.NO_WRAP);
            String cmd = "echo " + b64 + " | base64 -d > " + LOG_PATH;
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            p.waitFor();
        } catch (Throwable ignored) {
            // no root: nothing else to try
        }
    }
}
