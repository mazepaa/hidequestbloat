package dev.hidequestbloat;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Instrumentation;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Parcelable;
import android.content.res.Resources;
import android.graphics.Color;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.TextView;

import java.lang.ref.WeakReference;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Hooks selected Horizon OS dock and pause-card views by resource id. */
public final class QuestHooks {

    private static final String TAG = "HideQuestBloat";
    private static final String PKG_SYSTEMUX = "com.oculus.systemux";
    private static final String PKG_VRSHELL = "com.oculus.vrshell";

    /**
     * Call-banner view ids. The active-task-bar CALL item is intentionally excluded.
     * Each candidate is resolved by resource name; missing ids are safely ignored.
     */


    // Fallback if the tuning value is unreadable; Prefs.dockInset is the live value.

    private static final int TAG_HIDDEN = 0x7ffa0201;
    private static final int TAG_LAYOUT = 0x7ffa0203;
    private static final int TAG_STATUS_WIDTH = 0x7ffa0204;
    // A module classloader may be shared across more than one target package. Track each
    // package independently so loading VrShell cannot suppress SystemUX hook installation.
    private static final java.util.Set<String> INSTALLED_PACKAGES =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());
    // One physical hold can reach performLongClick on both the icon child and its parent.
    // Debounce at the Library root so one hold can invoke the stock action only once.
    // Track the actual touch stream as a fallback: some Horizon dock builds do not dispatch
    // View.performLongClick even when the Library target is long-clickable.
    // A short deferred single tap lets us distinguish a double tap without changing
    // the existing Library / Lightning actions. Long press remains handled separately.
    // Re-enter View.performClick() once to let Horizon's original listener run without
    // intercepting our own replay.
    private QuestHooks() {}

    static boolean isTarget(String pkg) {
        return PKG_SYSTEMUX.equals(pkg) || PKG_VRSHELL.equals(pkg);
    }

    /** Called once for com.oculus.systemux / com.oculus.vrshell when the package is loaded. */
    public static void install(final XC_LoadPackage.LoadPackageParam lpparam) {
        final String pkg = lpparam.packageName;
        XposedBridge.log(TAG + ": install entry package=" + pkg
                + " process=" + lpparam.processName
                + " classLoader=" + String.valueOf(lpparam.classLoader));
        synchronized (QuestHooks.class) {
            if (!INSTALLED_PACKAGES.add(pkg)) {
                XposedBridge.log(TAG + ": hooks already installed for package=" + pkg
                        + " process=" + lpparam.processName);
                return;
            }
        }

        XC_MethodHook resume = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                onResume(param, pkg);
            }
        };

        // Instrumentation catches every resume even when an activity overrides onResume without
        // calling super; the Activity hook is a fallback for ROMs that skip instrumentation.
        //
        // XposedBridge.hookAllMethods is used instead of XposedHelpers.findAndHookMethod on
        // purpose: some LSPosed/Vector builds expose an obfuscated XposedHelpers that lacks the
        // (Class, String, Object...) overload, which made the hooks die with NoSuchMethodError.
        // hookAllMethods is the same call the framework itself uses and is present in every build.
        try {
            java.util.Set<XC_MethodHook.Unhook> hooks =
                    XposedBridge.hookAllMethods(Instrumentation.class, "callActivityOnResume", resume);
            LogGate.log(TAG + ": instrumentation hooks=" + (hooks == null ? 0 : hooks.size())
                    + " for " + pkg);
        } catch (Throwable t) {
            LogGate.log(TAG + ": instrumentation hook failed for " + pkg + ": " + t);
        }
        try {
            java.util.Set<XC_MethodHook.Unhook> hooks =
                    XposedBridge.hookAllMethods(Activity.class, "onResume", resume);
            LogGate.log(TAG + ": activity hooks=" + (hooks == null ? 0 : hooks.size())
                    + " for " + pkg);
        } catch (Throwable t) {
            LogGate.log(TAG + ": activity hook failed for " + pkg + ": " + t);
        }
        if (PKG_SYSTEMUX.equals(pkg)) {
            DockLibraryHook.install(lpparam);
            PauseCardHook.install(lpparam.classLoader);
        }
    }

    /** Single package-level installation boundary for the combined Dock + Library feature. */


    /** Applies the Library action as part of the shared Dock + Library feature. */


    /** Drops browser/store/messenger/share from the dynamic pinned apps JSON before the dock parses it. */
    private static void onResume(XC_MethodHook.MethodHookParam param, String pkg) {
        try {
            Activity act = activityOf(param);
            if (act == null || act.getWindow() == null) return;
            if (!pkg.equals(act.getPackageName())) return;
            final View decor = act.getWindow().getDecorView();
            if (decor == null) return;
            final String packageName = pkg;
            decor.post(new Runnable() {
                @Override public void run() {
                    try {
                        apply(decor, packageName);
                    } catch (Throwable t) {
                        LogGate.log(TAG + ": apply failed: " + t);
                    }
                }
            });
        } catch (Throwable t) {
            LogGate.log(TAG + ": resume hook failed: " + t);
        }
    }

    private static Activity activityOf(XC_MethodHook.MethodHookParam param) {
        if (param.thisObject instanceof Activity) return (Activity) param.thisObject;
        if (param.args != null && param.args.length > 0 && param.args[0] instanceof Activity) {
            return (Activity) param.args[0];
        }
        return null;
    }

    private static void apply(View decor, String pkg) {
        boolean hideProfile = Prefs.hideProfile(decor.getContext());
        boolean hideCallBar = Prefs.hideCallBar(decor.getContext());

        if (hideProfile) ProfileHook.apply(decor, pkg);
        if (hideCallBar) CallBarHook.apply(decor, pkg);
        DockLibraryHook.apply(decor, pkg);
        NotificationHook.apply(decor, pkg, Prefs.hideNotifications(decor.getContext()), Prefs.hideNotificationBadge(decor.getContext()));
        if (Prefs.hidePassthrough(decor.getContext())) PassthroughHook.apply(decor, pkg);
        if (Prefs.batteryPercent(decor.getContext()) || Prefs.hideBatteryIcon(decor.getContext())) {
            // A failure here must never stop the layout watcher below from being installed.
            try {
                BatteryPercentHook.apply(decor, pkg);
            } catch (Throwable t) {
                LogGate.log(TAG + ": battery setup failed: " + t);
            }
        }
        if (hideProfile || hideCallBar || Prefs.libraryRemap(decor.getContext())
                || Prefs.hideNotifications(decor.getContext())
                || Prefs.hideNotificationBadge(decor.getContext())
                || Prefs.hidePassthrough(decor.getContext())
                || Prefs.batteryPercent(decor.getContext())
                || Prefs.hideBatteryIcon(decor.getContext())) {
            watchLayout(decor);
        }
    }

    /**
     * Dock elements can be recreated after onResume, so a layout listener reapplies enabled
     * customizations. It is attached once per decor view.
     */
    private static void watchLayout(final View decor) {
        if (decor.getTag(TAG_LAYOUT) != null) return;
        decor.setTag(TAG_LAYOUT, Boolean.TRUE);
        try {
            decor.getViewTreeObserver().addOnGlobalLayoutListener(
                    new ViewTreeObserver.OnGlobalLayoutListener() {
                        @Override public void onGlobalLayout() {
                            try {
                                String pkg = decor.getContext().getPackageName();
                                if (Prefs.hideProfile(decor.getContext())) {
                                    ProfileHook.apply(decor, pkg);
                                }
                                if (Prefs.hideCallBar(decor.getContext())) {
                                    CallBarHook.apply(decor, pkg);
                                }
                                if (Prefs.libraryRemap(decor.getContext())) {
                                    DockLibraryHook.apply(decor, pkg);
                                }
                                if (Prefs.hideNotifications(decor.getContext())) {
                                    NotificationHook.apply(decor, pkg, true, false);
                                }
                                if (Prefs.hideNotificationBadge(decor.getContext())) {
                                    NotificationHook.apply(decor, pkg, false, true);
                                }
                                if (Prefs.hidePassthrough(decor.getContext())) {
                                    PassthroughHook.apply(decor, pkg);
                                }
                                if (Prefs.batteryPercent(decor.getContext())
                                        || Prefs.hideBatteryIcon(decor.getContext())) {
                                    try {
                                        BatteryPercentHook.apply(decor, pkg);
                                    } catch (Throwable t) {
                                        LogGate.log(TAG + ": battery setup failed: " + t);
                                    }
                                }
                            } catch (Throwable t) {
                                LogGate.log(TAG + ": layout pass failed: " + t);
                            }
                        }
                    });
        } catch (Throwable t) {
            LogGate.log(TAG + ": layout listener failed: " + t);
        }
    }




    /**
     * Allows this module's own package to bind to the shell's private resize service.
     *
     * <p>Horizon OS restricts {@code com.oculus.vrshell.privateipc.IResizeIPCService} to system
     * components, so an ordinary app is rejected with a SecurityException. The check happens
     * inside VrShell, where this hook already runs; only our package is allowed through.
     */



    /**
     * Makes the call banner transparent instead of hiding it.
     *
     * <p>The banner keeps its text and controls; only solid backgrounds are cleared, so the
     * pill no longer draws an opaque plate over the scene. Idempotent: once cleared, the
     * background is null and later passes do nothing.
     */




    // ── Battery percentage ───────────────────────────────────────────────────────────────


    /** What was done to one battery container, so later layout passes can keep it that way. */




    /**
     * Adds a battery percentage label to the right of {@code battery_icon_container}.
     *
     * <p>The dock lives in SystemUX's own (obfuscated) ConstraintLayout, so this module's classes
     * must never be compiled against or cast to ConstraintLayout: that class is not visible from
     * the module's class loader and an {@code instanceof} against it throws or is always false.
     * Everything goes through plain {@link ViewGroup} and reflection on the battery's own
     * LayoutParams instead.
     */


    /** The app can reset widths when it relayouts the dock, so they are re-applied each pass. */




    /** The clock: the TextView whose text has ':', else the first TextView with text. */


    /**
     * Listen only while this status row is attached to the window. A dock can be rebuilt
     * during normal use; the sticky battery broadcast supplies the current value on reattach.
     */




    /**
     * Hides the whole avatar: the no-id CardView that wraps {@code profile_photo} (this is the
     * gray circle that stayed after hiding only the photo), the photo itself, the round button
     * background and the hit target. INVISIBLE keeps the slot, so nothing shifts.
     */


    /**
     * Freezes {@code system_status_view} at the width it had with the avatar, so hiding the
     * avatar widens the status row instead of shortening the whole dock bar.
     */




    /** The pill must not touch the rounded left edge of the dock bar. */


    /**
     * Remembers the live library button and its stock click action. The click itself is
     * intercepted in {@link #hookLibraryClicks()}, so the app can replace its listener freely.
     */






    /** Returns both the original listener and the exact child it was attached to. */




    /**
     * Prefer the stable resource id, but do not depend on it being present on every Horizon
     * build. The status view class and the battery container's child shape provide fallbacks.
     */






    /** Finds the battery ConstraintLayout without loading its implementation class. */










}
