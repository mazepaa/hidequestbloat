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
import java.util.concurrent.ConcurrentHashMap;

/** Identifies Lightning Launcher in Horizon OS dynamic dock item models. */
final class DockItemMatcher {
    private static final String LIGHTNING = "com.threethan.launcher";
    private static final int MAX_SCAN_DEPTH = 4;
    private static final ConcurrentHashMap<Class<?>, Field[]> SCAN_FIELDS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Method[]> PACKAGE_ACCESSORS = new ConcurrentHashMap<>();

    private DockItemMatcher() {}

    /** Returns the item's package, or the canonical Lightning package for wrapped launcher items. */
    static String packageName(Object item) {
        if (item == null) return null;
        String firstAccessorValue = null;
        for (Method method : packageAccessors(item.getClass())) {
            try {
                Object result = method.invoke(item);
                if (result instanceof String) {
                    String packageName = (String) result;
                    if (firstAccessorValue == null) firstAccessorValue = packageName;
                    if (isLightning(packageName)) return LIGHTNING;
                }
            } catch (Throwable ignored) {
                // A broken accessor must not prevent the field-based fallbacks.
            }
        }

        Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
        if (containsLightning(item, 0, visited)) return LIGHTNING;
        if (firstAccessorValue != null) return firstAccessorValue;

        String direct = readStringField(item, "packageName");
        if (direct != null) return direct;
        Object app = readObjectField(item, "A02");
        return readStringField(app, "packageName");
    }

    /** Returns the canonical launcher marker only when the item represents Lightning. */
    static String lightningPackage(Object item) {
        String packageName = packageName(item);
        return isLightning(packageName) ? LIGHTNING : null;
    }

    private static Method[] packageAccessors(Class<?> type) {
        Method[] cached = PACKAGE_ACCESSORS.get(type);
        if (cached != null) return cached;
        java.util.ArrayList<Method> methods = new java.util.ArrayList<>(2);
        for (Class<?> cls = type; cls != null && cls != Object.class; cls = cls.getSuperclass()) {
            if (isPlatformClass(cls)) break;
            try {
                Method method = cls.getDeclaredMethod("A03");
                method.setAccessible(true);
                methods.add(method);
            } catch (NoSuchMethodException ignored) {
            } catch (Throwable ignored) {
                // Continue through the hierarchy if one obfuscated variant is inaccessible.
            }
        }
        Method[] resolved = methods.toArray(new Method[0]);
        Method[] previous = PACKAGE_ACCESSORS.putIfAbsent(type, resolved);
        return previous == null ? resolved : previous;
    }

    private static Field[] scanFields(Class<?> type) {
        Field[] cached = SCAN_FIELDS.get(type);
        if (cached != null) return cached;
        java.util.ArrayList<Field> fields = new java.util.ArrayList<>(8);
        for (Class<?> cls = type; cls != null && cls != Object.class; cls = cls.getSuperclass()) {
            if (isPlatformClass(cls)) break;
            for (Field field : cls.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
                try {
                    field.setAccessible(true);
                    fields.add(field);
                } catch (Throwable ignored) {
                    // Cache only fields that can actually be read.
                }
            }
        }
        Field[] resolved = fields.toArray(new Field[0]);
        Field[] previous = SCAN_FIELDS.putIfAbsent(type, resolved);
        return previous == null ? resolved : previous;
    }

    private static boolean isPlatformClass(Class<?> type) {
        String name = type.getName();
        return name.startsWith("android.") || name.startsWith("java.")
                || name.startsWith("javax.") || name.startsWith("kotlin.");
    }

    private static boolean isLightning(String value) {
        return value != null && DockLibraryHook.nativeIsLightningPackageOrChild(value);
    }

    private static boolean containsLightning(Object owner, int depth, Set<Object> visited) {
        if (owner == null || depth > MAX_SCAN_DEPTH || !visited.add(owner)) return false;

        // Android package-manager objects are common leaves in app/dock models.
        // They are deliberately handled by their stable public API instead of
        // reflecting through the entire Android framework object graph.
        String platformPackage = packageFromPlatformObject(owner);
        if (isLightning(platformPackage)) return true;

        for (Field field : scanFields(owner.getClass())) {
            try {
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
        boolean container = type.isArray() || value instanceof Iterable
                || value instanceof java.util.Map;
        return DockLibraryHook.nativeShouldInspectDockObject(type.getName(), container);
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
