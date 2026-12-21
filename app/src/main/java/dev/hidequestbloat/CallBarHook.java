package dev.hidequestbloat;

import android.view.View;
import android.view.ViewGroup;

/** Clears only the call-banner backgrounds; text and controls remain available. */
final class CallBarHook {
    private static final String[] IDS = {
        "call_bar_root", "call_bar_container", "call_bar_view", "call_bar"
    };
    private CallBarHook() {}
    static void apply(View decor, String pkg) {
        if (decor == null) return;
        int cleared = 0;
        for (String name : IDS) {
            try {
                int id = decor.getResources().getIdentifier(name, "id", pkg);
                if (id == 0) continue;
                View root = decor.findViewById(id);
                if (root != null) cleared += clear(root, 0);
            } catch (Throwable t) { LogGate.log("CallBarHook: " + name + " failed: " + t); }
        }
        if (cleared > 0) LogGate.log("CallBarHook: cleared " + cleared + " backgrounds");
    }
    private static int clear(View view, int depth) {
        if (view == null || depth > 8) return 0;
        int count = 0;
        try {
            if (view.getBackground() != null) { view.setBackground(null); count++; }
        } catch (Throwable t) { LogGate.log("CallBarHook: background clear failed: " + t); }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) count += clear(group.getChildAt(i), depth + 1);
        }
        return count;
    }
}
