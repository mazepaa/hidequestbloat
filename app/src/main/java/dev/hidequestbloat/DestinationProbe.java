package dev.hidequestbloat;

import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.net.Uri;
import android.view.View;
import android.widget.ImageView;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Read-only diagnostics for the Destination UI artwork pipeline. */
final class DestinationProbe {
    private static final String TAG = "DestinationProbe";
    private static final String VIEW_CLASS =
            "com.oculus.panelapp.destinationui.pause.PauseDestinationView";
    private static final Set<String> TARGET_METHODS =
            new LinkedHashSet<>(Arrays.asList("A00", "A01", "A03", "A04"));
    private static final int MAX_LOGS = 300;
    private static int logCount;

    private DestinationProbe() {}

    static void install(XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || !QuestHooks.isTarget(lpparam.packageName)
                || !"com.oculus.systemux".equals(lpparam.packageName)) return;
        final Class<?> view;
        try {
            view = Class.forName(VIEW_CLASS, false, lpparam.classLoader);
        } catch (Throwable t) {
            log("class missing: " + t);
            return;
        }

        Set<String> found = new LinkedHashSet<>();
        for (Method method : view.getDeclaredMethods()) {
            if (TARGET_METHODS.contains(method.getName())) {
                found.add(method.getName());
                log("SIGNATURE " + signature(method));
            }
        }

