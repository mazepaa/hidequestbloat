package dev.hidequestbloat;

import android.view.View;

/** Hides the profile controls without removing the shared status row or its hit targets. */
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

        View photo = find(decor, pkg, "profile_photo");
        if (photo != null) {
            // Keep the CardView in the hierarchy: it may share the clock/notification
            // touch region. Remove only its painted profile background, not the view.
            clearProfileCardBackground(photo);
            hide(photo, "profile_photo");
        }
        for (String id : IDS) {
            View view = find(decor, pkg, id);
            if (view != null) hide(view, id);
        }
    }

    private static void clearProfileCardBackground(View photo) {
        android.view.ViewParent parentObject = photo.getParent();
        if (!(parentObject instanceof View) || parentObject == photo.getRootView()) return;
        View parent = (View) parentObject;
        String className = parent.getClass().getName().toLowerCase(java.util.Locale.ROOT);
        if (!className.contains("cardview")) return;
        try {
            java.lang.reflect.Method setter =
                    parent.getClass().getMethod("setCardBackgroundColor", int.class);
            setter.invoke(parent, android.graphics.Color.TRANSPARENT);
        } catch (Throwable unavailable) {
            try {
                parent.setBackgroundColor(android.graphics.Color.TRANSPARENT);
            } catch (Throwable error) {
                LogGate.log("ProfileHook: profile card background clear failed: " + error);
            }
        }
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
