package dev.hidequestbloat;

import android.provider.Settings;

import java.util.ArrayList;
import java.util.List;

import de.robv.android.xposed.AndroidAppHelper;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * TEMPORARY diagnostics for the Destination UI "last app" card.
 *
 * <p>Records which {@code PauseDestinationView} method receives the card artwork and with which
 * arguments. Nothing is replaced: the hooks only observe and append to a small ring buffer kept
 * in {@link #PROBE_KEY}. The probe is removed once the artwork setter is identified.
 */
final class DestinationProbe {
    /** Dedicated key: module settings are never touched by the probe. */
    private static final String PROBE_KEY = "questalpha_destination_probe";
    /** Last calls kept in the buffer; each entry is capped so the value stays readable. */
    private static final int MAX_ENTRIES = 12;
    private static final int MAX_ENTRY_CHARS = 120;

    private static final String VIEW_CLASS =
            "com.oculus.panelapp.destinationui.pause.PauseDestinationView";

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
        // Every method in the view class is hooked, then filtered by name: the obfuscated
        // names are stable only for this firmware, so a name list would silently miss one.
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
            } catch (Throwable t) {
                note("hook " + name + " failed: " + t);
            }
        }
        note("probe armed on " + VIEW_CLASS);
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
                String cls = a.getClass().getSimpleName();
                out.append(cls);
                if (cls.equals("Uri") || cls.contains("Uri")) out.append('=').append(a);
            }
        }
        return out.append(')').toString();
    }

    private static synchronized void note(String entry) {
        try {
            String trimmed = entry.length() > MAX_ENTRY_CHARS
                    ? entry.substring(0, MAX_ENTRY_CHARS) : entry;
            Object app = AndroidAppHelper.currentApplication();
            if (!(app instanceof android.content.Context)) return;
            android.content.Context ctx = (android.content.Context) app;
            String old = Settings.System.getString(ctx.getContentResolver(), PROBE_KEY);
            List<String> lines = new ArrayList<>();
            if (old != null && !old.isEmpty()) {
                for (String line : old.split("\n")) {
                    if (!line.isEmpty()) lines.add(line);
                }
            }
            lines.add(trimmed);
            while (lines.size() > MAX_ENTRIES) lines.remove(0);
            StringBuilder joined = new StringBuilder();
            for (String line : lines) {
                if (joined.length() > 0) joined.append('\n');
                joined.append(line);
            }
            Settings.System.putString(ctx.getContentResolver(), PROBE_KEY, joined.toString());
        } catch (Throwable ignored) {
            // Settings may be read-only in the system process; the probe is best effort.
        }
    }
}
