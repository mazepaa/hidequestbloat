package dev.hidequestbloat;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Identifies Lightning Launcher in Horizon OS dynamic dock item models. */
final class DockItemMatcher {
    private static final String LIGHTNING = "com.threethan.launcher";
    private static final int MAX_SCAN_DEPTH = 4;

    private DockItemMatcher() {}

    /** Returns the canonical Lightning package marker, or null for any other item. */
    static String lightningPackage(Object item) {
        if (item == null) return null;

        // A03 is the package accessor on Horizon's X.0h3 navigator item base.
        // It is not guaranteed to be public: getMethod() silently missed
        // package-private/protected overrides in some obfuscated model variants.
        for (Class<?> cls = item.getClass();
             cls != null && cls != Object.class;
             cls = cls.getSuperclass()) {
            try {
                Method method = cls.getDeclaredMethod("A03");
                method.setAccessible(true);
                Object result = method.invoke(item);
                if (result instanceof String && isLightning((String) result)) {
                    return LIGHTNING;
                }
            } catch (NoSuchMethodException ignored) {
                // Check the next superclass.
            } catch (Throwable ignored) {
                // A broken accessor must not prevent the field-based fallbacks.
            }
        }

        Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
        if (containsLightning(item, 0, visited)) return LIGHTNING;

        String packageName = readStringField(item, "packageName");
        if (isLightning(packageName)) return LIGHTNING;

        Object app = readObjectField(item, "A02");
        packageName = readStringField(app, "packageName");
        if (isLightning(packageName)) return LIGHTNING;

        return null;
    }

    private static boolean isLightning(String value) {
        return value != null && (value.equals(LIGHTNING)
                || value.startsWith(LIGHTNING + "."));
    }

    private static boolean containsLightning(Object owner, int depth, Set<Object> visited) {
        if (owner == null || depth > MAX_SCAN_DEPTH || !visited.add(owner)) return false;

        // Android package-manager objects are common leaves in app/dock models.
        // They are deliberately handled by their stable public API instead of
        // reflecting through the entire Android framework object graph.
        String platformPackage = packageFromPlatformObject(owner);
        if (isLightning(platformPackage)) return true;

        for (Class<?> cls = owner.getClass();
             cls != null && cls != Object.class;
             cls = cls.getSuperclass()) {
            String name = cls.getName();
            if (name.startsWith("android.") || name.startsWith("java.")
                    || name.startsWith("javax.") || name.startsWith("kotlin.")) break;

            for (Field field : cls.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
                try {
                    field.setAccessible(true);
                    Object value = field.get(owner);
                    if (value instanceof String) {
                        if (isLightning((String) value)) return true;
                    } else if (shouldInspect(value)) {
                        if (containsLightning(value, depth + 1, visited)) return true;
                    } else if (value instanceof ComponentName || value instanceof Intent
                            || value instanceof ActivityInfo || value instanceof ApplicationInfo
                            || value instanceof ResolveInfo) {
                        if (isLightning(packageFromPlatformObject(value))) return true;
                    }
                } catch (Throwable ignored) {
                    // Hidden/API-restricted fields are skipped; other fields are still checked.
                }
            }
        }
        return false;
    }

    private static String packageFromPlatformObject(Object value) {
        if (value instanceof ComponentName) {
            return ((ComponentName) value).getPackageName();
        }
        if (value instanceof Intent) {
            ComponentName component = ((Intent) value).getComponent();
            return component == null ? null : component.getPackageName();
        }
        if (value instanceof ActivityInfo) {
            return ((ActivityInfo) value).packageName;
        }
        if (value instanceof ApplicationInfo) {
            return ((ApplicationInfo) value).packageName;
        }
        if (value instanceof ResolveInfo) {
            ResolveInfo info = (ResolveInfo) value;
            if (info.activityInfo != null) return info.activityInfo.packageName;
            if (info.serviceInfo != null) return info.serviceInfo.packageName;
            if (info.providerInfo != null) return info.providerInfo.packageName;
        }
        return null;
    }

    private static boolean shouldInspect(Object value) {
        if (value == null) return false;
        Class<?> type = value.getClass();
        if (type.isArray() || value instanceof Iterable || value instanceof java.util.Map) return false;
        String name = type.getName();
        return name.startsWith("X.") || name.startsWith("com.oculus.")
                || name.startsWith("com.meta.");
    }

    private static Object readObjectField(Object owner, String fieldName) {
        if (owner == null) return null;
        for (Class<?> cls = owner.getClass(); cls != null && cls != Object.class;
             cls = cls.getSuperclass()) {
            try {
                Field field = cls.getDeclaredField(fieldName);
                field.setAccessible(true);
                return field.get(owner);
            } catch (NoSuchFieldException ignored) {
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    private static String readStringField(Object owner, String fieldName) {
        Object value = readObjectField(owner, fieldName);
        return value instanceof String ? (String) value : null;
    }
}
