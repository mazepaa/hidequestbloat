package dev.hidequestbloat;

import android.view.View;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/** Hides notification controls and keeps the unread badge hidden when Horizon rebinds it. */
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
    private static volatile boolean installed;
    private static volatile String cachedPackage = "";
    private static volatile int[] cachedBadgeIds = new int[0];

    private NotificationHook() {}

    static void install(ClassLoader classLoader) {
        if (installed) return;
        synchronized (NotificationHook.class) {
            if (installed) return;
            installed = true;
        }

        XC_MethodHook enforceBadge = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (param.thisObject instanceof View) {
                    hideBadgeIfNeeded((View) param.thisObject);
                }
            }
        };
        try {
            XposedBridge.hookAllMethods(View.class, "setVisibility", enforceBadge);
        } catch (Throwable error) {
            LogGate.log("NotificationHook: visibility enforcement unavailable: " + error);
        }
        try {
            XposedBridge.hookAllMethods(View.class, "onAttachedToWindow", enforceBadge);
        } catch (Throwable error) {
            LogGate.log("NotificationHook: attach enforcement unavailable: " + error);
        }
    }

    static void apply(View decor, String pkg, boolean hideButton, boolean hideBadge) {
        if (decor == null) return;
        if (hideButton) for (String id : BUTTON_IDS) set(decor, pkg, id);
        if (hideBadge) {
            set(decor, pkg, "notifications_badge");
            set(decor, pkg, "notifications_badge_container");
            set(decor, pkg, "notifications_badge_text");
        }
    }

    private static void hideBadgeIfNeeded(View view) {
        if (view == null || view.getId() == View.NO_ID || !isBadgeId(view)) return;
        if (!Prefs.hideNotificationBadge(view.getContext())) return;
        if (view.getVisibility() != View.GONE) view.setVisibility(View.GONE);
    }

    private static boolean isBadgeId(View view) {
        String pkg = view.getContext().getPackageName();
        int[] ids = cachedBadgeIds;
        if (!pkg.equals(cachedPackage)) {
            synchronized (NotificationHook.class) {
                if (!pkg.equals(cachedPackage)) {
                    int[] resolved = new int[BADGE_IDS.length];
                    for (int i = 0; i < BADGE_IDS.length; i++) {
                        resolved[i] = view.getResources().getIdentifier(BADGE_IDS[i], "id", pkg);
                    }
                    cachedBadgeIds = resolved;
                    cachedPackage = pkg;
                    ids = resolved;
                } else {
                    ids = cachedBadgeIds;
                }
            }
        }
        int id = view.getId();
        for (int candidate : ids) if (candidate != 0 && candidate == id) return true;
        return false;
    }

    private static void set(View root, String pkg, String name) {
        try {
            int id = root.getResources().getIdentifier(name, "id", pkg);
            if (id == 0) return;
            View view = root.findViewById(id);
            if (view != null && view.getVisibility() != View.GONE) {
                view.setVisibility(View.GONE);
            }
        } catch (Throwable error) {
            LogGate.log("NotificationHook: " + name + " failed: " + error);
        }
    }
}
