package dev.hidequestbloat;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/** Temporary activity view-tree/background diagnostics for Horizon OS. */
final class Diag {
    private static final String TAG = "HideQuestBloat";
    private static final int MAX_DEPTH = 30;
    private static final int MAX_LINES = 500;
    private static final long THROTTLE_MS = 3000;
    private static boolean installed;
    private static final java.util.Map<String, Long> LAST = new java.util.HashMap<>();

    private Diag() {}

    static synchronized void install(final String pkg) {
        if (installed) return;
        installed = true;
        try {
            XposedBridge.hookAllMethods(Instrumentation.class, "callActivityOnResume",
                    new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                if (param.args == null || param.args.length == 0
                                        || !(param.args[0] instanceof Activity)) return;
                                onResume((Activity) param.args[0], pkg);
                            } catch (Throwable t) {
                                log("DIAG resume failed: " + t);
                            }
                        }
                    });
            log("DIAG installed in " + pkg);
        } catch (Throwable t) {
            log("DIAG install failed: " + t);
        }
    }

    private static void onResume(final Activity act, final String pkg) {
        if (act.getWindow() == null) return;
        final String cls = act.getClass().getName();
        long now = android.os.SystemClock.uptimeMillis();
        synchronized (LAST) {
            Long last = LAST.get(cls);
            if (last != null && now - last < THROTTLE_MS) return;
            LAST.put(cls, now);
        }
        final View decor = act.getWindow().getDecorView();
        log("DIAG resume " + pkg + " " + cls + " decorBg=" + desc(decor.getBackground())
                + " size=" + decor.getWidth() + "x" + decor.getHeight());
        dump(decor, cls, "now");
        decor.postDelayed(new Runnable() {
            @Override public void run() { dump(decor, cls, "+400ms"); }
        }, 400);
    }

    private static void dump(View decor, String cls, String when) {
        try {
            int[] lines = {0};
            log("DIAG --- tree " + cls + " (" + when + ") ---");
            walk(decor, 0, lines);
            log("DIAG --- end " + cls + " (" + lines[0] + " lines) ---");
        } catch (Throwable t) {
            log("DIAG dump failed: " + t);
        }
    }

    private static void walk(View v, int depth, int[] lines) {
        if (v == null || depth > MAX_DEPTH || lines[0] >= MAX_LINES) return;
        lines[0]++;
        StringBuilder sb = new StringBuilder("DIAG ");
        for (int i = 0; i < depth; i++) sb.append(' ');
        sb.append(v.getClass().getName()).append(" id=").append(idName(v))
                .append(" vis=").append(vis(v.getVisibility()))
                .append(' ').append(v.getWidth()).append('x').append(v.getHeight());
        String bg = desc(v.getBackground());
        if (!bg.isEmpty()) sb.append(" bg=").append(bg);
        if (v instanceof ImageView) {
            String src = desc(((ImageView) v).getDrawable());
            if (!src.isEmpty()) sb.append(" src=").append(src);
        }
        log(sb.toString());
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) walk(g.getChildAt(i), depth + 1, lines);
        }
    }

    private static String desc(Drawable d) {
        if (d == null) return "";
        try {
            if (d instanceof ColorDrawable) return String.format("#%08X", ((ColorDrawable) d).getColor());
            if (d instanceof GradientDrawable) {
                int[] colors = ((GradientDrawable) d).getColors();
                StringBuilder sb = new StringBuilder("gradient[");
                if (colors != null) for (int c : colors) sb.append(String.format("#%08X ", c));
                return sb.append(']').toString();
            }
            if (d instanceof BitmapDrawable) return "bitmap" + d.getIntrinsicWidth() + "x" + d.getIntrinsicHeight();
        } catch (Throwable ignored) { }
        return d.getClass().getSimpleName();
    }

    private static String idName(View v) {
        int id = v.getId();
        if (id == View.NO_ID) return "-";
        try { return v.getResources().getResourceEntryName(id); }
        catch (Throwable t) { return "?"; }
    }

    private static String vis(int v) {
        return v == View.VISIBLE ? "V" : v == View.INVISIBLE ? "I" : v == View.GONE ? "G" : "?";
    }

    private static void log(String s) {
        Log.i(TAG, s);
        XposedBridge.log(TAG + ": " + s);
    }
}
