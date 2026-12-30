package dev.hidequestbloat;

import android.view.View;
import android.view.ViewGroup;
import de.robv.android.xposed.XposedBridge;

/** Hides the profile avatar while preserving the original status-pill width and inset. */
final class ProfileHook {
    private static final int TAG_STATUS_WIDTH = 0x7ffa0204;
    private static final int TAG_STATUS_LAYOUT_GUARD = 0x7ffa02b2;
    private static final int TAG_STATUS_REPAIR_PENDING = 0x7ffa02b3;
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
        if (status != null) {
            ensureStatusLayoutGuard(status);
            relayoutStatusSoon(status);
        }
    }

    /** Watches every status layout and repairs a compact wrap_content measurement. */
    static void ensureStatusLayoutGuard(final View status) {
        if (!(status instanceof ViewGroup)) return;
        if (status.getTag(TAG_STATUS_LAYOUT_GUARD) instanceof View.OnLayoutChangeListener) return;
        View.OnLayoutChangeListener listener = new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                    int oldL, int oldT, int oldR, int oldB) {
                if (v instanceof ViewGroup
                        && statusSpacingSquished((ViewGroup) v)) {
                    scheduleStatusRepair(v);
                }
            }
        };
        status.addOnLayoutChangeListener(listener);
        status.setTag(TAG_STATUS_LAYOUT_GUARD, listener);
        if (statusSpacingSquished((ViewGroup) status)) scheduleStatusRepair(status);
    }

    private static void scheduleStatusRepair(final View status) {
        if (status.getTag(TAG_STATUS_REPAIR_PENDING) != null) return;
        status.setTag(TAG_STATUS_REPAIR_PENDING, Boolean.TRUE);
        status.post(new Runnable() {
            @Override public void run() {
                try {
                    ViewGroup group = (ViewGroup) status;
                    if (statusSpacingSquished(group)) {
                        int width = group.getWidth();
                        int height = group.getHeight();
                        ViewGroup.LayoutParams lp = group.getLayoutParams();
                        int lpBefore = lp == null ? -1 : lp.width;
                        int naturalWidth = width;
                        if (height > 0) {
                            group.forceLayout();
                            group.measure(View.MeasureSpec.makeMeasureSpec(0,
                                    View.MeasureSpec.UNSPECIFIED),
                                    View.MeasureSpec.makeMeasureSpec(height,
                                    View.MeasureSpec.EXACTLY));
                            naturalWidth = group.getMeasuredWidth();
                        }
                        int targetWidth = naturalWidth > width && naturalWidth <= width * 2
                                ? naturalWidth : width;
                        String pkg = group.getContext().getPackageName();
                        View quickButton = find(group, pkg, "quick_settings_button");
                        View quickHit = find(group, pkg, "quick_settings_button_hit_target");
                        int quickButtonLp = quickButton == null || quickButton.getLayoutParams() == null
                                ? -1 : quickButton.getLayoutParams().width;
                        int quickHitLp = quickHit == null || quickHit.getLayoutParams() == null
                                ? -1 : quickHit.getLayoutParams().width;
                        int desiredQuickWidth = Math.max(0, width - 206);
                        if (desiredQuickWidth > 0) {
                            setWidth(quickButton, desiredQuickWidth);
                            setWidth(quickHit, desiredQuickWidth);
                        }
                        XposedBridge.log("HideQuestBloat: ProfileHook: repairing squished status at width="
                                + width + " natural=" + naturalWidth + " lpBefore=" + lpBefore
                                + " qLpBefore=" + quickButtonLp + "/" + quickHitLp
                                + " qTarget=" + desiredQuickWidth);
                        if (targetWidth > 0 && height > 0) {
                            if (lp != null && lp.width != targetWidth) {
                                lp.width = targetWidth;
                                group.setLayoutParams(lp);
                            }
                            group.forceLayout();
                            group.measure(View.MeasureSpec.makeMeasureSpec(targetWidth,
                                    View.MeasureSpec.EXACTLY),
                                    View.MeasureSpec.makeMeasureSpec(height,
                                    View.MeasureSpec.EXACTLY));
                            group.layout(group.getLeft(), group.getTop(),
                                    group.getLeft() + targetWidth, group.getTop() + height);
                            View time = find(group, pkg, "system_time");
                            View wifi = find(group, pkg, "wifi_icon");
                            View battery = find(group, pkg, "battery_icon_container");
                            XposedBridge.log("HideQuestBloat: ProfileHook: repaired gaps="
                                    + (time != null && wifi != null
                                    ? (wifi.getLeft() - time.getRight()) : -1) + "/"
                                    + (wifi != null && battery != null
                                    ? (battery.getLeft() - wifi.getRight()) : -1)
                                    + " qW=" + (quickButton == null ? -1 : quickButton.getWidth()));
                        }
                    }
                } catch (Throwable error) {
                    LogGate.log("ProfileHook: status repair failed: " + error);
                } finally {
                    status.setTag(TAG_STATUS_REPAIR_PENDING, null);
                }
            }
        });
    }

    private static boolean statusSpacingSquished(ViewGroup status) {
        try {
            String pkg = status.getContext().getPackageName();
            View time = find(status, pkg, "system_time");
            View wifi = find(status, pkg, "wifi_icon");
            View battery = find(status, pkg, "battery_icon_container");
            if (time == null || wifi == null || battery == null) return false;
            return wifi.getLeft() < time.getRight() + 4
                    || battery.getLeft() < wifi.getRight() + 4;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Hiding the profile changes the status ConstraintLayout's content width. The host
     * sometimes lays the children out with the compact (zero-gap) measurement and then
     * pins the view to its final width without measuring the children again. Request
     * another pass now and a couple of short follow-ups so the clock, Wi-Fi and battery
     * settle with their normal gaps instead of staying squished until a later redraw.
     */
    static void relayoutStatusSoon(final View status) {
        if (status == null) return;
        try {
            status.requestLayout();
            status.post(new Runnable() {
                @Override public void run() {
                    status.requestLayout();
                    status.postDelayed(new Runnable() {
                        @Override public void run() { status.requestLayout(); }
                    }, 64L);
                }
            });
        } catch (Throwable t) {
            LogGate.log("ProfileHook: status relayout failed: " + t);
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
