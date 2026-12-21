package dev.hidequestbloat;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.os.BatteryManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

/** Owns battery icon visibility and the live, width-fitted percentage label. */
final class BatteryPercentHook {
    private static final String TAG = "HideQuestBloat";
    private static final int TAG_BATTERY_TEXT = 0x7ffa0207;
    private static final int TAG_STATUS_WIDTH = 0x7ffa0204;
    private static final String[] IDS_BATTERY_ICONS = {
        "battery_icon", "battery_fill", "battery_charging_bolt_icon",
        "battery_charging_bolt_outline"
    };
    private static final String ID_BATTERY_CONTAINER = "battery_icon_container";
    private static final String ID_STATUS_VIEW = "system_status_view";
    private static final int BATTERY_GAP_DP = 3;
    private static final int BATTERY_END_PAD_DP = 0;
    private static final int BATTERY_LOOSEN_DP = 0;
    private static int batteryFailLogs = 0;

    private BatteryPercentHook() {}
    static void apply(View decor, String pkg) {
        if (decor == null) return;
        try {
            if (Prefs.batteryPercent(decor.getContext()) || Prefs.hideBatteryIcon(decor.getContext())) {
                setupBattery(decor, pkg);
            }
        } catch (Throwable t) { logBatteryFailure(t); }
    }

private static final class BatteryState {
    final View[] views;
    final int[] widths;
    final boolean hideIcon;
    final View battery;
    final TextView percent;
    int textWidth;

    BatteryState(View[] views, int[] widths, boolean hideIcon,
                 View battery, TextView percent, int textWidth) {
        this.views = views;
        this.widths = widths;
        this.hideIcon = hideIcon;
        this.battery = battery;
        this.percent = percent;
        this.textWidth = textWidth;
    }
}

private static void logBatteryFailure(Throwable t) {
    if (batteryFailLogs++ < 3) LogGate.log(TAG + ": battery setup failed: " + t);
}

private static void setupBattery(View decor, String pkg) throws Throwable {
    View bat = findBatteryContainer(decor, pkg);
    if (bat == null) return;
    Context ctx = decor.getContext();
    boolean showPercent = Prefs.batteryPercent(ctx);
    boolean hideIcon = Prefs.hideBatteryIcon(ctx);
    if (!showPercent) {
        if (hideIcon) hideIds(decor, pkg, IDS_BATTERY_ICONS);
        return;
    }
    Object state = bat.getTag(TAG_BATTERY_TEXT);
    if (state instanceof BatteryState) {
        keepBatteryLayout((BatteryState) state, bat);
        return;
    }
    if (!(bat.getParent() instanceof ViewGroup) || bat.getLayoutParams() == null) return;
    BatteryState created = addBatteryPercent(decor, pkg, (ViewGroup) bat.getParent(), bat, hideIcon);
    if (created != null) {
        bat.setTag(TAG_BATTERY_TEXT, created);
        bindBatteryReceiver(ctx, (View) bat.getParent(), created);
    }
}

private static void keepBatteryLayout(BatteryState s, View bat) {
    for (int i = 0; i < s.views.length; i++) {
        View x = s.views[i];
        ViewGroup.LayoutParams xl = x.getLayoutParams();
        if (xl != null && xl.width != s.widths[i]) {
            xl.width = s.widths[i];
            x.setLayoutParams(xl);
        }
    }
    if (s.hideIcon && bat.getVisibility() != View.INVISIBLE) bat.setVisibility(View.INVISIBLE);
}

private static BatteryState addBatteryPercent(View decor, String pkg, ViewGroup parent,
                                              View bat, boolean hideIcon) throws Throwable {
    Context ctx = bat.getContext();
    float density = bat.getResources().getDisplayMetrics().density;
    ViewGroup.LayoutParams blp = bat.getLayoutParams();
    if (bat.getId() == View.NO_ID) bat.setId(View.generateViewId());
    int batId = bat.getId();

    // The constraint fields of the obfuscated LayoutParams have no stable names, so they are
    // told apart by what they point at: an ImageView is the start anchor, the plain View
    // (the status pill) is the end anchor, anything else is the top/bottom hit target.
    java.lang.reflect.Field fStart = null;
    java.lang.reflect.Field fEnd = null;
    java.util.List<java.lang.reflect.Field> fVert = new java.util.ArrayList<>();
    View pill = null;
    View hit = null;
    StringBuilder cons = new StringBuilder();
    for (java.lang.reflect.Field f : blp.getClass().getDeclaredFields()) {
        if (f.getType() != int.class || java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
        f.setAccessible(true);
        int v = f.getInt(blp);
        if (v <= 0x01000000) continue; // too small to be a resource id
        View t = parent.findViewById(v);
        if (t == null || t == bat) continue;
        cons.append(f.getName()).append("->").append(t.getClass().getSimpleName()).append(' ');
        if (t instanceof android.widget.ImageView) {
            fStart = f;
        } else if (t.getClass() == View.class) {
            fEnd = f;
            pill = t;
        } else {
            fVert.add(f);
            hit = t;
        }
    }
    if (fStart == null || fEnd == null || fVert.isEmpty()) {
        if (batteryFailLogs++ < 3) {
            LogGate.log(TAG + ": battery constraints not recognised, nothing changed: "
                    + blp.getClass().getName() + " " + cons);
        }
        return null;
    }

    TextView time = findTime(parent);
    TextView pct = new TextView(ctx);
    pct.setId(View.generateViewId());
    pct.setSingleLine(true);
    pct.setIncludeFontPadding(false);
    if (time != null) {
        pct.setTextColor(time.getTextColors());
        pct.setTypeface(time.getTypeface());
        pct.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, time.getTextSize() * 0.85f);
    } else {
        pct.setTextColor(Color.WHITE);
        pct.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12);
    }
    int gap = Math.round(BATTERY_GAP_DP * density);
    int padPx = Math.round(2 * density);
    pct.setPadding(padPx, 0, padPx, 0);
    // Start with the compact two-digit footprint. The width is adjusted to the live value
    // when the sticky battery broadcast arrives (for example 9% uses less room than 100%).
    pct.setText("0%");
    int textW = (int) Math.ceil(pct.getPaint().measureText("0%")) + 2 * padPx;
    pct.setMinWidth(textW);