        for (final String name : found) {
            try {
                XposedBridge.hookAllMethods(view, name, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        log("BEFORE " + name + " " + describeArgs(param.args));
                        if ("A00".equals(name) || "A01".equals(name)) {
                            log("STACK " + name + "\n" + stackTrace());
                        }
                        logImageArgs(name, param.args, "before");
                    }

                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        log("AFTER " + name + " result=" + describe(param.getResult()));
                        logImageArgs(name, param.args, "after");
                        for (Object arg : param.args == null ? new Object[0] : param.args) {
                            if (arg instanceof ImageView) scheduleSnapshots(name, (ImageView) arg);
                        }
                    }
                });
            } catch (Throwable t) {
                log("hook " + name + " failed: " + t);
            }
        }
        hookImageViewSetters();
        log("INSTALL class=" + VIEW_CLASS + " methods=" + found);
    }

    private static void hookImageViewSetters() {
        hookSetter("setImageDrawable", Drawable.class);
        hookSetter("setImageResource", int.class);
        hookSetter("setImageURI", Uri.class);
    }

    private static void hookSetter(final String name, Class<?> parameter) {
        try {
            XposedBridge.hookAllMethods(ImageView.class, name, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (!isTargetImage(p.thisObject)) return;
                    log("IMAGEVIEW " + name + " before args=" + describeArgs(p.args)
                            + " view=" + imageState((ImageView) p.thisObject));
                    log("IMAGEVIEW_STACK " + name + "\n" + stackTrace());
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!isTargetImage(p.thisObject)) return;
                    log("IMAGEVIEW " + name + " after view="
                            + imageState((ImageView) p.thisObject));
                    inspectDrawable(((ImageView) p.thisObject).getDrawable(), name);
                }
            });
        } catch (Throwable t) {
            log("ImageView." + name + " hook failed: " + t);
        }
    }

    private static boolean isTargetImage(Object object) {
        if (!(object instanceof ImageView)) return false;
        ImageView v = (ImageView) object;
        try {
            return "background_image".equals(v.getResources().getResourceEntryName(v.getId()));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void scheduleSnapshots(final String method, final ImageView image) {
        final long[] delays = {0, 350, 1200};
        for (final long delay : delays) {
            image.postDelayed(new Runnable() {
                @Override public void run() {
                    log("SNAPSHOT " + method + " +" + delay + "ms " + imageState(image));
                    inspectDrawable(image.getDrawable(), method + " +" + delay + "ms");
                }
            }, delay);
        }
    }

    private static void inspectDrawable(Drawable d, String source) {
        if (d == null) {
            log("DRAWABLE " + source + " null");
            return;
        }
        log("DRAWABLE " + source + " " + drawableState(d));
        Class<?> c = d.getClass();
        int depth = 0;
        while (c != null && c != Object.class && depth++ < 8) {
            log("DRAWABLE_CLASS " + c.getName() + " super="
                    + (c.getSuperclass() == null ? "null" : c.getSuperclass().getName())
                    + " interfaces=" + Arrays.toString(c.getInterfaces()));
            int fields = 0;
            for (Field f : c.getDeclaredFields()) {
                if (fields++ >= 24) { log("FIELDS truncated for " + c.getName()); break; }
                if (Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    Object value = f.get(d);
                    log("FIELD " + c.getName() + "." + f.getName() + ":"
                            + f.getType().getName() + "=" + fieldValue(value));
                    if (value instanceof Drawable && value != d) {
                        log("NESTED_DRAWABLE " + f.getName() + " " + drawableState((Drawable) value));
                    }
                } catch (Throwable t) {
                    log("FIELD " + c.getName() + "." + f.getName() + " <" + t.getClass().getSimpleName() + ">");
                }
            }
            int methods = 0;
            for (Method m : c.getDeclaredMethods()) {
                String n = m.getName().toLowerCase();
                if (n.contains("draw") || n.contains("load") || n.contains("image")
                        || n.contains("bitmap") || n.contains("asset") || n.contains("fetch")
                        || n.contains("decode") || n.contains("resource") || n.contains("callback")
                        || n.contains("invalidate") || n.contains("request")) {
                    if (methods++ >= 24) { log("METHODS truncated for " + c.getName()); break; }
                    log("METHOD " + signature(m));
                }
            }
            c = c.getSuperclass();
        }
        if (d instanceof DrawableWrapper) {
            Drawable inner = ((DrawableWrapper) d).getDrawable();
            if (inner != null && inner != d) log("WRAPPED " + drawableState(inner));
        }
    }

    private static String drawableState(Drawable d) {
        if (d == null) return "null";
        String callback = d.getCallback() == null ? "null" : d.getCallback().getClass().getName();
        return d.getClass().getName() + "{intrinsic=" + d.getIntrinsicWidth() + "x"
                + d.getIntrinsicHeight() + ",minimum=" + d.getMinimumWidth() + "x"
                + d.getMinimumHeight() + ",bounds=" + d.getBounds() + ",alpha=" + d.getAlpha()
                + ",level=" + d.getLevel() + ",visible=" + d.isVisible()
                + ",state=" + Arrays.toString(d.getState()) + ",callback=" + callback
                + ",current=" + (d.getCurrent() == null ? "null" : d.getCurrent().getClass().getName())
                + "}";
    }

    private static String fieldValue(Object value) {
        if (value == null) return "null";
        if (value instanceof Drawable) return drawableState((Drawable) value);
        if (value instanceof CharSequence || value instanceof Number || value instanceof Boolean
                || value instanceof Enum || value instanceof Class) return String.valueOf(value);
        if (value instanceof int[]) return Arrays.toString((int[]) value);
        if (value instanceof long[]) return Arrays.toString((long[]) value);
        if (value instanceof byte[]) return "byte[" + ((byte[]) value).length + "]";
        if (value instanceof Object[]) return value.getClass().getName() + "[" + ((Object[]) value).length + "]";
        return value.getClass().getName() + "@" + Integer.toHexString(System.identityHashCode(value));
    }

    private static String signature(Method m) {
        StringBuilder s = new StringBuilder(m.getName()).append('(');
        Class<?>[] p = m.getParameterTypes();
        for (int i = 0; i < p.length; i++) {
            if (i > 0) s.append(", ");
            s.append(p[i].getName());
        }
        return s.append(") -> ").append(m.getReturnType().getName())
                .append(" modifiers=").append(Modifier.toString(m.getModifiers())).toString();
    }

    private static String stackTrace() {
        StringBuilder out = new StringBuilder();
        StackTraceElement[] stack = Thread.currentThread().getStackTrace();
        int count = 0;
        for (StackTraceElement e : stack) {
            String s = e.toString();
            if (s.contains("DestinationProbe") || s.contains("XC_MethodHook")
                    || s.contains("XposedBridge")) continue;
            out.append("  at ").append(s).append('\n');
            if (++count >= 18) break;
        }
        return out.toString();
    }

    private static void logImageArgs(String method, Object[] args, String phase) {
        if (args == null) return;
        for (int i = 0; i < args.length; i++) {
            if (args[i] instanceof ImageView) {
                log("IMAGE " + method + " " + phase + " arg" + i + " "
                        + imageState((ImageView) args[i]));
            }
        }
    }

    private static String imageState(ImageView v) {
        if (v == null) return "null";
        String id = "-";
        try {
            if (v.getId() != View.NO_ID) id = v.getResources().getResourceName(v.getId());
        } catch (Throwable ignored) { }
        return "ImageView{id=" + id + ",visibility=" + v.getVisibility()
                + ",size=" + v.getWidth() + "x" + v.getHeight()
                + ",scaleType=" + v.getScaleType()
                + ",drawable=" + drawableState(v.getDrawable())
                + ",background=" + (v.getBackground() == null ? "null" : v.getBackground().getClass().getName())
                + ",tag=" + String.valueOf(v.getTag()) + "}";
    }

    private static String describeArgs(Object[] args) {
        if (args == null) return "()";
        StringBuilder out = new StringBuilder("(");
        for (int i = 0; i < args.length; i++) {
            if (i > 0) out.append(", ");
            out.append("arg").append(i).append('=').append(describe(args[i]));
        }
        return out.append(')').toString();
    }

    private static String describe(Object value) {
        if (value == null) return "null";
        if (value instanceof ImageView) return imageState((ImageView) value);
        if (value instanceof View) {
            View v = (View) value;
            return v.getClass().getName() + "{id=" + v.getId() + ",size="
                    + v.getWidth() + "x" + v.getHeight() + "}";
        }
        if (value instanceof Uri) return "Uri(" + value + ")";
        if (value instanceof Enum) {
            Enum<?> e = (Enum<?>) value;
            return "enum(" + e.getDeclaringClass().getName() + "." + e.name()
                    + ",toString=" + e.toString() + ")";
        }
        String s;
        try { s = String.valueOf(value); }
        catch (Throwable t) { s = "<toString failed: " + t + ">"; }
        return value.getClass().getName() + "(" + s + ")";
    }

    private static synchronized void log(String message) {
        if (logCount >= MAX_LOGS) return;
        logCount++;
        XposedBridge.log(TAG + ": " + message);
    }
}
