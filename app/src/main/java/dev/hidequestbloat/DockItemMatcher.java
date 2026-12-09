package dev.hidequestbloat;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * Recognises Lightning Launcher in Horizon OS dynamic dock items.
 *
 * SystemUX represents dynamic app entries as X.0h2 / X.0h5 subclasses of X.0h3.
 * Their A03() accessor is the item/package identifier. Model-field scanning remains
 * as a fallback for other Horizon builds and library model variants.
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

    /** Returns the Lightning package marker when the item belongs to Lightning, otherwise null. */
    static String lightningPackage(Object item) {
        if (item == null) return null;
        try {
            String identifier = itemIdentifier(item);
            if (isLightning(identifier)) return LIGHTNING_PREFIX;

            if (scan(item, 0)) return LIGHTNING_PREFIX;

            if (dumped < 12) {
                dumped++;
                LogGate.log("HideQuestBloat: dock item " + describe(item, identifier));
            }
        } catch (Throwable t) {
            LogGate.log("HideQuestBloat: dock item matcher failed: " + t);
        }
        return null;
    }

    private static boolean isLightning(String value) {
        return value != null && value.startsWith(LIGHTNING_PREFIX);
    }

    /**
     * X.0h3 defines A03() as the item identifier. X.0h2 and X.0h5 override it
     * for Library and sideloaded navigator entries respectively.
     */
    private static String itemIdentifier(Object item) {
        if (item == null) return null;
        boolean navigatorItem = false;
        for (Class<?> c = item.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            if ("X.0h3".equals(c.getName())) {
                navigatorItem = true;
                break;
            }
        }
        if (!navigatorItem) return null;

        try {
            Method method = item.getClass().getMethod("A03");
            method.setAccessible(true);
            Object value = method.invoke(item);
            return value instanceof String ? (String) value : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isModel(Class<?> type) {
        String name = type.getName();
        for (String model : MODEL_CLASSES) if (model.equals(name)) return true;
        return false;
    }

    private static boolean scan(Object owner, int depth) {
        if (owner == null || depth > 3) return false;
        for (Class<?> c = owner.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            String className = c.getName();
            if (className.startsWith("android.") || className.startsWith("java.")) break;
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                try {
                    f.setAccessible(true);
                    Object value = f.get(owner);
                    if (value instanceof String) {
                        if (isLightning((String) value)) return true;
                    } else if (value != null && isModel(value.getClass())) {
                        if (scan(value, depth + 1)) return true;
                    }
                } catch (Throwable ignored) { }
            }
        }
        return false;
    }

    /** One-line summary of unmatched item fields, with the SystemUX identifier included. */
    private static String describe(Object owner, String identifier) {
        StringBuilder sb = new StringBuilder(owner.getClass().getName())
                .append("{A03=").append(identifier).append(' ');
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
                        sb.append(f.getName()).append('=').append(value.getClass().getSimpleName()).append(' ');
                    }
                } catch (Throwable ignored) { }
            }
        }
        return sb.append('}').toString();
    }
}