    java.lang.reflect.Constructor<?> ctor = blp.getClass().getConstructor(int.class, int.class);
    ViewGroup.MarginLayoutParams plp = (ViewGroup.MarginLayoutParams) ctor.newInstance(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    fStart.setInt(plp, batId);
    fEnd.setInt(plp, fEnd.getInt(blp));
    for (java.lang.reflect.Field f : fVert) f.setInt(plp, f.getInt(blp));

    // The text sits between the battery and the pill end; the battery's end margin grows by the
    // room the text needs, so the icon stays where it was.
    int extra = textW + gap;
    int endPad = Math.round(BATTERY_END_PAD_DP * density);
    ViewGroup.MarginLayoutParams bm = (ViewGroup.MarginLayoutParams) blp;
    int oldEndMargin = bm.getMarginEnd();
    plp.setMarginStart(gap);
    plp.setMarginEnd(endPad);
    bm.setMarginEnd(oldEndMargin + extra + endPad);

    // Hide the icon by shrinking it to 1 px; the pill gets narrower by the same amount.
    int iconW = blp.width > 0 ? blp.width : bat.getWidth();
    int iconCut = hideIcon ? Math.max(0, iconW - 1) : 0;
    if (hideIcon && iconCut > 0) {
        blp.width = 1;
        bat.setVisibility(View.INVISIBLE);
    }

    parent.addView(pct, plp);
    pct.setLayoutParams(plp); // resolves start/end for the layout direction
    bat.setLayoutParams(blp);
    // Widen the pill, the hit target and the status row (the ones with a fixed width) by the
    // text, so the percentage is inside the pill instead of sticking out of it.
    View status = findStatusView(decor, pkg);
    int grow = extra + Math.round(BATTERY_LOOSEN_DP * density);
    java.util.List<View> vs = new java.util.ArrayList<>();
    java.util.List<Integer> ws = new java.util.ArrayList<>();
    java.util.Set<View> seen = java.util.Collections.newSetFromMap(
            new java.util.IdentityHashMap<View, Boolean>());
    for (View x : new View[]{pill, hit, parent, status}) {
        if (x == null || !seen.add(x)) continue;
        ViewGroup.LayoutParams xl = x.getLayoutParams();
        if (xl == null || xl.width <= 0) continue;
        int want = xl.width + grow - iconCut;
        xl.width = want;
        x.setLayoutParams(xl);
        // pinStatusWidth() restores this width on every pass; keep it in step.
        if (x == status || x.getTag(TAG_STATUS_WIDTH) instanceof Integer) {
            x.setTag(TAG_STATUS_WIDTH, want);
        }
        vs.add(x);
        ws.add(want);
    }
    int[] widths = new int[ws.size()];
    for (int i = 0; i < widths.length; i++) widths[i] = ws.get(i);

    LogGate.log(TAG + ": battery percentage added (initial text " + textW
            + "px, widened " + vs.size() + " view(s) by " + (grow - iconCut)
            + "px) " + cons);
    return new BatteryState(vs.toArray(new View[0]), widths,
            hideIcon && iconCut > 0, bat, pct, textW);
}

private static TextView findTime(ViewGroup root) {
    TextView first = null;
    for (int i = 0; i < root.getChildCount(); i++) {
        View c = root.getChildAt(i);
        if (!(c instanceof TextView)) continue;
        CharSequence t = ((TextView) c).getText();
        if (t == null || t.length() == 0) continue;
        if (t.toString().indexOf(':') >= 0) return (TextView) c;
        if (first == null) first = (TextView) c;
    }
    return first;
}

private static void bindBatteryReceiver(Context context, View anchor, final BatteryState state) {
    final Context appContext = context.getApplicationContext();
    final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            updateBatteryText(state, intent);
        }
    };
    final IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
    final boolean[] registered = {false};
    final Runnable register = new Runnable() {
        @Override public void run() {
            if (registered[0]) return;
            try {
                Intent initial = appContext.registerReceiver(receiver, filter);
                registered[0] = true;
                updateBatteryText(state, initial);
            } catch (Throwable t) {
                LogGate.log(TAG + ": battery receiver registration failed: " + t);
            }
        }
    };
    anchor.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
        @Override public void onViewAttachedToWindow(View view) {
            register.run();
        }

        @Override public void onViewDetachedFromWindow(View view) {
            if (!registered[0]) return;
            try {
                appContext.unregisterReceiver(receiver);
            } catch (Throwable t) {
                LogGate.log(TAG + ": battery receiver cleanup failed: " + t);
            } finally {
                registered[0] = false;
            }
        }
    });
    if (anchor.isAttachedToWindow()) register.run();
}

