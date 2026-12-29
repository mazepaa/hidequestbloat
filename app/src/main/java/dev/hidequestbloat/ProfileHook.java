package dev.hidequestbloat;

import android.view.View;

/** Hides the profile avatar while preserving the original status-pill width and inset. */
final class ProfileHook {
    private static final int TAG_STATUS_WIDTH = 0x7ffa0204;
    private static final int VISIBILITY = View.GONE;
    private static final int FALLBACK_INSET_DP = 10;
    private static final String[] IDS = {"profile_button", "profile_button_hit_target"};
    private ProfileHook() {}

    static void apply(View decor, String pkg) {
        if (decor == null) return;
        View status = findStatus(decor, pkg);
        if (status != null) {
            Object saved = status.getTag(TAG_STATUS_WIDTH);
            if (saved instanceof Integer) setWidth(status, (Integer) saved);
            else if (status.getWidth() > 0) {
                status.setTag(TAG_STATUS_WIDTH, status.getWidth());
                setWidth(status, status.getWidth());
            }
            int dp = Prefs.dockInset(decor.getContext());
            if (dp <= 0) dp = FALLBACK_INSET_DP;
            float inset = dp * decor.getResources().getDisplayMetrics().density;
            if (Math.abs(status.getTranslationX() - inset) > .5f) status.setTranslationX(inset);
        }
        // Hide the profile-side hit-target wrapper that can overlap the status controls.
        hideProfileContainer(decor, pkg);

        View photo = find(decor, pkg, "profile_photo");
        if (photo != null) {
            View parent = photo.getParent() instanceof View ? (View) photo.getParent() : null;
            if (parent != null && parent != decor
                    && parent.getClass().getName().toLowerCase().contains("cardview")) {
                hide(parent, "profile card");
            }
            hide(photo, "profile_photo");
        }
        for (String id : IDS) {
            View view = find(decor, pkg, id);
            if (view != null) hide(view, id);
        }
    }

    private static void hideProfileContainer(View decor, String pkg) {
        View profile = find(decor, pkg, "profile_button");
        if (profile == null) profile = find(decor, pkg, "profile_photo");
        if (profile == null) return;

        View status = findStatus(decor, pkg);
        View current = profile;
        for (int depth = 0; depth < 10; depth++) {
            android.view.ViewParent parentObject = current.getParent();
            if (!(parentObject instanceof android.view.ViewGroup)) return;
            android.view.ViewGroup parent = (android.view.ViewGroup) parentObject;

            // Never hide an ancestor that contains the clock/notification status row.
            if (status != null && isDescendant(status, current)) return;

            // Hide only the profile-side branch at the first shared status-row ancestor.
            if (status != null && isDescendant(status, parent)) {
                hide(current, "profile hit-target container");
                return;
            }
            if (parent == decor) return;
            current = parent;
        }
    }

    private static boolean isDescendant(View child, View ancestor) {
        if (child == null || ancestor == null) return false;
        View current = child;
        while (current != null) {
            if (current == ancestor) return true;
            android.view.ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    private static View findStatus(View decor, String pkg) {
        View byId = find(decor, pkg, "system_status_view");
        if (byId != null) return byId;
        return findClass(decor, "com.oculus.panelapp.anytimeui.bar.status.SystemStatusView");
    }
    private static View findClass(View root, String name) {
        if (root == null) return null;
        if (name.equals(root.getClass().getName())) return root;
        if (!(root instanceof android.view.ViewGroup)) return null;
        android.view.ViewGroup group = (android.view.ViewGroup) root;
        for (int i=0;i<group.getChildCount();i++) {
            View found = findClass(group.getChildAt(i), name);
            if (found != null) return found;
        }
        return null;
    }
    private static View find(View root, String pkg, String name) {
        try {
            int id = root.getResources().getIdentifier(name, "id", pkg);
            return id == 0 ? null : root.findViewById(id);
        } catch (Throwable t) { LogGate.log("ProfileHook: find " + name + " failed: " + t); return null; }
    }
    private static void hide(View view, String name) {
        try {
            if (view.getVisibility() != VISIBILITY) view.setVisibility(VISIBILITY);
        } catch (Throwable t) { LogGate.log("ProfileHook: hide " + name + " failed: " + t); }
    }
    private static void setWidth(View view, int width) {
        try {
            android.view.ViewGroup.LayoutParams lp = view.getLayoutParams();
            if (lp != null && lp.width != width) { lp.width = width; view.setLayoutParams(lp); }
        } catch (Throwable t) { LogGate.log("ProfileHook: width pin failed: " + t); }
    }

    /** Clock inset shared with the dock geometry, dp to px inside SystemUX. */
    static float clockInsetPx(android.content.Context context) {
        if (context == null || !"com.oculus.systemux".equals(context.getPackageName())
                || !DockLibraryHook.nativeCoreAvailable()) return 0f;
        int dp = Prefs.dockInset(context);
        return dp * context.getResources().getDisplayMetrics().density;
    }

    static void applyClockInset(View status) {
        final float inset = clockInsetPx(status.getContext());
        if (inset > 0f && Math.abs(status.getTranslationX() - inset) > .5f) {
            status.setTranslationX(inset);
        }
    }
}
