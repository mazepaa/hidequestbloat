package dev.hidequestbloat;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

/**
 * Recognises Lightning Launcher in Horizon OS dock items.
 *
 * A dock item (X.0h2) carries the library App only for library apps. Sideloaded 2D apps
 * can be described by BarItemData / AppPanelData instead, so App.packageName alone misses
 * them. This scans the item and those three model classes (nothing else, so the walk stays
 * bounded) for the Lightning package. Negative verdicts are deliberately not cached because
 * SystemUX can populate AppPanelData after creating its wrapper object.
 */
final class DockItemMatcher {
    private static final String LIGHTNING_PREFIX = "com.threethan.launcher";
    private static final String[] MODEL_CLASSES = {
            "com.oculus.library.model.App",
            "com.oculus.panelapp.anytimeui.bar.apps.models.BarItemData",
            "com.oculus.panelapp.anytimeui.bar.apps.models.AppPanelData",
    };
    private static int dumped;

    private DockItemMatcher() {}

    /** Returns the Lightning package name when the item is Lightning, otherwise null. */
    static String lightningPackage(Object item) {
        if (item == null) return null;
        try {
            // Do not memoize a miss: BarItemData/AppPanelData can be populated asynchronously
            // after the wrapper is first created. Re-scan on the next adapter/source update.
            if (scan(item, 0)) return LIGHTNING_PREFIX;
            synchronized (DockItemMatcher.class) {
                if (dumped < 12) {
                    dumped++;
                    LogGate.log("HideQuestBloat: dock item " + describe(item, 0));
                }
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean isModel(Class<?> type) {
        String name = type.getName();
        for (String model : MODEL_CLASSES) if (model.equals(name)) return true;
        return false;
    }

    private static boolean scan(Object owner, int depth) {
        if (owner == null || depth > 2) return false;
        for (Class<?> c = owner.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            String className = c.getName();
            if (className.startsWith("android.") || className.startsWith("java.")) break;
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                try {
                    f.setAccessible(true);
                    Object value = f.get(owner);
                    if (value instanceof String) {
                        if (((String) value).contains(LIGHTNING_PREFIX)) return true;
                    } else if (value != null && isModel(value.getClass())) {
                        if (scan(value, depth + 1)) return true;
                    }
                } catch (Throwable ignored) { }
            }
        }
        return false;
    }

    /** One-line summary of an item's string fields, logged for items that are not Lightning. */
    private static String describe(Object owner, int depth) {
        StringBuilder sb = new StringBuilder(owner.getClass().getName()).append('{');
        if (depth > 2) return sb.append("...}").toString();
        for (Class<?> c = owner.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            String className = c.getName();
            if (className.startsWith("android.") || className.startsWith("java.")) break;
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                try {
                    f.setAccessible(true);
                    Object value = f.get(owner);
                    if (value instanceof String) {
                        String s = (String) value;
                        sb.append(f.getName()).append('=')
                                .append(s.length() > 60 ? s.substring(0, 60) : s).append(' ');
                    } else if (value != null && isModel(value.getClass())) {
                        sb.append(f.getName()).append('=').append(describe(value, depth + 1)).append(' ');
                    }
                } catch (Throwable ignored) { }
            }
        }
        return sb.append('}').toString();
    }
}
