package dev.hidequestbloat;

import android.view.View;

/** Hides the profile avatar while leaving status-pill sizing to Horizon. */
final class ProfileHook {
    private static final int VISIBILITY = View.GONE;
    private static final String[] IDS = {"profile_button", "profile_button_hit_target"};
    private ProfileHook() {}

    static void apply(View decor, String pkg) {
        if (decor == null) return;
        View status = findStatus(decor, pkg);
        if (status != null) {
            // Keep the SystemStatusView under Horizon's own measurement. Pinning the first
            // non-zero width can preserve a transient pre-layout width and clip the avatar.
            applyClockInset(status);
        }
        View photo = find(decor, pkg, "profile_photo");
        if (photo != null) {
            hide(photo, "profile_photo");
            // The avatar sits in its own non-clickable CardView background. Hiding
            // only the ImageView leaves an empty profile circle. Quick settings has
            // separate buttons, so the background can be removed safely as well.
            android.view.ViewParent parent = photo.getParent();
            if (parent instanceof View && parent != status) {
                hide((View) parent, "profile_avatar_card");
            }
        }
        for (String id : IDS) {
            View view = find(decor, pkg, id);
            if (view != null) hide(view, id);
        }
    }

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
}
