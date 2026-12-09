package dev.hidequestbloat;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Recognises Lightning Launcher in Horizon OS dock items.
 *
 * A dock item (X.0h2) carries the library App only for library apps. Sideloaded 2D apps
 * can be described by BarItemData / AppPanelData instead, so App.packageName alone misses
 * them. This scans the item and those three model classes (nothing else, so the walk stays
 * bounded) for the Lightning package and caches the verdict per item.
 */
final class DockItemMatcher {
    private static final String LIGHTNING_PREFIX = "com.threethan.launcher";
    private static final String[] MODEL_CLASSES = {
            "com.oculus.library.model.App",
            "com.oculus.panelapp.anytimeui.bar.apps.models.BarItemData",
            "com.oculus.panelapp.anytimeui.bar.apps.models.AppPanelData",
    };
    private static final Map<Object, Boolean> VERDICTS =
            Collections.synchronizedMap(new WeakHashMap<Object, Boolean>());
    private static int dumped;

    private DockItemMatcher() {}

    /** Returns the Lightning package name when the item is Lightning, otherwise null. */
    static String lightningPackage(Object item) {
        if (item == null) return null;
        try {
            Boolean verdict = VERDICTS.get(item);
            if (verdict == null) {
                verdict = scan(item, 0);
                VERDICTS.put(item, verdict);
                if (!verdict && dumped < 12) {
                    dumped++;
                    LogGate.log("HideQuestBloat: dock item " + describe(item, 0));
                }
            }
            return verdict ? LIGHTNING_PREFIX : null;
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
