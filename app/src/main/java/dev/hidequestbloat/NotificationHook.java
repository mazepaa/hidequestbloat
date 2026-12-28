package dev.hidequestbloat;

import android.content.Context;
import android.view.View;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/** Enforces notification and clock visibility through the view lifecycle. */
final class NotificationHook {
    private static final String[] BUTTON_IDS = {
        "notifications_button_hit_target", "notifications_button",
        "notifications_icon", "notifications_badge_container",
        "notifications_badge", "notifications_badge_text",
        "notifications_premium_badge"
    };
    private static final String[] BADGE_IDS = {
        "notifications_badge", "notifications_badge_container",
        "notifications_badge_text"
    };
    private static final String STATUS_ID = "system_status_view";

    private static final class Ids {
        final String pkg;
        final int[] button;
        final int[] badge;
        final int status;

        Ids(View view, String pkg) {
            this.pkg = pkg;
            this.button = resolve(view, pkg, BUTTON_IDS);
            this.badge = resolve(view, pkg, BADGE_IDS);
            this.status = view.getResources().getIdentifier(STATUS_ID, "id", pkg);
        }

        private static int[] resolve(View view, String pkg, String[] names) {
            int[] ids = new int[names.length];
            for (int i = 0; i < names.length; i++) {
                ids[i] = view.getResources().getIdentifier(names[i], "id", pkg);
            }
            return ids;
        }

        static boolean contains(int[] ids, int id) {
            for (int candidate : ids) if (candidate != 0 && candidate == id) return true;
            return false;
        }
    }

    private static volatile boolean installed;
    private static volatile Ids cachedIds;

    private NotificationHook() {}

    static void install(ClassLoader classLoader) {
        if (installed) return;
        synchronized (NotificationHook.class) {
            if (installed) return;
            installed = true;
        }
        try {
            XposedBridge.hookAllMethods(View.class, "setVisibility", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof View) enforce((View) param.thisObject, false);
                }
            });
        } catch (Throwable error) {
            LogGate.log("NotificationHook: visibility enforcement unavailable: " + error);
        }
        try {
            XposedBridge.hookAllMethods(View.class, "onAttachedToWindow", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof View) enforce((View) param.thisObject, true);
                }
            });
        } catch (Throwable error) {
            LogGate.log("NotificationHook: attach enforcement unavailable: " + error);
        }
    }

    static void apply(View decor, String pkg, boolean hideButton, boolean hideBadge) {
        if (decor == null) return;
        if (hideButton) for (String id : BUTTON_IDS) set(decor, pkg, id);
        if (hideBadge) for (String id : BADGE_IDS) set(decor, pkg, id);
    }

    private static Ids idsFor(View view) {
        final String pkg = view.getContext().getPackageName();
        Ids ids = cachedIds;
        if (ids != null && ids.pkg.equals(pkg)) return ids;
        ids = new Ids(view, pkg);
        cachedIds = ids;
        return ids;
    }

    private static void enforce(View view, boolean attached) {
        final int id = view.getId();
        if (id == View.NO_ID) return;
        final Ids ids = idsFor(view);
        final Context context = view.getContext();
        if (Ids.contains(ids.button, id)) {
            boolean hide = Prefs.hideNotifications(context)
                    || (Ids.contains(ids.badge, id) && Prefs.hideNotificationBadge(context));
            if (hide && view.getVisibility() != View.GONE) view.setVisibility(View.GONE);
        } else if (attached && ids.status != 0 && id == ids.status) {
            ProfileHook.applyClockInset(view);
        }
    }

    private static void set(View root, String pkg, String name) {
        try {
            int id = root.getResources().getIdentifier(name, "id", pkg);
            if (id == 0) return;
            View view = root.findViewById(id);
            if (view != null && view.getVisibility() != View.GONE) view.setVisibility(View.GONE);
        } catch (Throwable error) {
            LogGate.log("NotificationHook: " + name + " failed: " + error);
        }
    }
}
