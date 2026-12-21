package dev.hidequestbloat;

import android.view.View;
import android.content.res.Resources;

/** Hides notification controls and the unread badge. */
final class NotificationHook {
    private static final String[] IDS = {
        "notifications_button_hit_target", "notifications_button",
        "notifications_icon", "notifications_badge_container",
        "notifications_badge", "notifications_badge_text",
        "notifications_premium_badge"
    };
    private NotificationHook() {}
    static void apply(View decor, String pkg, boolean hideButton, boolean hideBadge) {
        if (decor == null) return;
        if (hideButton) for (String id : IDS) set(decor, pkg, id);
        if (hideBadge) {
            set(decor, pkg, "notifications_badge");
            set(decor, pkg, "notifications_badge_container");
        }
    }
    private static void set(View root, String pkg, String name) {
        try {
            int id = root.getResources().getIdentifier(name, "id", pkg);
            if (id == 0) return;
            View v = root.findViewById(id);
            if (v != null && v.getVisibility() != View.GONE) v.setVisibility(View.GONE);
        } catch (Throwable t) { LogGate.log("NotificationHook: " + name + " failed: " + t); }
    }
}
