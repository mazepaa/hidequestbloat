package dev.hidequestbloat;

import android.view.View;
import android.view.ViewGroup;

/** Clears only the call-banner backgrounds; text and controls remain available. */
final class CallBarHook {
    // Verified against the target SystemUX.apk resource table.
    private static final String[] IDS = {
        "active_call_bar", "active_call_controls", "active_call_thumbnail_view",
        "active_call_button", "call_bar_root", "call_bar_container"
    };
    private CallBarHook() {}
    static void apply(View decor, String pkg) {
        if (decor == null) return;
        int hidden = 0;
        for (String name : IDS) {
            try {
                int id = decor.getResources().getIdentifier(name, "id", pkg);
                if (id == 0) continue;
                View root = decor.findViewById(id);
                if (root != null && root.getVisibility() != View.GONE) {
                    root.setVisibility(View.GONE);
                    hidden++;
                }
            } catch (Throwable t) {
                LogGate.log("CallBarHook: " + name + " failed: " + t);
            }
        }
        if (hidden > 0) LogGate.log("CallBarHook: hidden " + hidden + " active call view(s)");
    }
}
