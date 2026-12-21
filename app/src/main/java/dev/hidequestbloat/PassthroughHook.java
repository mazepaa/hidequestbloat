package dev.hidequestbloat;

import android.view.View;

/** Hides the passthrough / MR-VR switcher control. */
final class PassthroughHook {
    private static final String[] IDS = {
        "mrvr_switcher_button_hit_target", "mrvr_switcher_button", "mrvr_switcher_icon"
    };
    private PassthroughHook() {}
    static void apply(View decor, String pkg) {
        if (decor == null) return;
        for (String name : IDS) {
            try {
                int id = decor.getResources().getIdentifier(name, "id", pkg);
                if (id == 0) continue;
                View view = decor.findViewById(id);
                if (view != null && view.getVisibility() != View.GONE) view.setVisibility(View.GONE);
            } catch (Throwable t) { LogGate.log("PassthroughHook: " + name + " failed: " + t); }
        }
    }
}
