package dev.hidequestbloat;

import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Temporary, read-only diagnostics for the Destination UI artwork pipeline. */
final class DestinationProbe {
    private static final String TAG = "DestinationProbe";
    private static final String VIEW_CLASS =
            "com.oculus.panelapp.destinationui.pause.PauseDestinationView";
    private static final Set<String> TARGET_METHODS =
            new LinkedHashSet<>(Arrays.asList("A00", "A01", "A03", "A04"));
    private static final int MAX_LOGS = 180;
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

        int hooked = 0;
        for (final String name : found) {
            try {
                XposedBridge.hookAllMethods(view, name, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        log("BEFORE " + name + " " + describeArgs(param.args));
                        logImageArgs(name, param.args, "before");
                    }

                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        log("AFTER " + name + " throwable="
                                + (param.hasThrowable() ? String.valueOf(param.getThrowable()) : "none")
                                + " result=" + describe(param.getResult()));
                        logImageArgs(name, param.args, "after");
                        for (Object arg : param.args == null ? new Object[0] : param.args) {
                            if (arg instanceof ImageView) {
                                final ImageView image = (ImageView) arg;
                                image.postDelayed(new Runnable() {
                                    @Override public void run() {
                                        log("DELAYED " + name + " " + imageState(image));
                                    }
                                }, 350);
                            }
                        }
                    }
                });
                hooked++;
            } catch (Throwable t) {
                log("hook " + name + " failed: " + t);
            }
        }
        log("INSTALL class=" + VIEW_CLASS + " methods=" + found + " hooked=" + hooked);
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
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        String params = lp == null ? "null" : lp.width + "x" + lp.height;
        View parent = v.getParent() instanceof View ? (View) v.getParent() : null;
        return "ImageView{class=" + v.getClass().getName()
                + ",id=" + id
                + ",visibility=" + v.getVisibility()
                + ",size=" + v.getWidth() + "x" + v.getHeight()
                + ",measured=" + v.getMeasuredWidth() + "x" + v.getMeasuredHeight()
                + ",layoutParams=" + params
                + ",scaleType=" + v.getScaleType()
                + ",drawable=" + drawable(v.getDrawable())
                + ",background=" + drawable(v.getBackground())
                + ",imageTint=" + String.valueOf(v.getImageTintList())
                + ",contentDescription=" + String.valueOf(v.getContentDescription())
                + ",tag=" + String.valueOf(v.getTag())
                + ",parent=" + (parent == null ? "null" : parent.getClass().getName())
                + "}";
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

    private static String drawable(Drawable d) {
        if (d == null) return "null";
        StringBuilder s = new StringBuilder(d.getClass().getName())
                .append("{intrinsic=").append(d.getIntrinsicWidth()).append('x')
                .append(d.getIntrinsicHeight());
        if (d instanceof ColorDrawable) {
            s.append(",color=").append(String.format("#%08X", ((ColorDrawable) d).getColor()));
        }
        if (d instanceof BitmapDrawable) {
            android.graphics.Bitmap b = ((BitmapDrawable) d).getBitmap();
            if (b != null) s.append(",bitmap=").append(b.getWidth()).append('x').append(b.getHeight())
                    .append(",config=").append(b.getConfig());
        }
        return s.append('}').toString();
    }

    private static synchronized void log(String message) {
        if (logCount >= MAX_LOGS) return;
        logCount++;
        XposedBridge.log(TAG + ": " + message);
    }
}