private static void updateBatteryText(BatteryState state, Intent intent) {
    if (intent == null || state == null || state.percent == null) return;
    int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
    int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
    if (level < 0 || scale <= 0) return;

    TextView pct = state.percent;
    String text = (level * 100 / scale) + "%";
    if (!text.contentEquals(pct.getText())) pct.setText(text);

    int pad = pct.getPaddingLeft() + pct.getPaddingRight();
    int wanted = (int) Math.ceil(pct.getPaint().measureText(text)) + pad;
    if (wanted == state.textWidth) return;

    int delta = wanted - state.textWidth;
    state.textWidth = wanted;
    pct.setMinWidth(wanted);

    // Keep every surrounding fixed-width container in sync with the actual label width.
    for (int i = 0; i < state.views.length; i++) {
        View view = state.views[i];
        ViewGroup.LayoutParams lp = view.getLayoutParams();
        if (lp == null || lp.width <= 0) continue;
        int width = lp.width + delta;
        lp.width = width;
        view.setLayoutParams(lp);
        state.widths[i] = width;
        if (view.getTag(TAG_STATUS_WIDTH) instanceof Integer) {
            view.setTag(TAG_STATUS_WIDTH, width);
        }
    }

    // The battery's end margin creates the space between the icon and the percentage.
    ViewGroup.LayoutParams batteryParams = state.battery.getLayoutParams();
    if (batteryParams instanceof ViewGroup.MarginLayoutParams) {
        ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) batteryParams;
        margins.setMarginEnd(margins.getMarginEnd() + delta);
        state.battery.setLayoutParams(margins);
    }
    LogGate.log(TAG + ": battery label width adjusted by " + delta
            + "px for " + text);
}

private static View findBatteryContainer(View decor, String pkg) {
    View byId = findById(decor, pkg, ID_BATTERY_CONTAINER);
    if (byId != null) return byId;
    View status = findStatusView(decor, pkg);
    if (!(status instanceof ViewGroup)) return null;
    View found = findBatteryContainerByShape((ViewGroup) status);
    if (found != null) {
        LogGate.log(TAG + ": battery container found by layout structure");
    }
    return found;
}

private static View findStatusView(View decor, String pkg) {
    View byId = findById(decor, pkg, ID_STATUS_VIEW);
    if (byId != null) return byId;
    return findViewByClassName(decor,
            "com.oculus.panelapp.anytimeui.bar.status.SystemStatusView");
}

private static View findViewByClassName(View root, String className) {
    if (root == null) return null;
    if (className.equals(root.getClass().getName())) return root;
    if (!(root instanceof ViewGroup)) return null;
    ViewGroup group = (ViewGroup) root;
    for (int i = 0; i < group.getChildCount(); i++) {
        View found = findViewByClassName(group.getChildAt(i), className);
        if (found != null) return found;
    }
    return null;
}

private static View findBatteryContainerByShape(ViewGroup root) {
    for (int i = 0; i < root.getChildCount(); i++) {
        View child = root.getChildAt(i);
        if (child instanceof ViewGroup
                && child.getClass().getName().endsWith("ConstraintLayout")) {
            ViewGroup candidate = (ViewGroup) child;
            int images = 0;
            for (int j = 0; j < candidate.getChildCount(); j++) {
                if (candidate.getChildAt(j) instanceof android.widget.ImageView) images++;
            }
            if (images >= 3) return candidate;
        }
        if (child instanceof ViewGroup) {
            View nested = findBatteryContainerByShape((ViewGroup) child);
            if (nested != null) return nested;
        }
    }
    return null;
}

private static View findById(View root, String pkg, String name) {
    try {
        int id = root.getResources().getIdentifier(name, "id", pkg);
        return id == 0 ? null : root.findViewById(id);
    } catch (Throwable t) { LogGate.log(TAG + ": find " + name + " failed: " + t); return null; }
}
private static void hideIds(View root, String pkg, String[] ids) {
    for (String id : ids) {
        View view = findById(root, pkg, id);
        if (view != null && view.getVisibility() != View.GONE) view.setVisibility(View.GONE);
    }
}
}
