package dev.hidequestbloat;

import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Focused, read-only diagnostics for the Quest Destination UI pause card.
 * Captures the real post-layout view hierarchy and the drawable graph behind its backgrounds.
 */
final class DestinationProbe {
    private static final String TAG = "DestinationProbe";
    private static final String VIEW_CLASS =
            "com.oculus.panelapp.destinationui.pause.PauseDestinationView";
    private static final int MAX_LOGS = 900;
    private static final int MAX_TREE_NODES = 90;
    private static final int MAX_FIELDS_PER_OBJECT = 18;
    private static int logCount;
    private static boolean installed;

    private DestinationProbe() {}

    static synchronized void install(XC_LoadPackage.LoadPackageParam lpparam) {
        if (installed || lpparam == null
                || !"com.oculus.systemux".equals(lpparam.packageName)) return;
        installed = true;
        try {
            Class<?> pause = Class.forName(VIEW_CLASS, false, lpparam.classLoader);
            XposedBridge.hookAllMethods(pause, "A00", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    View root = null;
                    ImageView image = null;
                    if (p.args != null) {
                        for (Object arg : p.args) {
                            if (arg instanceof ImageView) image = (ImageView) arg;
                            if (arg instanceof View && !(arg instanceof ImageView)) root = (View) arg;
                        }
                    }
                    if (image != null) {
                        log("PAUSE_A00 app=" + findPackage(root != null ? root : image)
                                + " image=" + viewName(image));
                        scheduleCapture(root != null ? root : image, image, "A00");
                    }
                }
            });
            hookImageSetters();
            hookBackgroundSetters();
            log("INSTALL focused destination probe");
        } catch (Throwable t) {
            log("INSTALL failed " + t);
        }
    }

    private static void hookImageSetters() {
        hookImageSetter("setImageDrawable", Drawable.class);
        hookImageSetter("setImageResource", int.class);
        hookImageSetter("setImageURI", Uri.class);
    }

    private static void hookImageSetter(final String name, Class<?> parameter) {
        try {
            XposedBridge.hookAllMethods(ImageView.class, name, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!(p.thisObject instanceof ImageView)) return;
                    ImageView image = (ImageView) p.thisObject;
                    if (!isTargetImage(image)) return;
                    log("IMAGE_SETTER " + name + " " + viewName(image)
                            + " drawable=" + drawableSummary(image.getDrawable()));
                    scheduleCapture(image, image, name);
                }
            });
        } catch (Throwable t) {
            log("HOOK ImageView." + name + " failed " + t);
        }
    }

    private static void hookBackgroundSetters() {
        hookBackgroundSetter("setBackground", Drawable.class);
        hookBackgroundSetter("setBackgroundDrawable", Drawable.class);
    }

    private static void hookBackgroundSetter(final String name, Class<?> parameter) {
        try {
            XposedBridge.hookAllMethods(View.class, name, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!(p.thisObject instanceof View)) return;
                    View view = (View) p.thisObject;
                    if (!isProbeSurface(view)) return;
                    log("BACKGROUND_SETTER " + name + " " + viewName(view)
                            + " bg=" + drawableSummary(view.getBackground()));
                    scheduleCapture(view, findBackgroundImage(view), name);
                }
            });
        } catch (Throwable t) {
            log("HOOK View." + name + " failed " + t);
        }
    }

    private static boolean isTargetImage(ImageView image) {
        return "background_image".equals(idName(image));
    }

    private static boolean isDestinationView(View view) {
        if (view == null) return false;
        if ("background_image".equals(idName(view))
                || "background_image_overlay".equals(idName(view))) return true;
        View current = view;
        for (int i = 0; i < 10 && current != null; i++) {
            String name = current.getClass().getName();
            if (name.contains("DestinationUI") || name.contains("PauseDestinationView")) return true;
            if (!(current.getParent() instanceof View)) break;
            current = (View) current.getParent();
        }
        return false;
    }

    private static boolean isProbeSurface(View view) {
        if (view == null) return false;
        String id = idName(view);
        if ("background_image".equals(id) || "background_image_overlay".equals(id)) return true;
        String name = view.getClass().getName();
        return name.contains("DestinationUIViewBase") || name.contains("PauseDestinationView");
    }

    private static void scheduleCapture(final View root, final ImageView image, final String reason) {
        if (root == null) return;
        final long[] delays = {500, 1500};
        for (final long delay : delays) {
            root.postDelayed(new Runnable() {
                @Override public void run() {
                    try {
                        log("===== CAPTURE " + reason + " +" + delay + "ms =====");
                        View actualRoot = root.getRootView();
                        dumpTree(actualRoot == null ? root : actualRoot);
                        if (image != null) {
                            log("TARGET_IMAGE " + viewName(image)
                                    + " src=" + drawableSummary(image.getDrawable())
                                    + " bg=" + drawableSummary(image.getBackground()));
                            inspectDrawable(image.getDrawable(), "background_image.src");
                        }
                        log("===== END CAPTURE =====");
                    } catch (Throwable t) {
                        log("CAPTURE failed " + t);
                    }
                }
            }, delay);
        }
    }

    private static void dumpTree(View root) {
        View current = root;
        // First log the complete ancestor chain of the target destination view.
        ImageView target = findBackgroundImage(root);
        if (target != null) {
            View v = target;
            for (int i = 0; i < 12 && v != null; i++) {
                log("ANCESTOR[" + i + "] " + viewState(v));
                if (!(v.getParent() instanceof View)) break;
                v = (View) v.getParent();
            }
        } else {
            log("TARGET_IMAGE not found in root=" + viewName(root));
        }
        int[] count = {0};
        dumpChildren(current, 0, count);
    }

    private static void dumpChildren(View view, int depth, int[] count) {
        if (view == null || depth > 16 || count[0] >= MAX_TREE_NODES) return;
        count[0]++;
        String id = idName(view);
        if (depth == 0 || isDestinationView(view)
                || "background_image".equals(id) || "background_image_overlay".equals(id)) {
            log("TREE[" + depth + "] " + viewState(view));
            inspectDrawable(view.getBackground(), "view.background:" + id);
            if (view instanceof ImageView) {
                inspectDrawable(((ImageView) view).getDrawable(), "view.image:" + id);
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount() && count[0] < MAX_TREE_NODES; i++) {
                dumpChildren(group.getChildAt(i), depth + 1, count);
            }
        }
    }

    private static ImageView findBackgroundImage(View root) {
        if (root == null) return null;
        if (root instanceof ImageView && "background_image".equals(idName(root))) {
            return (ImageView) root;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                ImageView found = findBackgroundImage(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static String viewState(View v) {
        StringBuilder out = new StringBuilder(viewName(v))
                .append(" vis=").append(v.getVisibility())
                .append(" size=").append(v.getWidth()).append("x").append(v.getHeight())
                .append(" measured=").append(v.getMeasuredWidth()).append("x").append(v.getMeasuredHeight())
                .append(" alpha=").append(v.getAlpha())
                .append(" bg=").append(drawableSummary(v.getBackground()));
        if (v instanceof ImageView) {
            ImageView image = (ImageView) v;
            out.append(" scale=").append(image.getScaleType())
                    .append(" src=").append(drawableSummary(image.getDrawable()));
        }
        return out.toString();
    }

    private static String viewName(View v) {
        if (v == null) return "null";
        return v.getClass().getName() + "#" + idName(v);
    }

    private static String idName(View v) {
        if (v == null || v.getId() == View.NO_ID) return "-";
        try { return v.getResources().getResourceEntryName(v.getId()); }
        catch (Throwable ignored) { return String.valueOf(v.getId()); }
    }

    private static String findPackage(View v) {
        View current = v;
        for (int i = 0; i < 10 && current != null; i++) {
            if (current.getContext() != null) return current.getContext().getPackageName();
            if (!(current.getParent() instanceof View)) break;
            current = (View) current.getParent();
        }
        return "unknown";
    }

    private static String drawableSummary(Drawable d) {
        if (d == null) return "null";
        return d.getClass().getName() + "{bounds=" + d.getBounds()
                + ",alpha=" + d.getAlpha() + ",visible=" + d.isVisible()
                + ",intrinsic=" + d.getIntrinsicWidth() + "x" + d.getIntrinsicHeight()
                + ",callback=" + (d.getCallback() == null ? "null"
                : d.getCallback().getClass().getName()) + "}";
    }

    private static void inspectDrawable(Drawable drawable, String label) {
        if (drawable == null) {
            log("DRAWABLE " + label + " null");
            return;
        }
        Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
        inspectObject(drawable, label, 0, visited);
        if (drawable instanceof DrawableWrapper) {
            Drawable inner = ((DrawableWrapper) drawable).getDrawable();
            if (inner != null && inner != drawable) inspectObject(inner, label + ".wrapped", 1, visited);
        }
    }

    private static void inspectObject(Object object, String label, int depth, Set<Object> visited) {
        if (object == null || depth > 2 || !visited.add(object)) return;
        Class<?> type = object.getClass();
        log("OBJECT " + label + " class=" + type.getName()
                + (object instanceof Drawable ? " " + drawableSummary((Drawable) object) : ""));
        int emitted = 0;
        for (Class<?> c = type; c != null && c != Object.class && emitted < MAX_FIELDS_PER_OBJECT;
                c = c.getSuperclass()) {
            Field[] fields = c.getDeclaredFields();
            for (Field field : fields) {
                if (Modifier.isStatic(field.getModifiers()) || emitted >= MAX_FIELDS_PER_OBJECT) continue;
                try {
                    field.setAccessible(true);
                    Object value = field.get(object);
                    String fieldLabel = label + "." + c.getSimpleName() + "." + field.getName();
                    log("FIELD " + fieldLabel + " type=" + field.getType().getName()
                            + " value=" + valueSummary(value));
                    emitted++;
                    if (value instanceof Drawable && value != object) {
                        inspectObject(value, fieldLabel, depth + 1, visited);
                    } else if (value != null && depth < 2
                            && value.getClass().getName().startsWith("X.")
                            && !value.getClass().isArray()) {
                        inspectObject(value, fieldLabel, depth + 1, visited);
                    }
                } catch (Throwable t) {
                    log("FIELD " + c.getSimpleName() + "." + field.getName()
                            + " inaccessible=" + t.getClass().getSimpleName());
                    emitted++;
                }
            }
        }
    }

    private static String valueSummary(Object value) {
        if (value == null) return "null";
        if (value instanceof Drawable) return drawableSummary((Drawable) value);
        if (value instanceof int[]) return Arrays.toString((int[]) value);
        if (value instanceof long[]) return Arrays.toString((long[]) value);
        if (value instanceof boolean[]) return Arrays.toString((boolean[]) value);
        if (value.getClass().isArray()) return value.getClass().getComponentType().getName()
                + "[" + java.lang.reflect.Array.getLength(value) + "]";
        if (value instanceof Number || value instanceof Boolean || value instanceof CharSequence
                || value instanceof Enum) return String.valueOf(value);
        return value.getClass().getName() + "@"
                + Integer.toHexString(System.identityHashCode(value));
    }

    private static synchronized void log(String message) {
        if (logCount >= MAX_LOGS) return;
        logCount++;
        XposedBridge.log(TAG + ": " + message);
    }
}
