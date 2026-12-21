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

    /** GONE collapses the avatar slot so the status pill moves left. */
    private static final int PROFILE_VISIBILITY = View.GONE;
    private static final String ID_PROFILE_PHOTO = "profile_photo";
    private static final String[] IDS_PROFILE = {
            "profile_button",
            "profile_button_hit_target",
    };
    /**
     * Call-banner view ids. The active-task-bar CALL item is intentionally excluded.
     * Each candidate is resolved by resource name; missing ids are safely ignored.
     */
    private static final String[] IDS_CALL_BAR = {
            "call_bar_root",
            "call_bar_container",
            "call_bar_view",
            "call_bar",
    };

    private static final String[] IDS_NOTIFICATIONS = {
            "notifications_button_hit_target",
            "notifications_button",
            "notifications_icon",
            "notifications_badge_container",
            "notifications_badge",
            "notifications_badge_text",
            "notifications_premium_badge",
    };
    private static final String[] IDS_PASSTHROUGH = {
            "mrvr_switcher_button_hit_target",
            "mrvr_switcher_button",
            "mrvr_switcher_icon",
    };
    private static final String[] IDS_BATTERY_ICONS = {
            "battery_icon",
            "battery_fill",
            "battery_charging_bolt_icon",
            "battery_charging_bolt_outline",
    };

    private static final String ID_LIBRARY = "navigation_button_library";
    private static final String LIGHTNING_SIDELOAD_PKG = "com.threethan.launcher";
    private static final String LIGHTNING_METASTORE_PKG = "com.threethan.launcher.metastore";
    // Fallback if the tuning value is unreadable; Prefs.dockInset is the live value.
    private static final int STATUS_INSET_DP = 10;

    private static final int TAG_HIDDEN = 0x7ffa0201;
    private static final int TAG_LAYOUT = 0x7ffa0203;
    private static final int TAG_STATUS_WIDTH = 0x7ffa0204;
    private static final int TAG_BATTERY_TEXT = 0x7ffa0207;
    private static final int TAG_DESTINATION_BG_SAVED = 0x7ffa0208;
    private static final int TAG_DESTINATION_BG = 0x7ffa0209;
    private static final int TAG_DESTINATION_OVERLAY_SAVED = 0x7ffa020a;
    private static final int TAG_DESTINATION_OVERLAY_VISIBILITY = 0x7ffa020b;
    private static final int TAG_LIBRARY_OBSERVER = 0x7ffa020d;
    private static final int TAG_LIBRARY_LAYOUT_LISTENER = 0x7ffa020c;
    private static final java.util.Map<Object, WeakReference<ViewGroup>> DOCK_ADAPTER_VIEWS =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<Object, WeakReference<ViewGroup>>());
    // A module classloader may be shared across more than one target package. Track each
    // package independently so loading VrShell cannot suppress SystemUX hook installation.
    private static final java.util.Set<String> INSTALLED_PACKAGES =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());
    private static volatile WeakReference<View> libraryView = new WeakReference<>(null);
    private static volatile int libraryId = 0;
    private static volatile String libraryPkg = "";
    // One physical hold can reach performLongClick on both the icon child and its parent.
    // Debounce at the Library root so one hold can invoke the stock action only once.
    private static final Object LIBRARY_LONG_CLICK_LOCK = new Object();
    private static long lastLibraryLongClickAt;
    private static View lastLibraryLongClickRoot;
    private static final long LIBRARY_LONG_CLICK_DEBOUNCE_MS = 450L;
    // Track the actual touch stream as a fallback: some Horizon dock builds do not dispatch
    // View.performLongClick even when the Library target is long-clickable.
    private static final Object LIBRARY_HOLD_LOCK = new Object();
    private static final long LIBRARY_HOLD_TIMEOUT_MS = 560L;
    private static View libraryHoldRoot;
    private static float libraryHoldDownX;
    private static float libraryHoldDownY;
    private static Runnable pendingLibraryHold;
    private static long lastLibraryHoldAt;
    private static View lastLibraryHoldRoot;
    // A short deferred single tap lets us distinguish a double tap without changing
    // the existing Library / Lightning actions. Long press remains handled separately.
    private static final long LIBRARY_DOUBLE_TAP_MS = 360L;
    private static final long LIBRARY_DUPLICATE_CLICK_GUARD_MS = 85L;
    private static final Object LIBRARY_TAP_LOCK = new Object();
    private static final Handler LIBRARY_TAP_HANDLER = new Handler(Looper.getMainLooper());
    private static View pendingLibraryTapRoot;
    private static Runnable pendingLibraryTap;
    private static long pendingLibraryTapAt;
    // Re-enter View.performClick() once to let Horizon's original listener run without
    // intercepting our own replay.
    private static final ThreadLocal<Boolean> LIBRARY_STOCK_CLICK_BYPASS = new ThreadLocal<>();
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
        hookLibraryClicks();
        if (PKG_SYSTEMUX.equals(pkg)) {
            installPinLimit(lpparam);
            installDynamicPinFilter(lpparam.classLoader);
            installDockHistoryFilter(lpparam.classLoader);
            installDynamicAppsAdapterFilter(lpparam.classLoader);
            installDynamicAppsDataSourceFilter(lpparam.classLoader);
            installDynamicAppsViewModelFilter(lpparam.classLoader);
            installLibraryDockLifecycleHook(lpparam.classLoader);
            installAdaptiveDockWidth(lpparam.classLoader);
            installNavigatorHiddenFilter(lpparam.classLoader);
            installDestinationPanelBackgroundHook(lpparam.classLoader);
        }
    }

    /** Toggles only the pause destination card placeholder; image, title and actions stay intact. */
    private static void installDestinationPanelBackgroundHook(ClassLoader cl) {
        final String pauseClassName =
                "com.oculus.panelapp.destinationui.pause.PauseDestinationView";
        try {
            Class<?> pause = Class.forName(pauseClassName, false, cl);
            XposedBridge.hookAllMethods(pause, "A00", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args == null) return;
                    for (Object arg : param.args) {
                        if (!(arg instanceof View)) continue;
                        final View candidate = (View) arg;
                        Runnable applyCardStyle = new Runnable() {
                            @Override public void run() {
                                try {
                                    boolean transparent =
                                            Prefs.transparentDestinationCard(candidate.getContext());

                                    // Save the original state once so disabling the option restores
                                    // Horizon OS's own placeholder instead of leaving it invisible.
                                    int overlayId = candidate.getResources().getIdentifier(
                                            "background_image_overlay", "id", PKG_SYSTEMUX);
                                    if (overlayId != 0) {
                                        View overlay = candidate.findViewById(overlayId);
                                        if (overlay != null) {
                                            if (!Boolean.TRUE.equals(
                                                    overlay.getTag(TAG_DESTINATION_OVERLAY_SAVED))) {
                                                overlay.setTag(TAG_DESTINATION_OVERLAY_VISIBILITY,
                                                        overlay.getVisibility());
                                                overlay.setTag(TAG_DESTINATION_OVERLAY_SAVED, Boolean.TRUE);
                                            }
                                            if (transparent) {
                                                overlay.setVisibility(View.INVISIBLE);
                                            } else {
                                                Object original = overlay.getTag(
                                                        TAG_DESTINATION_OVERLAY_VISIBILITY);
                                                if (original instanceof Integer) {
                                                    overlay.setVisibility((Integer) original);
                                                }
                                            }
                                        }
                                    }

                                    View current = candidate;
                                    for (int i = 0; i < 16 && current != null; i++) {
                                        if (current.getClass().getName().contains("DestinationUIViewBase")) {
                                            if (!Boolean.TRUE.equals(
                                                    current.getTag(TAG_DESTINATION_BG_SAVED))) {
                                                current.setTag(TAG_DESTINATION_BG, current.getBackground());
                                                current.setTag(TAG_DESTINATION_BG_SAVED, Boolean.TRUE);
                                            }
                                            if (transparent) {
                                                current.setBackground(null);
                                            } else {
                                                current.setBackground((android.graphics.drawable.Drawable)
                                                        current.getTag(TAG_DESTINATION_BG));
                                            }
                                            break;
                                        }
                                        if (!(current.getParent() instanceof View)) break;
                                        current = (View) current.getParent();
                                    }
                                } catch (Throwable ignored) { }
                            }
                        };
                        if (!candidate.post(applyCardStyle)) applyCardStyle.run();
                    }
                }
            });
        } catch (Throwable ignored) {
            // Some Horizon OS builds may not expose this pause-card implementation.
        }
    }

    /** Drops browser/store/messenger/share from the dynamic pinned apps JSON before the dock parses it. */
    private static void installDynamicPinFilter(ClassLoader cl) {
        try {
            Class<?> sp = Class.forName("android.app.SharedPreferencesImpl", false, cl);
            XposedBridge.hookAllMethods(sp, "getString", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length < 1) return;
                    if (!"pinned_apps".equals(param.args[0])) return;
                    Object r = param.getResult();
                    if (!(r instanceof String)) return;
                    String filtered = filterPinnedJson((String) r);
                    if (filtered != null && !filtered.equals(r)) {
                        param.setResult(filtered);
                        LogGate.log(TAG + ": dynamic pins filtered");
                    }
                }
            });
            LogGate.log(TAG + ": dynamic pin filter installed");
        } catch (Throwable t) {
            LogGate.log(TAG + ": dynamic pin filter failed: " + t);
        }
    }


    /**
     * SystemUX keeps explicitly hidden navigator items in
     * shared_prefs/navigator_hidden_preferences.xml under the "hide_items_4navigator" string-set key.
     * Add Lightning Launcher there so it is excluded even while it is running; pin filtering
     * alone only affects the saved pins list.
     */
    private static void installNavigatorHiddenFilter(ClassLoader cl) {
        // Horizon OS build from the supplied SystemUX.apk uses the obfuscated
        // NavigatorItemHidingDataStorageManager class X.1IS:
        // A00() reads hide_items_4navigator and returns an ArrayList<String>;
        // A01(List) persists it. Hook the read boundary, not an incidental prefs call.
        try {
            Class<?> storage = Class.forName("X.1IS", false, cl);
            java.util.Set<XC_MethodHook.Unhook> hooks =
                    XposedBridge.hookAllMethods(storage, "A00", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        Object result = param.getResult();
                        if (!(result instanceof java.util.List)) {
                            XposedBridge.log(TAG + ": navigator storage A00 returned "
                                    + (result == null ? "null" : result.getClass().getName()));
                            return;
                        }
                        java.util.ArrayList<Object> hidden =
                                new java.util.ArrayList<>((java.util.List<?>) result);
                        boolean changed = false;
                        if (!hidden.contains(LIGHTNING_SIDELOAD_PKG)) {
                            hidden.add(LIGHTNING_SIDELOAD_PKG);
                            changed = true;
                        }
                        if (!hidden.contains(LIGHTNING_METASTORE_PKG)) {
                            hidden.add(LIGHTNING_METASTORE_PKG);
                            changed = true;
                        }
                        if (changed) param.setResult(hidden);
                        String message = TAG + ": NavigatorItemHidingDataStorageManager.A00"
                                + " count=" + hidden.size() + " lightningAdded=" + changed;
                        LogGate.log(message);
                        XposedBridge.log(message);
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + ": navigator storage A00 hook failed: " + t);
                    }
                }
            });
            if (hooks != null && !hooks.isEmpty()) {
                String message = TAG + ": direct navigator storage hook installed on "
                        + storage.getName() + " methods=" + hooks.size();
                LogGate.log(message);
                XposedBridge.log(message);
                return;
            }
            XposedBridge.log(TAG + ": direct navigator storage method A00 not found; using prefs fallback");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": direct navigator storage hook unavailable: " + t);
        }

        // Compatibility fallback for a Horizon build where the manager class was renamed.
        try {
            Class<?> sp = Class.forName("android.app.SharedPreferencesImpl", false, cl);
            java.util.Set<XC_MethodHook.Unhook> hooks =
                    XposedBridge.hookAllMethods(sp, "getStringSet", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (param.args == null || param.args.length < 1
                                || !"hide_items_4navigator".equals(param.args[0])) return;
                        Object result = param.getResult();
                        java.util.Set<String> hidden = new java.util.HashSet<>();
                        if (result instanceof java.util.Set) {
                            for (Object value : (java.util.Set<?>) result) {
                                if (value instanceof String) hidden.add((String) value);
                            }
                        }
                        boolean changed = hidden.add(LIGHTNING_SIDELOAD_PKG);
                        changed |= hidden.add(LIGHTNING_METASTORE_PKG);
                        if (changed) param.setResult(hidden);
                        String message = TAG + ": navigator prefs fallback hit; injected="
                                + changed + " count=" + hidden.size();
                        LogGate.log(message);
                        XposedBridge.log(message);
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + ": navigator prefs fallback failed: " + t);
                    }
                }
            });
            LogGate.log(TAG + ": navigator prefs fallback hooks="
                    + (hooks == null ? 0 : hooks.size()));
            XposedBridge.log(TAG + ": navigator prefs fallback installed");
        } catch (Throwable t) {
            LogGate.log(TAG + ": navigator hidden filter install failed: " + t);
            XposedBridge.log(TAG + ": navigator hidden filter install failed: " + t);
        }
    }


    /**
     * Filter Lightning from the adapter's backing item list once, immediately after construction.
     * The supplied SystemUX build's DynamicAppsContentAdapter is X.0gS:
     * A06() and A07(int) read A0C, whose entries are X.0h2 wrappers; A02 is the
     * com.oculus.library.model.App and its packageName identifies the installed app.
     *
     * Doing this after construction avoids changing the list while RecyclerView is binding
     * or calculating item positions (the previous method-hook approach was unsafe).
     */
    private static void installDynamicAppsAdapterFilter(ClassLoader cl) {
        try {
            final Class<?> adapter = Class.forName("X.0gS", false, cl);
            java.util.Set<XC_MethodHook.Unhook> constructorHooks =
                    XposedBridge.hookAllConstructors(adapter, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    filterDynamicAppsAdapterItems(param.thisObject);
                }
            });

            // Do not mutate A0C from getItemCount (A06). RecyclerView can call that
            // method while calculating layout positions; replacing the backing list there
            // changes the count without a matching adapter notification and can invalidate
            // the active layout pass. DynamicAppsViewModel and the data-source boundary are
            // filtered before the adapter is notified; the constructor filter is a safe
            // initial-data fallback only.
            String message = TAG + ": DynamicAppsContentAdapter constructor hooks="
                    + (constructorHooks == null ? 0 : constructorHooks.size())
                    + " (live count hook intentionally disabled)";
            LogGate.log(message);
            XposedBridge.log(message);
        } catch (Throwable t) {
            String message = TAG + ": DynamicAppsContentAdapter hook unavailable: " + t;
            LogGate.log(message);
            XposedBridge.log(message);
        }
    }

    /**
     * X.0gV is the dynamic-apps update callback in this SystemUX build. Its A02 List is
     * assigned once in the constructor and later consumed by A2f/A3F/AJ0 to update the adapter.
     * Filter that input before any RecyclerView update runs; the adapter A0C filter above is
     * retained as a fallback for initial/static data.
     */
    private static void installDynamicAppsDataSourceFilter(ClassLoader cl) {
        try {
            final Class<?> source = Class.forName("X.0gV", false, cl);
            java.util.Set<XC_MethodHook.Unhook> constructorHooks =
                    XposedBridge.hookAllConstructors(source, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    filterDynamicAppsListField(param.thisObject, "A02", "data source constructor");
                }
            });

            // X.0gV receives later dock updates through these callbacks. Its A02 list may be
            // repopulated after construction, so filter it immediately before each callback
            // consumes the list and not only once in the constructor.
            int updateHooks = 0;
            for (final String method : new String[]{"A2f", "A3F", "AJ0"}) {
                java.util.Set<XC_MethodHook.Unhook> installed =
                        XposedBridge.hookAllMethods(source, method, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        filterDynamicAppsListField(param.thisObject, "A02",
                                "data source " + method);
                    }
                });
                if (installed != null) updateHooks += installed.size();
            }
            String message = TAG + ": DynamicAppsContentAdapter data-source hooks constructors="
                    + (constructorHooks == null ? 0 : constructorHooks.size())
                    + " updates=" + updateHooks;
            LogGate.log(message);
            XposedBridge.log(message);
        } catch (Throwable t) {
            String message = TAG + ": DynamicAppsContentAdapter data-source hook unavailable: " + t;
            LogGate.log(message);
            XposedBridge.log(message);
        }
    }

    /**
     * DynamicAppsViewModel.A0V() builds the Dock list in stock order:
     * pinned apps, Library marker, visible recent apps, then a navigation item.
     * A09() returns a defensive snapshot of both recent queues (visible + overflow).
     * Rebuild the result in the requested order so every recent app stays before Library.
     */
    private static void installDynamicAppsViewModelFilter(ClassLoader cl) {
        try {
            final Class<?> viewModel = Class.forName("X.0nw", false, cl);
            java.util.Set<XC_MethodHook.Unhook> hooks =
                    XposedBridge.hookAllMethods(viewModel, "A0V", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        Object result = param.getResult();
                        if (!(result instanceof java.util.List)) return;
                        java.util.List<?> source = (java.util.List<?>) result;

                        java.util.ArrayList<Object> pinnedItems = new java.util.ArrayList<>();
                        java.util.ArrayList<Object> sourceRecentItems = new java.util.ArrayList<>();
                        java.util.ArrayList<Object> libraryItems = new java.util.ArrayList<>();
                        java.util.ArrayList<Object> navigationItems = new java.util.ArrayList<>();
                        java.util.ArrayList<Object> dividerItems = new java.util.ArrayList<>();
                        boolean afterLibraryBoundary = false;
                        int removedHidden = 0;

                        // A0V places its LIBRARY item before the visible recent subset.
                        // Split the snapshot at that boundary instead of treating everything
                        // after it as pinned or inserting a second recent list around it.
                        for (Object item : source) {
                            String kind = dockItemKind(item);
                            String packageName = dynamicAdapterItemPackage(item);
                            if (packageName != null && HIDDEN_PINS.contains(packageName)) {
                                removedHidden++;
                                continue;
                            }
                            if ("LIBRARY".equals(kind)) {
                                libraryItems.add(item);
                                afterLibraryBoundary = true;
                            } else if ("NAVIGATION_ITEM".equals(kind)) {
                                navigationItems.add(item);
                            } else if ("DIVIDER".equals(kind)) {
                                dividerItems.add(item);
                                afterLibraryBoundary = true;
                            } else if (afterLibraryBoundary) {
                                sourceRecentItems.add(item);
                            } else {
                                pinnedItems.add(item);
                            }
                        }

                        // A09() is a read-only snapshot builder in this SystemUX build:
                        // it copies A0B (visible recents) and A0A (overflow queue) into a
                        // fresh ArrayList. It does not mutate the model or adapter.
                        java.util.ArrayList<Object> allRecentItems = new java.util.ArrayList<>();
                        java.util.HashSet<String> recentPackages = new java.util.HashSet<>();
                        java.util.HashSet<String> pinnedPackages = new java.util.HashSet<>();
                        for (Object pinned : pinnedItems) {
                            String packageName = dynamicAdapterItemPackage(pinned);
                            if (packageName != null) pinnedPackages.add(packageName);
                        }
                        java.util.Set<Object> recentIdentities =
                                java.util.Collections.newSetFromMap(
                                        new java.util.IdentityHashMap<Object, Boolean>());
                        boolean fullQueueRead = false;
                        try {
                            Object dynamicModel =
                                    XposedHelpers.getObjectField(param.thisObject, "A02");
                            java.lang.reflect.Method allRecentMethod =
                                    dynamicModel.getClass().getDeclaredMethod("A09");
                            allRecentMethod.setAccessible(true);
                            Object allRecentResult = allRecentMethod.invoke(dynamicModel);
                            if (allRecentResult instanceof java.util.List) {
                                fullQueueRead = true;
                                for (Object candidate : (java.util.List<?>) allRecentResult) {
                                    if (!"APP".equals(dockItemKind(candidate))) continue;
                                    String candidatePackage =
                                            dynamicAdapterItemPackage(candidate);
                                    if (candidatePackage != null
                                            && (HIDDEN_PINS.contains(candidatePackage)
                                            || pinnedPackages.contains(candidatePackage))) continue;
                                    if (candidatePackage != null) {
                                        if (!recentPackages.add(candidatePackage)) continue;
                                    } else if (!recentIdentities.add(candidate)) {
                                        continue;
                                    }
                                    allRecentItems.add(candidate);
                                }
                            }
                        } catch (Throwable t) {
                            LogGate.log(TAG + ": full recent queue snapshot unavailable: " + t);
                        }

                        // If A09 is unavailable on a Horizon variant, retain the visible
                        // recent subset from A0V rather than dropping the whole section.
                        java.util.ArrayList<Object> recentItems =
                                fullQueueRead && (!allRecentItems.isEmpty()
                                        || sourceRecentItems.isEmpty())
                                        ? allRecentItems : sourceRecentItems;
                        if (!fullQueueRead) {
                            for (Object item : recentItems) {
                                String packageName = dynamicAdapterItemPackage(item);
                                if (packageName != null && HIDDEN_PINS.contains(packageName)) {
                                    removedHidden++;
                                }
                            }
                        }

                        java.util.ArrayList<Object> filtered =
                                new java.util.ArrayList<>(pinnedItems.size()
                                        + dividerItems.size() + recentItems.size()
                                        + navigationItems.size() + libraryItems.size());
                        filtered.addAll(pinnedItems);
                        if (!recentItems.isEmpty()) filtered.addAll(dividerItems);
                        filtered.addAll(recentItems);
                        // The NAVIGATION_ITEM is Horizon's library_system_app entry
                        // (AUI_BAR_LIBRARY). Keep it after the LIBRARY marker and all recents
                        // so the actual Library button is the final Dock item.
                        filtered.addAll(libraryItems);
                        filtered.addAll(navigationItems);

                        int pinnedKept = pinnedItems.size();
                        int recentKept = recentItems.size();
                        dockPinnedCount = pinnedKept;
                        dockRecentCount = recentKept;
                        dockFixedCount = navigationItems.size() + libraryItems.size();
                        dockDividerCount = recentKept > 0 ? dividerItems.size() : 0;

                        boolean changed = filtered.size() != source.size();
                        if (!changed) {
                            for (int i = 0; i < filtered.size(); i++) {
                                if (filtered.get(i) != source.get(i)) {
                                    changed = true;
                                    break;
                                }
                            }
                        }
                        if (changed) param.setResult(filtered);

                        if (removedHidden > 0 || changed || pinnedKept > 0 || recentKept > 0) {
                            java.util.ArrayList<String> itemKinds = new java.util.ArrayList<>();
                            for (Object entry : filtered) {
                                itemKinds.add(dockItemKind(entry) + ":"
                                        + String.valueOf(dynamicAdapterItemPackage(entry)));
                            }
                            String message = TAG + ": DynamicAppsViewModel.A0V source="
                                    + source.size() + " pinned=" + pinnedKept
                                    + " recent=" + recentKept
                                    + " fixed=" + dockFixedCount
                                    + " divider=" + dockDividerCount
                                    + " hiddenRemoved=" + removedHidden
                                    + " fullQueue=" + fullQueueRead
                                    + " out=" + filtered.size()
                                    + " order=" + itemKinds;
                            LogGate.log(message);
                            XposedBridge.log(message);
                        }
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + ": DynamicAppsViewModel.A0V filter failed: " + t);
                        LogGate.log(TAG + ": DynamicAppsViewModel.A0V filter failed: " + t);
                    }
                }
            });
            String message = TAG + ": DynamicAppsViewModel hooks A0V="
                    + (hooks == null ? 0 : hooks.size());
            LogGate.log(message);
            XposedBridge.log(message);
        } catch (Throwable t) {
            String message = TAG + ": DynamicAppsViewModel filter unavailable: " + t;
            LogGate.log(message);
            XposedBridge.log(message);
        }
    }

    private static void filterDynamicAppsListField(Object owner, String fieldName, String label) {
        if (owner == null) return;
        try {
            Object value = XposedHelpers.getObjectField(owner, fieldName);
            if (!(value instanceof java.util.List)) return;
            java.util.List<?> source = (java.util.List<?>) value;
            java.util.ArrayList<Object> filtered = new java.util.ArrayList<>(source.size());
            int removed = 0;
            for (Object item : source) {
                String packageName = dynamicAdapterItemPackage(item);
                if (HIDDEN_PINS.contains(packageName)) {
                    removed++;
                } else {
                    filtered.add(item);
                }
            }
            if (removed > 0) setObjectFieldCompat(owner, fieldName, filtered);
            String message = TAG + ": DynamicAppsContentAdapter " + label
                    + " items=" + source.size() + " lightningRemoved=" + removed;
            LogGate.log(message);
            XposedBridge.log(message);
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": DynamicAppsContentAdapter " + label
                    + " filter failed: " + t);
            LogGate.log(TAG + ": DynamicAppsContentAdapter " + label
                    + " filter failed: " + t);
        }
    }

    private static void filterDynamicAppsAdapterItems(Object adapter) {
        if (adapter == null) return;
        try {
            Object value = XposedHelpers.getObjectField(adapter, "A0C");
            if (!(value instanceof java.util.List)) {
                XposedBridge.log(TAG + ": DynamicAppsContentAdapter A0C is not a List");
                return;
            }
            java.util.List<?> source = (java.util.List<?>) value;
            java.util.ArrayList<Object> filtered = new java.util.ArrayList<>(source.size());
            int removed = 0;
            for (Object item : source) {
                String packageName = dynamicAdapterItemPackage(item);
                if (HIDDEN_PINS.contains(packageName)) {
                    removed++;
                } else {
                    filtered.add(item);
                }
            }
            if (removed > 0) {
                setObjectFieldCompat(adapter, "A0C", filtered);
            }
            String message = TAG + ": DynamicAppsContentAdapter items="
                    + source.size() + " lightningRemoved=" + removed;
            LogGate.log(message);
            XposedBridge.log(message);
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": DynamicAppsContentAdapter item filter failed: " + t);
            LogGate.log(TAG + ": DynamicAppsContentAdapter item filter failed: " + t);
        }
    }

    private static String dynamicAdapterItemPackage(Object item) {
        if (item == null) return null;

        // Lightning can be represented by BarItemData / AppPanelData instead of App.
        // Keep the existing direct App/packageName checks as a fallback for other entries.
        String lightning = DockItemMatcher.lightningPackage(item);
        if (lightning != null) return lightning;

        // X.0h3.A03() is the actual package-name accessor for model items returned
        // by DynamicAppsViewModel. Read it for every package, not only Lightning.
        for (Class<?> cls = item.getClass();
             cls != null && cls != Object.class;
             cls = cls.getSuperclass()) {
            try {
                java.lang.reflect.Method method = cls.getDeclaredMethod("A03");
                method.setAccessible(true);
                Object packageName = method.invoke(item);
                if (packageName instanceof String) return (String) packageName;
            } catch (NoSuchMethodException ignored) {
                // Check the next superclass.
            } catch (Throwable ignored) {
                // Keep the field fallbacks below.
            }
        }

        try {
            Object direct = XposedHelpers.getObjectField(item, "packageName");
            if (direct instanceof String) return (String) direct;
        } catch (Throwable ignored) { }
        try {
            Object app = XposedHelpers.getObjectField(item, "A02");
            if (app != null) {
                Object packageName = XposedHelpers.getObjectField(app, "packageName");
                if (packageName instanceof String) return (String) packageName;
            }
        } catch (Throwable ignored) { }
        return null;
    }

    /**
     * Dock item kinds use different enum fields in the supplied SystemUX build:
     * X.0h3 stores the kind in A00, while X.0h2 stores it in A08.
     */
    private static String dockItemKind(Object item) {
        if (item == null) return null;
        for (Class<?> cls = item.getClass();
             cls != null && cls != Object.class;
             cls = cls.getSuperclass()) {
            for (String fieldName : new String[]{"A00", "A08"}) {
                try {
                    java.lang.reflect.Field field = cls.getDeclaredField(fieldName);
                    if (!field.getType().isEnum()) continue;
                    field.setAccessible(true);
                    Object value = field.get(item);
                    if (value == null) continue;
                    String text = ((Enum<?>) value).name();
                    if ("APP".equals(text) || "LIBRARY".equals(text)
                            || "NAVIGATION_ITEM".equals(text) || "DIVIDER".equals(text)) {
                        return text;
                    }
                } catch (NoSuchFieldException ignored) {
                    // This item class stores the enum in the other known field.
                } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    /** Writes an obfuscated field without relying on XposedHelpers.setObjectField,
     * which is absent from the compile-time Xposed API stub used by this project. */
    private static void setObjectFieldCompat(Object target, String fieldName, Object value)
            throws ReflectiveOperationException {
        for (Class<?> type = target.getClass(); type != null && type != Object.class;
             type = type.getSuperclass()) {
            try {
                java.lang.reflect.Field field = type.getDeclaredField(fieldName);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(fieldName);
    }

    private static String filterPinnedJson(String json) {
        try {
            org.json.JSONArray arr = new org.json.JSONArray(json);
            org.json.JSONArray out = new org.json.JSONArray();
            int removed = 0;
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject o = arr.optJSONObject(i);
                if (o == null) {
                    out.put(arr.get(i));
                    continue;
                }
                String pkg = o.optString("appPackageName", o.optString("packageName", ""));
                if (HIDDEN_PINS.contains(pkg)) {
                    removed++;
                } else {
                    out.put(o);
                }
            }
            return removed > 0 ? out.toString() : json;
        } catch (Throwable t) {
            return null;
        }
    }

    // ── Dock pin limit ───────────────────────────────────────────────────────────────────

    private static final String PIN_BINDER =
            "com.oculus.common.navigatoritempinningservice"
                    + ".NavigatorItemPinningService$NavigatorItemPinningManagerBinder";
    /** Default pin limit; the user can tune it from 3 to 10 in the settings screen. */
    private static final int DEFAULT_DOCK_PIN_LIMIT = 8;
    private static volatile int cachedDockPinLimit = DEFAULT_DOCK_PIN_LIMIT;
    private static volatile long pinLimitReadAt = 0;

    private static int configuredDockPinLimit() {
        long now = android.os.SystemClock.uptimeMillis();
        if (pinLimitReadAt != 0 && now - pinLimitReadAt < 300) return cachedDockPinLimit;
        try {
            Class<?> thread = Class.forName("android.app.ActivityThread");
            java.lang.reflect.Method current = thread.getDeclaredMethod("currentApplication");
            current.setAccessible(true);
            Object app = current.invoke(null);
            if (app instanceof android.content.Context) {
                int value = Prefs.read((android.content.Context) app, Keys.DOCK_PIN_LIMIT,
                        DEFAULT_DOCK_PIN_LIMIT);
                cachedDockPinLimit = Math.max(3, Math.min(10, value));
                pinLimitReadAt = now;
                return cachedDockPinLimit;
            }
        } catch (Throwable t) {
            LogGate.log(TAG + ": cannot read configured pin limit: " + t);
        }
        return cachedDockPinLimit;
    }

    /** Manual extra Dock length in pixels from the settings slider (0 = automatic only). */
    private static volatile int cachedDockLengthExtra = 0;
    private static volatile long dockLengthReadAt = 0;

    private static int configuredDockLengthExtra() {
        long now = android.os.SystemClock.uptimeMillis();
        if (dockLengthReadAt != 0 && now - dockLengthReadAt < 300) return cachedDockLengthExtra;
        try {
            Class<?> thread = Class.forName("android.app.ActivityThread");
            java.lang.reflect.Method current = thread.getDeclaredMethod("currentApplication");
            current.setAccessible(true);
            Object app = current.invoke(null);
            if (app instanceof android.content.Context) {
                int value = Prefs.read((android.content.Context) app, Keys.DOCK_LENGTH, 0);
                cachedDockLengthExtra = Math.max(-200, Math.min(200, value));
                dockLengthReadAt = now;
                return cachedDockLengthExtra;
            }
        } catch (Throwable t) {
            LogGate.log(TAG + ": cannot read configured dock length: " + t);
        }
        return cachedDockLengthExtra;
    }

    /**
     * Makes the Anytime UI Dock's dynamic-app strip follow its real item count.
     *
     * <p>This targets SystemUX's AnytimeUI BarView/DynamicAppsView only. It does not touch
     * Navigator UI. The first laid-out app tile supplies the real slot width (including margins),
     * so the strip grows and shrinks with pinned + recent items without hard-coding dp values.
     */
    private static final int TAG_ADAPTIVE_DOCK_BASE_WIDTH = 0x7ffa0210;
    private static final int TAG_ADAPTIVE_APPS_BASE_WIDTH = 0x7ffa0211;
    private static final int TAG_ADAPTIVE_WINDOW_BASE_WIDTH = 0x7ffa0212;
    private static final int TAG_ADAPTIVE_WINDOW_BASE_HEIGHT = 0x7ffa0213;
    /**
     * Stock left edge of the DynamicAppsView inside the AnytimeUI bar (px): stock bar is
     * 1083 px with the apps strip 315 px wide, so the strip starts at 768 px. Auto width
     * keeps this same left offset and lets the bar grow to the right.
     */
    /**
     * Gap between the status pill and the centred icon row in the AnytimeUI bar (px).
     * The auto Dock width is {@code content + 2 * (statusRight + gap)}, so the row sits at
     * the same distance from both bar edges.
     */
    private static final int DOCK_CENTER_GAP_PX = 24;
    private static final String STATUS_VIEW_CLASS =
            "com.oculus.panelapp.anytimeui.bar.status.SystemStatusView";
    private static final String RESIZE_SERVICE_CLASS = "com.oculus.vrshell.privateipc.ResizeIPCService";
    /** Verified against VrShell's IResizeIPCService binder: AHo(token, width, height) is code 101. */
    private static final int RESIZE_IPC_TRANSACTION = 101;
    private static final java.util.Map<Activity, ResizeSession> RESIZE_SESSIONS =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<Activity, ResizeSession>());

    private static final class ResizeSession {
        final Activity activity;
        Object token;
        IBinder remote;
        ServiceConnection connection;
        boolean bound;
        int pendingWidth;
        int pendingHeight;
        int lastWidth = -1;
        int lastHeight = -1;
        ResizeSession(Activity activity) { this.activity = activity; }
    }

    /**
     * The Library control is created inside the independently hosted AnytimeUI BarView.
     * DynamicAppsView.onLayout is not a reliable first-inflation signal: on some Horizon builds
     * it runs only after a pin/history update. Observe the actual BarView lifecycle instead.
     */
    /**
     * Follow the native BarView lifecycle like the clock/status row: arm and position the
     * Library control on attach/layout, but leave all visibility decisions to SystemUX.
     */
    private static void installLibraryDockLifecycleHook(ClassLoader cl) {
        try {
            final Class<?> barClass = Class.forName(
                    "com.oculus.panelapp.anytimeui.bar.BarView", false, cl);
            java.util.Set<XC_MethodHook.Unhook> attached =
                    XposedBridge.hookAllMethods(barClass, "onAttachedToWindow", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof View) {
                        ensureLibraryButton((View) param.thisObject);
                    }
                }
            });
            java.util.Set<XC_MethodHook.Unhook> layouts =
                    XposedBridge.hookAllMethods(barClass, "onLayout", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof View) {
                        ensureLibraryButton((View) param.thisObject);
                    }
                }
            });
            java.util.Set<XC_MethodHook.Unhook> detached =
                    XposedBridge.hookAllMethods(barClass, "onDetachedFromWindow", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof View) {
                        clearLibraryLayoutObserver((View) param.thisObject);
                    }
                }
            });
            // Horizon can replace a BarView's ViewTreeObserver after detach/reattach. Keep
            // the native Library control visible even if SystemUX tries to hide it later.
            java.util.Set<XC_MethodHook.Unhook> visibility =
                    XposedBridge.hookAllMethods(View.class, "setVisibility", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        if (!(param.thisObject instanceof View) || param.args == null
                                || param.args.length == 0 || !(param.args[0] instanceof Integer)) return;
                        View target = (View) param.thisObject;
                        // Horizon may toggle a child inside the native Library control
                        // during pointer hover/focus transitions. Protect the whole subtree,
                        // not only the outer navigation_button_library view.
                        if (isLibraryTarget(target) && Prefs.libraryRemap(target.getContext())
                                && ((Integer) param.args[0]) != View.VISIBLE) {
                            param.args[0] = View.VISIBLE;
                            LogGate.log(TAG + ": blocked Library subtree visibility hide"
                                    + " target=" + target.getClass().getName()
                                    + " id=" + target.getId());
                        }
                    } catch (Throwable t) {
                        LogGate.log(TAG + ": Library visibility guard failed: " + t);
                    }
                }
            });
            LogGate.log(TAG + ": Library BarView lifecycle hooks attached="
                    + (attached == null ? 0 : attached.size()) + " layout="
                    + (layouts == null ? 0 : layouts.size()) + " detached="
                    + (detached == null ? 0 : detached.size()) + " visibility="
                    + (visibility == null ? 0 : visibility.size()));
        } catch (Throwable t) {
            LogGate.log(TAG + ": Library BarView lifecycle hook failed: " + t);
        }
    }

    /** Keep the native Library control present and aligned as soon as the BarView is laid out. */
    private static void ensureLibraryButton(final View bar) {
        if (!(bar instanceof ViewGroup)) return;
        try {
            ViewTreeObserver observer = bar.getViewTreeObserver();
            Object previousObserver = bar.getTag(TAG_LIBRARY_LAYOUT_LISTENER);
            Object previousListener = bar.getTag(TAG_LIBRARY_OBSERVER);
            if (observer.isAlive() && previousObserver != observer) {
                if (previousObserver instanceof ViewTreeObserver
                        && previousListener instanceof ViewTreeObserver.OnGlobalLayoutListener) {
                    try {
                        ViewTreeObserver old = (ViewTreeObserver) previousObserver;
                        if (old.isAlive()) old.removeOnGlobalLayoutListener(
                                (ViewTreeObserver.OnGlobalLayoutListener) previousListener);
                    } catch (Throwable ignored) { }
                }
                ViewTreeObserver.OnGlobalLayoutListener listener =
                        new ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override public void onGlobalLayout() {
                        applyLibraryButtonLayout(bar);
                    }
                };
                observer.addOnGlobalLayoutListener(listener);
                bar.setTag(TAG_LIBRARY_LAYOUT_LISTENER, observer);
                bar.setTag(TAG_LIBRARY_OBSERVER, listener);
            }
            applyLibraryButtonLayout(bar);
        } catch (Throwable t) {
            LogGate.log(TAG + ": Library layout observer failed: " + t);
        }
    }

    private static void clearLibraryLayoutObserver(View bar) {
        if (bar == null) return;
        try {
            Object observer = bar.getTag(TAG_LIBRARY_LAYOUT_LISTENER);
            Object listener = bar.getTag(TAG_LIBRARY_OBSERVER);
            if (observer instanceof ViewTreeObserver
                    && listener instanceof ViewTreeObserver.OnGlobalLayoutListener) {
                ViewTreeObserver tree = (ViewTreeObserver) observer;
                if (tree.isAlive()) tree.removeOnGlobalLayoutListener(
                        (ViewTreeObserver.OnGlobalLayoutListener) listener);
            }
        } catch (Throwable ignored) { }
        bar.setTag(TAG_LIBRARY_LAYOUT_LISTENER, null);
        bar.setTag(TAG_LIBRARY_OBSERVER, null);
    }

    private static void applyLibraryButtonLayout(View bar) {
        if (bar == null || bar.getWidth() <= 0) return;
        View lib = findById(bar, PKG_SYSTEMUX, ID_LIBRARY);
        if (lib == null) return;
        try {
            armLibraryButton(bar, PKG_SYSTEMUX);
            if (lib.getVisibility() != View.VISIBLE) lib.setVisibility(View.VISIBLE);
            if (lib.getAlpha() < 0.99f) lib.setAlpha(1f);
            alignLibraryButtonRight(bar);
        } catch (Throwable t) {
            LogGate.log(TAG + ": Library visibility/alignment failed: " + t);
        }
    }

    private static void installAdaptiveDockWidth(ClassLoader cl) {
        try {
            final Class<?> activityClass = Class.forName(
                    "com.oculus.panelapp.anytimeui.AnytimeUIActivity", false, cl);
            XposedBridge.hookAllMethods(activityClass, "onResume", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof Activity) {
                        prepareResizeSession((Activity) param.thisObject);
                    }
                }
            });
            XposedBridge.hookAllMethods(activityClass, "onDestroy", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof Activity) {
                        releaseResizeSession((Activity) param.thisObject);
                    }
                }
            });
            // Recent items come from DynamicAppsViewModel X.0nw.A0V(); the
            // pinned-app model is a separate X.0nx instance handled by the pin-store hook.
            LogGate.log(TAG + ": adaptive Dock counts: pinned=" + dockPinnedCount
                    + " recent=" + dockRecentCount + " configuredPins="
                    + configuredDockPinLimit());

            final Class<?> appsView = Class.forName(
                    "com.oculus.panelapp.anytimeui.bar.apps.DynamicAppsView", false, cl);
            java.util.Set<XC_MethodHook.Unhook> hooks =
                    XposedBridge.hookAllMethods(appsView, "onLayout", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!(param.thisObject instanceof android.view.ViewGroup)) return;
                    try {
                        resizeAdaptiveDock((android.view.ViewGroup) param.thisObject);
                    } catch (Throwable t) {
                        LogGate.log(TAG + ": adaptive dock resize failed: " + t);
                    }
                }
            });
            // Bind the live DynamicAppsView to its RecyclerView adapter. The adapter's
            // own notifications are the authoritative data-change events; no polling or
            // delayed retry is needed.
            final Class<?> recyclerView = Class.forName(
                    "androidx.recyclerview.widget.RecyclerView", false, cl);
            java.util.Set<XC_MethodHook.Unhook> adapterSetHooks =
                    XposedBridge.hookAllMethods(recyclerView, "setAdapter", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!(param.thisObject instanceof ViewGroup)
                            || !isDynamicAppsView(param.thisObject)) return;
                    Object adapter = param.args != null && param.args.length > 0
                            ? param.args[0] : null;
                    bindDockAdapter((ViewGroup) param.thisObject, adapter);
                }
            });

            final Class<?> adapterClass = Class.forName(
                    "androidx.recyclerview.widget.RecyclerView$Adapter", false, cl);
            int notifyHooks = 0;
            for (final String method : new String[]{
                    "notifyDataSetChanged",
                    "notifyItemChanged",
                    "notifyItemRangeChanged",
                    "notifyItemInserted",
                    "notifyItemRangeInserted",
                    "notifyItemRemoved",
                    "notifyItemRangeRemoved",
                    "notifyItemMoved"
            }) {
                java.util.Set<XC_MethodHook.Unhook> installed =
                        XposedBridge.hookAllMethods(adapterClass, method, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        onDockAdapterChanged(param.thisObject);
                    }
                });
                if (installed != null) notifyHooks += installed.size();
            }
            LogGate.log(TAG + ": adaptive AnytimeUI Dock hooks layout="
                    + (hooks == null ? 0 : hooks.size())
                    + " setAdapter=" + (adapterSetHooks == null ? 0 : adapterSetHooks.size())
                    + " adapterNotifications=" + notifyHooks);
        } catch (Throwable t) {
            LogGate.log(TAG + ": adaptive AnytimeUI Dock width hook failed: " + t);
        }
    }

    private static boolean isDynamicAppsView(Object candidate) {
        for (Class<?> type = candidate == null ? null : candidate.getClass();
             type != null && type != Object.class; type = type.getSuperclass()) {
            if ("com.oculus.panelapp.anytimeui.bar.apps.DynamicAppsView"
                    .equals(type.getName())) return true;
        }
        return false;
    }

    private static void bindDockAdapter(final ViewGroup view, Object adapter) {
        if (view == null) return;
        if (adapter != null) {
            DOCK_ADAPTER_VIEWS.put(adapter, new WeakReference<ViewGroup>(view));
        }
        // setAdapter is called after RecyclerView has accepted its initial data. Measure
        // that state on the next layout pass; later changes arrive through Adapter notifications.
        view.post(new Runnable() {
            @Override public void run() {
                if (!view.isAttachedToWindow()) return;
                try {
                    resizeAdaptiveDock(view);
                } catch (Throwable t) {
                    LogGate.log(TAG + ": Dock adapter bind resize failed: " + t);
                }
            }
        });
        LogGate.log(TAG + ": DynamicAppsView adapter bound="
                + (adapter == null ? "null" : adapter.getClass().getName()));
    }

    private static void onDockAdapterChanged(Object adapter) {
        if (adapter == null) return;
        WeakReference<ViewGroup> reference = DOCK_ADAPTER_VIEWS.get(adapter);
        ViewGroup view = reference == null ? null : reference.get();
        if (view == null || !view.isAttachedToWindow()) return;
        view.post(new Runnable() {
            @Override public void run() {
                if (!view.isAttachedToWindow()) return;
                try {
                    resizeAdaptiveDock(view);
                } catch (Throwable t) {
                    LogGate.log(TAG + ": Dock adapter update resize failed: " + t);
                }
            }
        });
    }

    private static void prepareResizeSession(final Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        synchronized (RESIZE_SESSIONS) {
            if (RESIZE_SESSIONS.containsKey(activity)) return;
        }
        try {
            final ResizeSession session = new ResizeSession(activity);
            Class<?> activityExt = Class.forName("horizonos.app.ActivityExt", false,
                    activity.getClassLoader());
            for (java.lang.reflect.Method method : activityExt.getMethods()) {
                Class<?>[] params = method.getParameterTypes();
                if (!"getVolumetricWindowToken".equals(method.getName())
                        || params.length != 1 || !params[0].isAssignableFrom(activity.getClass())) {
                    continue;
                }
                session.token = method.invoke(null, activity);
                break;
            }
            if (session.token == null) {
                LogGate.log(TAG + ": AnytimeUI volumetric window token unavailable");
                return;
            }
            session.connection = new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                    try {
                        session.remote = binder;
                        LogGate.log(TAG + ": ResizeIPC connected; binder="
                                + binder.getClass().getName());
                        applyPendingPanelResize(session);
                    } catch (Throwable t) {
                        LogGate.log(TAG + ": ResizeIPC connection setup failed: " + t);
                    }
                }
                @Override public void onServiceDisconnected(ComponentName name) {
                    session.remote = null;
                    session.lastWidth = -1;
                    LogGate.log(TAG + ": ResizeIPC disconnected");
                }
            };
            Intent intent = new Intent().setComponent(
                    new ComponentName(PKG_VRSHELL, RESIZE_SERVICE_CLASS));
            boolean bound = activity.bindService(intent, session.connection, Context.BIND_AUTO_CREATE);
            if (!bound) {
                LogGate.log(TAG + ": ResizeIPC bindService returned false");
                return;
            }
            session.bound = true;
            synchronized (RESIZE_SESSIONS) {
                RESIZE_SESSIONS.put(activity, session);
            }
            LogGate.log(TAG + ": ResizeIPC bind requested from SystemUX");
        } catch (Throwable t) {
            LogGate.log(TAG + ": ResizeIPC session setup failed: " + t);
        }
    }

    private static void releaseResizeSession(Activity activity) {
        ResizeSession session;
        synchronized (RESIZE_SESSIONS) {
            session = RESIZE_SESSIONS.remove(activity);
        }
        if (session == null || !session.bound) return;
        try {
            activity.unbindService(session.connection);
        } catch (Throwable t) {
            LogGate.log(TAG + ": ResizeIPC unbind failed: " + t);
        }
    }

    private static void requestOuterPanelResize(android.view.ViewGroup apps, int desiredAppsWidth) {
        Activity activity = findActivity(apps.getContext());
        if (activity == null || activity.getWindow() == null) return;
        ResizeSession session;
        synchronized (RESIZE_SESSIONS) {
            session = RESIZE_SESSIONS.get(activity);
        }
        if (session == null) {
            prepareResizeSession(activity);
            synchronized (RESIZE_SESSIONS) {
                session = RESIZE_SESSIONS.get(activity);
            }
        }
        if (session == null) return;
        View decor = activity.getWindow().getDecorView();
        int currentWidth = decor.getWidth();
        int currentHeight = decor.getHeight();
        if (currentWidth <= 0 || currentHeight <= 0) return;
        View bar = apps;
        while (bar.getParent() instanceof View) {
            bar = (View) bar.getParent();
            if ("com.oculus.panelapp.anytimeui.bar.BarView".equals(bar.getClass().getName())) break;
        }
        Object baseApps = bar != apps && bar.getClass().getName().endsWith(".BarView")
                ? bar.getTag(TAG_ADAPTIVE_APPS_BASE_WIDTH) : null;
        Object baseWidth = decor.getTag(TAG_ADAPTIVE_WINDOW_BASE_WIDTH);
        Object baseHeight = decor.getTag(TAG_ADAPTIVE_WINDOW_BASE_HEIGHT);
        // The app strip may already have been widened by resizeAdaptiveDock().
        // Never use its current width as the baseline: that would make the first
        // outer-panel delta zero and let icons cover the clock/Library controls.
        if (!(baseApps instanceof Integer)) {
            int originalAppsWidth = apps.getWidth();
            if (bar != apps && bar.getClass().getName().endsWith(".BarView")) {
                Object storedAppsWidth = bar.getTag(TAG_ADAPTIVE_APPS_BASE_WIDTH);
                if (storedAppsWidth instanceof Integer) {
                    originalAppsWidth = (Integer) storedAppsWidth;
                } else {
                    bar.setTag(TAG_ADAPTIVE_APPS_BASE_WIDTH, originalAppsWidth);
                }
            }
            baseApps = originalAppsWidth;
        }
        if (!(baseWidth instanceof Integer)) {
            decor.setTag(TAG_ADAPTIVE_WINDOW_BASE_WIDTH, currentWidth);
            baseWidth = currentWidth;
        }
        if (!(baseHeight instanceof Integer)) {
            decor.setTag(TAG_ADAPTIVE_WINDOW_BASE_HEIGHT, currentHeight);
            baseHeight = currentHeight;
        }
        // Centred layout: the content row is placed at the same distance from the left bar
        // edge as from the right edge, so the icons look centred in the Dock. The manual
        // "Dock length" slider adds to the panel width (split symmetrically between both
        // margins) and can never make the row overlap the status view or get clipped.
        int statusRight = 0;
        for (int i = 0; i < ((ViewGroup) bar).getChildCount(); i++) {
            View child = ((ViewGroup) bar).getChildAt(i);
            if (child != null && STATUS_VIEW_CLASS.equals(child.getClass().getName())) {
                statusRight = Math.max(statusRight, child.getRight());
            }
        }
        final int contentWidth = desiredAppsWidth;
        final int left0 = statusRight + DOCK_CENTER_GAP_PX;
        final int centeredBase = contentWidth + 2 * left0;
        final int extra = configuredDockLengthExtra();
        final int minWidth = contentWidth + 2 * (statusRight + 8);
        final int maxWidth = 3600;
        session.pendingWidth = Math.max(minWidth, Math.min(maxWidth, centeredBase + extra));
        session.pendingHeight = (Integer) baseHeight;
        if (session.pendingWidth != session.lastWidth
                || session.pendingHeight != session.lastHeight) {
            LogGate.log(TAG + ": dock width plan content=" + contentWidth
                    + " requestedExtra=" + extra + " appliedExtra=" + (session.pendingWidth - centeredBase)
                    + " min=" + minWidth + " statusRight=" + statusRight
                    + " base=" + centeredBase + " -> panel=" + session.pendingWidth);
        }
        if (session.remote != null) applyPendingPanelResize(session);
    }

    private static void applyPendingPanelResize(ResizeSession session) {
        if (session == null || session.remote == null || session.token == null
                || session.pendingWidth <= 0 || session.pendingHeight <= 0) return;
        if (session.lastWidth == session.pendingWidth
                && session.lastHeight == session.pendingHeight) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            if (!(session.token instanceof Parcelable)) {
                throw new IllegalStateException("VolumetricWindowToken is not Parcelable");
            }
            data.writeInterfaceToken("com.oculus.vrshell.privateipc.IResizeIPCService");
            // The service's Binder.onTransact accepts only code 101 (AHo) and reads the token
            // through a presence flag followed by writeToParcel.
            data.writeInt(1);
            ((Parcelable) session.token).writeToParcel(data, 0);
            data.writeInt(session.pendingWidth);
            data.writeInt(session.pendingHeight);
            if (!session.remote.transact(RESIZE_IPC_TRANSACTION, data, reply, 0)) {
                throw new IllegalStateException("ResizeIPC transaction was not handled");
            }
            reply.readException();
            session.lastWidth = session.pendingWidth;
            session.lastHeight = session.pendingHeight;
            LogGate.log(TAG + ": outer AnytimeUI panel resize requested "
                    + session.lastWidth + "x" + session.lastHeight + "px");
            final int expectedWidth = session.lastWidth;
            final Activity activity = session.activity;
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                @Override public void run() {
                    try {
                        if (activity.isFinishing() || activity.getWindow() == null) return;
                        int actualWidth = activity.getWindow().getDecorView().getWidth();
                        if (Math.abs(actualWidth - expectedWidth) <= 2) {
                            LogGate.log(TAG + ": outer AnytimeUI panel resize applied; width="
                                    + actualWidth + "px");
                        } else {
                            LogGate.log(TAG + ": outer AnytimeUI panel resize not reflected; requested="
                                    + expectedWidth + "px actual=" + actualWidth + "px");
                            // The window may have been asleep/stopped when the transaction was
                            // sent. Forget the last size so the next layout retries the request.
                            if (session.lastWidth == expectedWidth) {
                                session.lastWidth = -1;
                                session.lastHeight = -1;
                            }
                        }
                    } catch (Throwable t) {
                        LogGate.log(TAG + ": outer panel resize verification failed: " + t);
                    }
                }
            }, 900L);
        } catch (Throwable t) {
            LogGate.log(TAG + ": ResizeIPC request failed: " + t);
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static Activity findActivity(Context context) {
        Context current = context;
        for (int i = 0; i < 12 && current != null; i++) {
            if (current instanceof Activity) return (Activity) current;
            if (current instanceof android.content.ContextWrapper) {
                current = ((android.content.ContextWrapper) current).getBaseContext();
            } else {
                break;
            }
        }
        return null;
    }

    private static void resizeAdaptiveDock(android.view.ViewGroup apps) {
        int count = 0;
        boolean adapterCountKnown = false;
        String adapterInfo = "none";
        try {
            Object adapter = null;
            try {
                adapter = apps.getClass().getMethod("getAdapter").invoke(apps);
            } catch (Throwable ignored) { }
            if (adapter == null) {
                // RecyclerView.mAdapter is the private backing field.
                for (Class<?> c = apps.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                    try {
                        java.lang.reflect.Field f = c.getDeclaredField("mAdapter");
                        f.setAccessible(true);
                        adapter = f.get(apps);
                        break;
                    } catch (NoSuchFieldException ignored) { }
                }
            }
            if (adapter != null) {
                adapterInfo = adapter.getClass().getName();
                for (Class<?> c = adapter.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                    try {
                        java.lang.reflect.Method m = c.getDeclaredMethod("getItemCount");
                        m.setAccessible(true);
                        Object result = m.invoke(adapter);
                        if (result instanceof Integer) {
                            count = (Integer) result;
                            adapterCountKnown = true;
                        }
                        adapterInfo += " items=" + count;
                        break;
                    } catch (NoSuchMethodException ignored) { }
                }
            }
        } catch (Throwable t) {
            adapterInfo = "error:" + t;
        }
        int adapterCount = count;
        // A successfully read adapter count is authoritative, including zero. Model counts
        // are only a fallback when RecyclerView/its adapter is not available; taking max()
        // here can preserve stale slots after the adapter has removed items.
        int modelCount = dockPinnedCount + dockRecentCount
                + dockDividerCount + dockFixedCount;
        if (!adapterCountKnown) count = modelCount;
        LogGate.log(TAG + ": adaptive Dock item counts adapter=" + adapterCount
                + " (" + adapterInfo + ") pinned=" + dockPinnedCount + " recent=" + dockRecentCount
                + " widthSlots=" + count);
        if (count < 1) return;

        int slotWidth = 0;
        View firstVisible = null;
        View secondVisible = null;
        for (int i = 0; i < apps.getChildCount(); i++) {
            View child = apps.getChildAt(i);
            if (child == null || child.getVisibility() != View.VISIBLE || child.getWidth() <= 0) continue;
            if (firstVisible == null) firstVisible = child;
            else if (secondVisible == null) secondVisible = child;
        }
        if (firstVisible != null) {
            slotWidth = firstVisible.getWidth();
            ViewGroup.LayoutParams childLp = firstVisible.getLayoutParams();
            if (childLp instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) childLp;
                slotWidth += margins.leftMargin + margins.rightMargin;
            }
        }
        // RecyclerView item decorations/spacing are not part of child LayoutParams.
        // When two tiles are laid out, use their actual pitch so 10+ items do not
        // silently consume the notification/status area.
        if (firstVisible != null && secondVisible != null) {
            int pitch = Math.abs(secondVisible.getLeft() - firstVisible.getLeft());
            if (pitch > slotWidth) slotWidth = pitch;
        }
        if (slotWidth <= 0) return;

        // The RecyclerView may attach only the currently visible tiles. Use the adapter/model
        // count as the minimum full-content width so additional recent apps expand the panel
        // instead of being clipped to the old viewport. Keep a larger measured extent if present.
        int contentLeft = Integer.MAX_VALUE;
        int contentRight = 0;
        for (int i = 0; i < apps.getChildCount(); i++) {
            View child = apps.getChildAt(i);
            if (child == null || child.getVisibility() != View.VISIBLE) continue;
            contentLeft = Math.min(contentLeft, child.getLeft());
            contentRight = Math.max(contentRight, child.getRight());
        }
        final int visibleContentPx = contentRight > contentLeft && contentLeft != Integer.MAX_VALUE
                ? contentRight - contentLeft : 0;
        final int contentPx = Math.max(visibleContentPx, slotWidth * count);
        final ViewGroup.LayoutParams appsLp = apps.getLayoutParams();
        if (appsLp == null) return;

        View bar = apps;
        while (bar.getParent() instanceof View) {
            bar = (View) bar.getParent();
            if ("com.oculus.panelapp.anytimeui.bar.BarView".equals(bar.getClass().getName())) break;
        }

        // Resolve the stock Library control from the actual AnytimeUI BarView root.
        // Activity decor alone may not contain the dock's independently hosted view tree.
        armLibraryButton(bar, PKG_SYSTEMUX);
        alignLibraryButtonRight(bar);

        // The strip is right-aligned inside the BarView (its right edge is the bar's right
        // edge). Give it exactly the content width and shift it left by half of the spare
        // space so the icon row sits centred in the bar. The padding is reset in case an
        // older build left one behind.
        int statusRight = 0;
        for (int i = 0; i < ((ViewGroup) bar).getChildCount(); i++) {
            View child = ((ViewGroup) bar).getChildAt(i);
            if (child != null && STATUS_VIEW_CLASS.equals(child.getClass().getName())) {
                statusRight = Math.max(statusRight, child.getRight());
            }
        }
        final int left0 = statusRight + DOCK_CENTER_GAP_PX;
        final int targetPanel = Math.max(contentPx + 2 * (statusRight + 8),
                Math.min(3600, contentPx + 2 * left0 + configuredDockLengthExtra()));
        final float centerShift = (targetPanel - contentPx) / 2f;
        boolean changed = false;
        if (apps.getPaddingLeft() != 0 || apps.getPaddingRight() != 0) {
            apps.setPadding(0, apps.getPaddingTop(), 0, apps.getPaddingBottom());
            changed = true;
        }
        if (appsLp.width != contentPx) {
            appsLp.width = contentPx;
            apps.setLayoutParams(appsLp);
            changed = true;
        }
        if (Math.abs(apps.getTranslationX() + centerShift) > 0.5f) {
            apps.setTranslationX(-centerShift);
            changed = true;
        }
        if (changed) {
            apps.requestLayout();
            LogGate.log(TAG + ": adaptive Dock centred strip content=" + contentPx
                    + " panel=" + targetPanel + " shift=" + centerShift
                    + " items=" + count);
        }
        requestOuterPanelResize(apps, contentPx);
    }

    /**
     * Drops Lightning from the dock's own "recently used" list.
     *
     * <p>The dock is not filled from the library model the filters above rewrite. It reads
     * AUI_PREFERENCES:{@code aui_bar_apps_history}, a JSON array of
     * {@code {packageName,type,lastActiveTimeSeconds,platformName}}. Launching Lightning with
     * the Library button puts it at the head of that list, so it reappears in the dock on the
     * next refresh even though every other filter removed it.
     *
     * <p>The pref is read far more often than it is written, so the hook rewrites the returned
     * string rather than the stored file: the dock never sees Lightning, and nothing is written
     * on every read.
     */
    private static void installDockHistoryFilter(ClassLoader cl) {
        try {
            Class<?> sp = Class.forName("android.app.SharedPreferencesImpl", false, cl);
            java.util.Set<XC_MethodHook.Unhook> hooks =
                    XposedBridge.hookAllMethods(sp, "getString", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (param.args == null || param.args.length < 1) return;
                        if (!"aui_bar_apps_history".equals(param.args[0])) return;
                        Object result = param.getResult();
                        if (!(result instanceof String)) return;
                        try {
                            org.json.JSONArray history = new org.json.JSONArray((String) result);
                            java.util.ArrayList<String> packages = new java.util.ArrayList<>();
                            for (int i = 0; i < history.length(); i++) {
                                org.json.JSONObject entry = history.optJSONObject(i);
                                if (entry != null) packages.add(entry.optString("packageName",
                                        entry.optString("appPackageName", "?")));
                            }
                            LogGate.log(TAG + ": dock history source entries=" + history.length()
                                    + " packages=" + packages);
                        } catch (Throwable ignored) { }
                        String filtered = filterDockHistoryJson((String) result);
                        if (filtered != null && !filtered.equals(result)) {
                            param.setResult(filtered);
                            LogGate.log(TAG + ": dock history filtered: Lightning removed");
                        }
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + ": dock history filter failed: " + t);
                    }
                }
            });
            String message = TAG + ": dock history filter hooks="
                    + (hooks == null ? 0 : hooks.size());
            LogGate.log(message);
            XposedBridge.log(message);
        } catch (Throwable t) {
            LogGate.log(TAG + ": dock history filter install failed: " + t);
            XposedBridge.log(TAG + ": dock history filter install failed: " + t);
        }
    }

    /** Removes hidden packages from {@code aui_bar_apps_history}; returns null when unchanged. */
    private static String filterDockHistoryJson(String json) {
        try {
            if (launcherAllowedInDock()) return null;
            org.json.JSONArray arr = new org.json.JSONArray(json);
            org.json.JSONArray out = new org.json.JSONArray();
            int removed = 0;
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject o = arr.optJSONObject(i);
                if (o == null) {
                    out.put(arr.get(i));
                    continue;
                }
                String pkg = o.optString("packageName", o.optString("appPackageName", ""));
                // Only Lightning is dropped here: browser/store/messenger/share entries can be
                // legitimate targets of the Library button and are handled by the other filters.
                if (isLightningPackage(pkg)) {
                    removed++;
                } else {
                    out.put(o);
                }
            }
            return removed > 0 ? out.toString() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean isLightningPackage(String pkg) {
        if (pkg == null) return false;
        return LIGHTNING_SIDELOAD_PKG.equals(pkg) || LIGHTNING_METASTORE_PKG.equals(pkg);
    }

    /**
     * Reads the "show launcher in dock" setting, cached for a second.
     *
     * <p>These hooks run inside System UX, so the value comes from the system settings the
     * settings screen writes. The default hides the tile.
     */
    private static boolean launcherAllowedInDock() {
        final long now = android.os.SystemClock.uptimeMillis();
        if (now - dockPrefReadAt < 1000) return launcherAllowed;
        dockPrefReadAt = now;
        try {
            Class<?> thread = Class.forName("android.app.ActivityThread");
            java.lang.reflect.Method current = thread.getDeclaredMethod("currentApplication");
            current.setAccessible(true);
            Object app = current.invoke(null);
            if (app instanceof android.content.Context) {
                launcherAllowed = Prefs.showLauncherInDock((android.content.Context) app);
            }
        } catch (Throwable ignored) {
            // Keep the previous value; the default stays "hidden".
        }
        return launcherAllowed;
    }

    private static volatile boolean launcherAllowed = false;
    private static volatile long dockPrefReadAt = 0;

    private static volatile Class<?> pinStoreIface;
    private static volatile String pinMaxMethod;
    private static volatile String pinListMethod;
    private static volatile boolean pinListLogged;
    private static final java.util.Set<String> HIDDEN_PINS = new java.util.HashSet<>(
            java.util.Arrays.asList("com.oculus.browser", "com.oculus.store",
                    "com.oculus.socialplatform", "messenger_system_app",
                    LIGHTNING_SIDELOAD_PKG, LIGHTNING_METASTORE_PKG));
    private static volatile boolean pinStoreHooked;
    private static volatile boolean pinLimitLogged;
    // Counts are captured from the actual SystemUX pin store and recent-app model.
    private static volatile int dockPinnedCount;
    private static volatile int dockRecentCount;
    private static volatile int dockFixedCount;
    private static volatile int dockDividerCount;
    private static final java.util.Set<Class<?>> PIN_HOOKED =
            java.util.Collections.synchronizedSet(new java.util.HashSet<Class<?>>());

    /**
     * The dock's pin store is an obfuscated interface exposed as a binder field. Its shape is
     * stable: one no-arg int method (max pins) and one no-arg ArrayList method (pinned list).
     * Hooking max() raises the can-pin gate, the save() check and the loader in one place.
     */
    private static void installPinLimit(XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            ClassLoader cl = lpparam.classLoader;
            Class<?> binder = Class.forName(PIN_BINDER, false, cl);
            Class<?> iface = null;
            String maxMethod = null;
            for (java.lang.reflect.Field f : binder.getDeclaredFields()) {
                Class<?> t = f.getType();
                if (!t.isInterface()) continue;
                int ints = 0;
                boolean hasList = false;
                String intName = null;
                String listName = null;
                for (java.lang.reflect.Method m : t.getDeclaredMethods()) {
                    if (m.getParameterTypes().length != 0) continue;
                    if (m.getReturnType() == int.class) {
                        intName = m.getName();
                        ints++;
                    }
                    if (m.getReturnType() == java.util.ArrayList.class) {
                        hasList = true;
                        listName = m.getName();
                    }
                }
                if (ints == 1 && hasList) {
                    iface = t;
                    maxMethod = intName;
                    pinListMethod = listName;
                    break;
                }
            }
            if (iface == null) {
                LogGate.log(TAG + ": pin store interface not found in " + PIN_BINDER);
                return;
            }
            pinStoreIface = iface;
            pinMaxMethod = maxMethod;

            // Hook every class that implements the interface directly in the dex. This works
            // without a live store instance, so max() is raised before the dock first asks.
            try {
                java.util.List<String> impls = findPinImplementers(cl, iface.getName());
                for (String name : impls) {
                    try {
                        hookPinMax(Class.forName(name, false, cl));
                    } catch (Throwable t) {
                        LogGate.log(TAG + ": pin implementer " + name + " failed: " + t);
                    }
                }
                LogGate.log(TAG + ": pin dex implementers=" + impls.size());
            } catch (Throwable t) {
                LogGate.log(TAG + ": pin dex scan failed: " + t);
            }

            // The store can be a static singleton; scan those before any binder call happens.
            for (Class<?> c = binder; c != null && c != Object.class; c = c.getSuperclass()) {
                for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                    try {
                        LogGate.log(TAG + ": pin binder field " + c.getSimpleName() + "."
                                + f.getName() + " : " + f.getType().getSimpleName()
                                + (java.lang.reflect.Modifier.isStatic(f.getModifiers()) ? " static" : ""));
                        if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                            f.setAccessible(true);
                            Object v = f.get(null);
                            if (v != null && iface.isInstance(v)) hookPinMax(v.getClass());
                        }
                    } catch (Throwable ignored) { }
                }
            }

            final XC_MethodHook scan = new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    findAndHookPinStore(param.thisObject, null);
                }
            };
            java.util.Set<String> names = new java.util.HashSet<>();
            for (java.lang.reflect.Method m : binder.getDeclaredMethods()) {
                int mod = m.getModifiers();
                if (java.lang.reflect.Modifier.isStatic(mod)
                        || java.lang.reflect.Modifier.isAbstract(mod)) continue;
                names.add(m.getName());
            }
            int armed = 0;
            for (String name : names) {
                try {
                    XposedBridge.hookAllMethods(binder, name, scan);
                    armed++;
                } catch (Throwable ignored) { }
            }
            try {
                XposedBridge.hookAllConstructors(binder, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        findAndHookPinStore(param.thisObject, param.args);
                    }
                });
            } catch (Throwable t) {
                LogGate.log(TAG + ": pin binder constructor hook failed: " + t);
            }
            LogGate.log(TAG + ": pin limit armed (iface=" + iface.getName()
                    + ", max=" + maxMethod + ", limit=" + configuredDockPinLimit()
                    + ", binder methods=" + armed + ")");
        } catch (Throwable t) {
            LogGate.log(TAG + ": pin limit install failed: " + t);
        }
    }

    private static boolean isHiddenPin(Object item) {
        if (item == null) return false;
        String text = String.valueOf(item);
        for (String pkg : HIDDEN_PINS) {
            if (text.contains(pkg)) return true;
        }
        for (Class<?> c = item.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                try {
                    if (f.getType() != String.class) continue;
                    f.setAccessible(true);
                    Object v = f.get(item);
                    if (v instanceof String && HIDDEN_PINS.contains(v)) return true;
                } catch (Throwable ignored) { }
            }
        }
        return false;
    }

    /** Reads the APK dex directly and returns classes that implement {@code ifaceName}. */
    private static java.util.List<String> findPinImplementers(ClassLoader cl, String ifaceName) {
        java.util.List<String> apks = new java.util.ArrayList<>();
        try {
            java.lang.reflect.Field pathListField = null;
            for (Class<?> c = cl.getClass(); c != null && c != Object.class && pathListField == null;
                 c = c.getSuperclass()) {
                try { pathListField = c.getDeclaredField("pathList"); } catch (NoSuchFieldException ignored) { }
            }
            if (pathListField != null) {
                pathListField.setAccessible(true);
                Object pathList = pathListField.get(cl);
                java.lang.reflect.Field dexElementsField = null;
                for (Class<?> c = pathList.getClass(); c != null && c != Object.class && dexElementsField == null;
                     c = c.getSuperclass()) {
                    try { dexElementsField = c.getDeclaredField("dexElements"); } catch (NoSuchFieldException ignored) { }
                }
                if (dexElementsField != null) {
                    dexElementsField.setAccessible(true);
                    Object[] elements = (Object[]) dexElementsField.get(pathList);
                    if (elements != null) {
                        for (Object el : elements) {
                            try {
                                java.lang.reflect.Field f = el.getClass().getDeclaredField("dexFile");
                                f.setAccessible(true);
                                Object df = f.get(el);
                                Object name = df != null ? df.getClass().getMethod("getName").invoke(df) : null;
                                if (name instanceof String) apks.add((String) name);
                            } catch (Throwable ignored) { }
                        }
                    }
                }
            }
        } catch (Throwable ignored) { }
        java.util.List<String> out = new java.util.ArrayList<>();
        String target = "L" + ifaceName.replace('.', '/') + ";";
        for (String apk : apks) {
            try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(apk)) {
                java.util.Enumeration<? extends java.util.zip.ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    java.util.zip.ZipEntry e = en.nextElement();
                    String n = e.getName();
                    if (!n.startsWith("classes") || !n.endsWith(".dex") || n.contains("/")) continue;
                    try (java.io.InputStream in = zf.getInputStream(e)) {
                        scanPinDex(readAll(in, (int) e.getSize()), target, out);
                    } catch (Throwable ignored) { }
                }
            } catch (Throwable ignored) { }
        }
        return out;
    }

    private static byte[] readAll(java.io.InputStream in, int hint) throws java.io.IOException {
        java.io.ByteArrayOutputStream bos =
                new java.io.ByteArrayOutputStream(Math.max(hint, 1 << 16));
        byte[] buf = new byte[1 << 16];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    private static void scanPinDex(byte[] dex, String targetDescriptor, java.util.List<String> out) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(dex).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int stringIdsSize = b.getInt(0x38), stringIdsOff = b.getInt(0x3c);
        int typeIdsSize = b.getInt(0x40), typeIdsOff = b.getInt(0x44);
        int classDefsSize = b.getInt(0x60), classDefsOff = b.getInt(0x64);

        byte[] want = targetDescriptor.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        int wantString = -1;
        for (int i = 0; i < stringIdsSize; i++) {
            if (pinStringEquals(b, b.getInt(stringIdsOff + i * 4), want)) {
                wantString = i;
                break;
            }
        }
        if (wantString < 0) return;
        int wantType = -1;
        for (int i = 0; i < typeIdsSize; i++) {
            if (b.getInt(typeIdsOff + i * 4) == wantString) {
                wantType = i;
                break;
            }
        }
        if (wantType < 0) return;

        for (int i = 0; i < classDefsSize; i++) {
            int def = classDefsOff + i * 32;
            int interfacesOff = b.getInt(def + 12);
            if (interfacesOff == 0) continue;
            int count = b.getInt(interfacesOff);
            for (int k = 0; k < count; k++) {
                if ((b.getShort(interfacesOff + 4 + k * 2) & 0xffff) == wantType) {
                    int classType = b.getInt(def);
                    String d = pinReadString(b,
                            b.getInt(stringIdsOff + b.getInt(typeIdsOff + classType * 4) * 4));
                    if (d.length() > 2 && d.charAt(0) == 'L' && d.endsWith(";")) {
                        out.add(d.substring(1, d.length() - 1).replace('/', '.'));
                    }
                    break;
                }
            }
        }
    }

    private static boolean pinStringEquals(java.nio.ByteBuffer b, int off, byte[] want) {
        while ((b.get(off++) & 0x80) != 0) { /* skip uleb128 */ }
        for (byte w : want) if (b.get(off++) != w) return false;
        return b.get(off) == 0;
    }

    private static String pinReadString(java.nio.ByteBuffer b, int off) {
        while ((b.get(off++) & 0x80) != 0) { /* skip uleb128 */ }
        int end = off;
        while (b.get(end) != 0) end++;
        byte[] bytes = new byte[end - off];
        for (int i = 0; i < bytes.length; i++) bytes[i] = b.get(off + i);
        return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static void findAndHookPinStore(Object binder, Object[] ctorArgs) {
        if (pinStoreHooked || binder == null) return;
        Class<?> iface = pinStoreIface;
        if (iface == null) return;
        try {
            Object store = null;
            if (ctorArgs != null) {
                for (Object a : ctorArgs) {
                    if (a != null && iface.isInstance(a)) { store = a; break; }
                }
            }
            if (store == null) {
                for (Class<?> c = binder.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                    for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                        if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                        try {
                            f.setAccessible(true);
                            Object v = f.get(binder);
                            if (v != null && iface.isInstance(v)) { store = v; break; }
                        } catch (Throwable ignored) { }
                    }
                    if (store != null) break;
                }
            }
            if (store != null) hookPinMax(store.getClass());
        } catch (Throwable t) {
            LogGate.log(TAG + ": pin store scan failed: " + t);
        }
    }

    private static void hookPinMax(Class<?> impl) {
        if (!PIN_HOOKED.add(impl)) return;
        try {
            XC_MethodHook raise = new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    Object r = param.getResult();
                    int limit = configuredDockPinLimit();
                    if (r instanceof Integer && ((Integer) r) != limit) {
                        // The stock service may report 20; enforce the configured ceiling.
                        param.setResult(limit);
                        if (!pinLimitLogged) {
                            pinLimitLogged = true;
                            LogGate.log(TAG + ": dock pin limit " + r + " -> " + limit);
                        }
                    }
                }
            };
            int hooked = 0;
            for (Class<?> c = impl; c != null && c != Object.class; c = c.getSuperclass()) {
                java.util.Set<XC_MethodHook.Unhook> set =
                        XposedBridge.hookAllMethods(c, pinMaxMethod, raise);
                if (set != null) hooked += set.size();
            }
            if (hooked == 0) throw new NoSuchMethodException(pinMaxMethod);

            if (pinListMethod != null) {
                XC_MethodHook filter = new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        Object r = param.getResult();
                        if (!(r instanceof java.util.List)) return;
                        java.util.List<?> list = (java.util.List<?>) r;
                        if (!pinListLogged && !list.isEmpty()) {
                            pinListLogged = true;
                            Object first = list.get(0);
                            if (first == null) return;
                            StringBuilder sb = new StringBuilder();
                            for (Class<?> c = first.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                                for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                                    try {
                                        f.setAccessible(true);
                                        Object v = f.get(first);
                                        if (v instanceof String) sb.append(f.getName()).append('=').append(v).append(' ');
                                    } catch (Throwable ignored) { }
                                }
                            }
                            LogGate.log(TAG + ": pin item " + first.getClass().getName()
                                    + " " + sb + "| " + first);
                        }
                        int limit = configuredDockPinLimit();
                        int kept = 0;
                        for (java.util.Iterator<?> it = list.iterator(); it.hasNext(); ) {
                            Object item = it.next();
                            if (isHiddenPin(item) || kept >= limit) {
                                it.remove();
                            } else {
                                kept++;
                            }
                        }
                        dockPinnedCount = list.size();
                        LogGate.log(TAG + ": pin store visible entries=" + dockPinnedCount
                                + " configured limit=" + configuredDockPinLimit());
                    }
                };
                for (Class<?> c = impl; c != null && c != Object.class; c = c.getSuperclass()) {
                    XposedBridge.hookAllMethods(c, pinListMethod, filter);
                }
            }

            pinStoreHooked = true;
            LogGate.log(TAG + ": pin max hooked on " + impl.getName());
        } catch (Throwable t) {
            LogGate.log(TAG + ": pin max hook failed on " + impl.getName() + ": " + t);
        }
    }

    /**
     * Intercepts the click at {@code View.performClick}, not at the listener: the app replaces
     * its OnClickListener after our layout pass, which is why replacing the listener alone still
     * opened the stock Library. Long press runs the captured stock click action.
     */
    private static void hookLibraryClicks() {
        try {
            XposedBridge.hookAllMethods(View.class, "performClick", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (Boolean.TRUE.equals(LIBRARY_STOCK_CLICK_BYPASS.get())) return;
                    View v = param.thisObject instanceof View ? (View) param.thisObject : null;
                    if (!isLibraryTarget(v)) return;
                    // With remapping disabled, let Horizon execute its original click immediately.
                    // Delaying/replaying the stock listener caused intermittent no-op clicks.
                    if (!Prefs.libraryRemap(v.getContext())) return;
                    View root = findLibraryRoot(v);
                    if (root == null) root = v;
                    if (wasRecentlyHeld(root)) {
                        LogGate.log(TAG + ": click suppressed after Library hold");
                        param.setResult(Boolean.TRUE);
                        return;
                    }
                    handleLibraryTap(root, v, v.getContext());
                    // The original click is replayed after the double-tap window expires.
                    param.setResult(Boolean.TRUE);
                }
            });
            XposedBridge.hookAllMethods(View.class, "dispatchTouchEvent", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    View touched = param.thisObject instanceof View ? (View) param.thisObject : null;
                    if (!isLibraryTarget(touched) || param.args == null
                            || param.args.length == 0 || !(param.args[0] instanceof MotionEvent)) return;
                    handleLibraryTouchEvent(touched, (MotionEvent) param.args[0]);
                }
            });
            XposedBridge.hookAllMethods(View.class, "performLongClick", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    View touched = param.thisObject instanceof View ? (View) param.thisObject : null;
                    if (!isLibraryTarget(touched)) return;
                    View root = findLibraryRoot(touched);
                    if (root == null) return;
                    triggerLibraryLongPress(touched, root, "native");
                    param.setResult(Boolean.TRUE);
                }
            });
            XposedBridge.hookAllMethods(View.class, "onAttachedToWindow", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    View v = param.thisObject instanceof View ? (View) param.thisObject : null;
                    if (v == null || !isLibraryTarget(v)) return;
                    if (isLibraryView(v) || v.isClickable() || v.isLongClickable()) {
                        v.setLongClickable(true);
                    }
                    if (isLibraryView(v)) {
                        libraryView = new WeakReference<>(v);
                        LogGate.log(TAG + ": library root armed on attach");
                    }
                }
            });
            LogGate.log(TAG + ": library tap/double-tap/hold touch hooks installed");
        } catch (Throwable t) {
            LogGate.log(TAG + ": library click hook failed: " + t);
        }
    }

    private static void handleLibraryTouchEvent(final View touched, MotionEvent event) {
        final View root = findLibraryRoot(touched);
        if (root == null) return;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                beginLibraryHold(root, event);
                break;
            case MotionEvent.ACTION_MOVE:
                updateLibraryHold(root, touched, event);
                break;
            case MotionEvent.ACTION_UP:
                finishLibraryHold(root);
                break;
            case MotionEvent.ACTION_CANCEL:
                // XR dock targets can transfer the ray gesture between nested views.
                // Treat CANCEL as a possible hand-off; movement still cancels a real drag.
                updateLibraryHold(root, touched, event);
                break;
            default:
                break;
        }
    }

    private static void beginLibraryHold(final View root, MotionEvent event) {
        synchronized (LIBRARY_HOLD_LOCK) {
            if (libraryHoldRoot == root && pendingLibraryHold != null) return;
            if (pendingLibraryHold != null) LIBRARY_TAP_HANDLER.removeCallbacks(pendingLibraryHold);
            libraryHoldRoot = root;
            libraryHoldDownX = event.getRawX();
            libraryHoldDownY = event.getRawY();
            final Runnable hold = new Runnable() {
                @Override public void run() {
                    synchronized (LIBRARY_HOLD_LOCK) {
                        if (pendingLibraryHold != this || libraryHoldRoot != root) return;
                        pendingLibraryHold = null;
                    }
                    triggerLibraryLongPress(root, root, "touch-timeout");
                }
            };
            pendingLibraryHold = hold;
            LIBRARY_TAP_HANDLER.postDelayed(hold, LIBRARY_HOLD_TIMEOUT_MS);
        }
    }

    private static void updateLibraryHold(View root, View touched, MotionEvent event) {
        synchronized (LIBRARY_HOLD_LOCK) {
            if (libraryHoldRoot != root || pendingLibraryHold == null) return;
            float dx = event.getRawX() - libraryHoldDownX;
            float dy = event.getRawY() - libraryHoldDownY;
            int touchSlop = ViewConfiguration.get(touched.getContext()).getScaledTouchSlop();
            float density = touched.getResources().getDisplayMetrics().density;
            // Controller-ray jitter is larger than finger touch slop on a flat screen.
            int slop = Math.max(Math.round(touchSlop * 2.5f), Math.round(28f * density));
            if ((dx * dx) + (dy * dy) > (float) slop * slop) {
                LIBRARY_TAP_HANDLER.removeCallbacks(pendingLibraryHold);
                pendingLibraryHold = null;
                libraryHoldRoot = null;
            }
        }
    }

    private static void finishLibraryHold(View root) {
        synchronized (LIBRARY_HOLD_LOCK) {
            if (libraryHoldRoot != root) return;
            if (pendingLibraryHold != null) {
                LIBRARY_TAP_HANDLER.removeCallbacks(pendingLibraryHold);
                pendingLibraryHold = null;
            }
            libraryHoldRoot = null;
        }
    }

    private static void triggerLibraryLongPress(View touched, View root, String source) {
        cancelPendingLibraryTap(root);
        long now = android.os.SystemClock.uptimeMillis();
        synchronized (LIBRARY_LONG_CLICK_LOCK) {
            if (lastLibraryLongClickRoot == root
                    && now - lastLibraryLongClickAt < LIBRARY_LONG_CLICK_DEBOUNCE_MS) {
                LogGate.log(TAG + ": duplicate Library hold suppressed (" + source + ")");
                return;
            }
            lastLibraryLongClickRoot = root;
            lastLibraryLongClickAt = now;
        }
        synchronized (LIBRARY_HOLD_LOCK) {
            lastLibraryHoldRoot = root;
            lastLibraryHoldAt = now;
            if (pendingLibraryHold != null) {
                LIBRARY_TAP_HANDLER.removeCallbacks(pendingLibraryHold);
                pendingLibraryHold = null;
            }
            libraryHoldRoot = null;
        }
        LogGate.log(TAG + ": Library hold -> stock Library (" + source + ")");
        performStockLibraryClick(touched, root);
    }

    private static boolean wasRecentlyHeld(View root) {
        synchronized (LIBRARY_HOLD_LOCK) {
            return lastLibraryHoldRoot == root
                    && android.os.SystemClock.uptimeMillis() - lastLibraryHoldAt
                    < LIBRARY_LONG_CLICK_DEBOUNCE_MS;
        }
    }

    private static void handleLibraryTap(final View root, final View clicked, final Context context) {
        final long now = android.os.SystemClock.uptimeMillis();
        boolean doubleTap = false;
        synchronized (LIBRARY_TAP_LOCK) {
            if (pendingLibraryTap != null && pendingLibraryTapRoot == root) {
                long delta = now - pendingLibraryTapAt;
                if (delta >= LIBRARY_DUPLICATE_CLICK_GUARD_MS && delta <= LIBRARY_DOUBLE_TAP_MS) {
                    LIBRARY_TAP_HANDLER.removeCallbacks(pendingLibraryTap);
                    pendingLibraryTap = null;
                    pendingLibraryTapRoot = null;
                    doubleTap = true;
                } else if (delta < LIBRARY_DUPLICATE_CLICK_GUARD_MS) {
                    // The same physical tap can be reported by a nested dock view and its parent.
                    return;
                } else {
                    LIBRARY_TAP_HANDLER.removeCallbacks(pendingLibraryTap);
                    pendingLibraryTap = null;
                    pendingLibraryTapRoot = null;
                }
            } else if (pendingLibraryTap != null) {
                LIBRARY_TAP_HANDLER.removeCallbacks(pendingLibraryTap);
                pendingLibraryTap = null;
                pendingLibraryTapRoot = null;
            }

            if (!doubleTap) {
                pendingLibraryTapRoot = root;
                pendingLibraryTapAt = now;
                final View clickedView = clicked;
                final Runnable tap = new Runnable() {
                    @Override public void run() {
                        synchronized (LIBRARY_TAP_LOCK) {
                            if (pendingLibraryTap != this) return;
                            pendingLibraryTap = null;
                            pendingLibraryTapRoot = null;
                        }
                        performSingleLibraryAction(clickedView, root, context);
                    }
                };
                pendingLibraryTap = tap;
                LIBRARY_TAP_HANDLER.postDelayed(tap, LIBRARY_DOUBLE_TAP_MS);
            }
        }
        if (doubleTap) {
            LogGate.log(TAG + ": library double tap -> task switcher");
            TaskManagerDialog.show(context);
        }
    }

    private static void cancelPendingLibraryTap(View root) {
        synchronized (LIBRARY_TAP_LOCK) {
            if (pendingLibraryTap != null && (root == null || pendingLibraryTapRoot == root)) {
                LIBRARY_TAP_HANDLER.removeCallbacks(pendingLibraryTap);
                pendingLibraryTap = null;
                pendingLibraryTapRoot = null;
            }
        }
    }

    private static void performSingleLibraryAction(View clicked, View root, Context context) {
        if (Prefs.libraryRemap(context)) {
            launchLightning(context);
            return;
        }
        performStockLibraryClick(clicked, root);
    }

    /**
     * Replay the actual View click instead of invoking a listener copied from the view tree.
     * SystemUX can replace the Library listener between layout and the deferred single tap;
     * calling performClick() at dispatch time always uses the current stock listener.
     */
    private static void performStockLibraryClick(View clicked, View root) {
        // The stock listener on this Horizon build behaves like a one-shot navigation
        // callback after the first launch. Re-entering it is unreliable on later holds.
        // Launch the verified stock LibraryActivity directly on every long press instead.
        Context context = root != null ? root.getContext()
                : (clicked != null ? clicked.getContext() : null);
        LogGate.log(TAG + ": long press -> explicit stock Library launch");
        launchStockLibrary(context);
    }

    private static void scheduleLibraryLaunchFallback(final Context context) {
        if (context == null) return;
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() {
                try {
                    ActivityManager manager = (ActivityManager)
                            context.getSystemService(Context.ACTIVITY_SERVICE);
                    java.util.List<ActivityManager.RunningTaskInfo> tasks =
                            manager == null ? null : manager.getRunningTasks(8);
                    if (tasks != null && !tasks.isEmpty()) {
                        ComponentName top = tasks.get(0).topActivity != null
                                ? tasks.get(0).topActivity : tasks.get(0).baseActivity;
                        if (top != null && "com.oculus.systemux".equals(top.getPackageName())
                                && top.getClassName().contains("panelapp.library.Library")) {
                            LogGate.log(TAG + ": stock Library listener opened " + top.getClassName());
                            return;
                        }
                    }
                } catch (Throwable t) {
                    LogGate.log(TAG + ": Library launch verification failed: " + t);
                }
                LogGate.log(TAG + ": stock Library listener did not foreground Library; fallback launch");
                launchStockLibrary(context);
            }
        }, 650L);
    }

    private static void launchStockLibrary(Context context) {
        if (context == null) return;

        // LibraryActivity is an exported singleTask with LAUNCHER+HOME filters. Relaunching it
        // through an explicit NEW_TASK intent is what actually works from SystemUX: moving a
        // task to the front needs REORDER_TASKS, which SystemUX does not hold, so that path
        // threw SecurityException and left the launch to a single best-effort startActivity.
        // Start with the explicit intent first, and if the Library still is not in front,
        // retry once the same way. That keeps the stock Library opening on every hold.
        final String libraryClass = "com.oculus.panelapp.library.LibraryActivity";
        final boolean alreadyFront = isStockLibraryInFront(libraryClass);
        if (alreadyFront) {
            // Already showing the Library: bring it to the front by relaunching it singleTask.
            LogGate.log(TAG + ": stock Library already in front; re-launching to refresh");
        }
        boolean launched = false;
        for (int attempt = 0; attempt < 2 && !launched; attempt++) {
            try {
                Intent intent = new Intent();
                intent.setComponent(new ComponentName("com.oculus.systemux", libraryClass));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                context.startActivity(intent);
                LogGate.log(TAG + ": stock Library launched explicitly (attempt " + (attempt + 1)
                        + "): " + libraryClass);
                launched = true;
            } catch (Throwable t) {
                LogGate.log(TAG + ": explicit stock Library launch failed (attempt "
                        + (attempt + 1) + "): " + t);
            }
        }

        // Fallback for builds that ignore the explicit intent: move the existing task forward.
        if (!launched) {
            try {
                android.app.ActivityManager manager = (android.app.ActivityManager)
                        context.getSystemService(Context.ACTIVITY_SERVICE);
                java.util.List<android.app.ActivityManager.RunningTaskInfo> tasks =
                        manager == null ? null : manager.getRunningTasks(32);
                if (tasks != null) {
                    for (android.app.ActivityManager.RunningTaskInfo task : tasks) {
                        if (task == null || task.id < 0) continue;
                        ComponentName base = task.baseActivity;
                        ComponentName top = task.topActivity;
                        if (isStockLibraryComponent(base, libraryClass)
                                || isStockLibraryComponent(top, libraryClass)) {
                            manager.moveTaskToFront(task.id, 0);
                            LogGate.log(TAG + ": existing stock Library task moved to front id="
                                    + task.id);
                            break;
                        }
                    }
                }
            } catch (Throwable t) {
                LogGate.log(TAG + ": existing Library task lookup failed: " + t);
            }
        }
    }

    /** True when the top of the activity stack is already the stock Library. */
    private static boolean isStockLibraryInFront(String libraryClass) {
        try {
            Class<?> thread = Class.forName("android.app.ActivityThread");
            java.lang.reflect.Method current = thread.getDeclaredMethod("currentApplication");
            current.setAccessible(true);
            Object app = current.invoke(null);
            if (!(app instanceof android.app.Application)) return false;
            android.app.ActivityManager manager = (android.app.ActivityManager)
                    ((android.app.Application) app).getSystemService(Context.ACTIVITY_SERVICE);
            if (manager == null) return false;
            java.util.List<android.app.ActivityManager.RunningTaskInfo> tasks =
                    manager.getRunningTasks(4);
            if (tasks == null || tasks.isEmpty()) return false;
            ComponentName top = tasks.get(0).topActivity;
            return isStockLibraryComponent(top, libraryClass);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isStockLibraryComponent(ComponentName component, String libraryClass) {
        return component != null
                && "com.oculus.systemux".equals(component.getPackageName())
                && libraryClass.equals(component.getClassName());
    }

    private static int libraryIdFor(Context c) {
        if (c == null) return 0;
        String pkg = c.getPackageName();
        int cached = libraryId;
        if (cached != 0 && pkg.equals(libraryPkg)) return cached;
        try {
            int id = c.getResources().getIdentifier(ID_LIBRARY, "id", pkg);
            if (id != 0) {
                libraryId = id;
                libraryPkg = pkg;
            }
            return id;
        } catch (Throwable t) {
            return 0;
        }
    }

    private static boolean isLibraryView(View v) {
        int id = libraryIdFor(v.getContext());
        return id != 0 && v.getId() == id;
    }

    private static boolean isLibraryTarget(View v) {
        if (v == null) return false;
        int id = libraryIdFor(v.getContext());
        if (id == 0) return false;
        View p = v;
        for (int i = 0; i < 12 && p != null; i++) {
            if (p.getId() == id) return true;
            android.view.ViewParent parent = p.getParent();
            p = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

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

        if (hideProfile) concealProfile(decor, pkg);
        if (hideCallBar) clearCallBarBackground(decor, pkg);
        if (Prefs.libraryRemap(decor.getContext())) armLibraryButton(decor, pkg);
        if (Prefs.hideNotifications(decor.getContext())) hideIds(decor, pkg, IDS_NOTIFICATIONS);
        if (Prefs.hideNotificationBadge(decor.getContext())) hideNotificationBadge(decor, pkg);
        if (Prefs.hidePassthrough(decor.getContext())) hideIds(decor, pkg, IDS_PASSTHROUGH);
        if (Prefs.batteryPercent(decor.getContext()) || Prefs.hideBatteryIcon(decor.getContext())) {
            // A failure here must never stop the layout watcher below from being installed.
            try {
                setupBattery(decor, pkg);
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
                                    concealProfile(decor, pkg);
                                }
                                if (Prefs.hideCallBar(decor.getContext())) {
                                    clearCallBarBackground(decor, pkg);
                                }
                                if (Prefs.libraryRemap(decor.getContext())) {
                                    armLibraryButton(decor, pkg);
                                }
                                if (Prefs.hideNotifications(decor.getContext())) {
                                    hideIds(decor, pkg, IDS_NOTIFICATIONS);
                                }
                                if (Prefs.hideNotificationBadge(decor.getContext())) {
                                    hideNotificationBadge(decor, pkg);
                                }
                                if (Prefs.hidePassthrough(decor.getContext())) {
                                    hideIds(decor, pkg, IDS_PASSTHROUGH);
                                }
                                if (Prefs.batteryPercent(decor.getContext())
                                        || Prefs.hideBatteryIcon(decor.getContext())) {
                                    try {
                                        setupBattery(decor, pkg);
                                    } catch (Throwable t) {
                                        logBatteryFailure(t);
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

    private static void hideNotificationBadge(View decor, String pkg) {
        setVisibilityById(decor, pkg, "notifications_badge", View.GONE);
        setVisibilityById(decor, pkg, "notifications_badge_container", View.GONE);
    }


    /**
     * Allows this module's own package to bind to the shell's private resize service.
     *
     * <p>Horizon OS restricts {@code com.oculus.vrshell.privateipc.IResizeIPCService} to system
     * components, so an ordinary app is rejected with a SecurityException. The check happens
     * inside VrShell, where this hook already runs; only our package is allowed through.
     */

    private static void hideIds(View decor, String pkg, String[] ids) {
        for (String id : ids) setVisibilityById(decor, pkg, id, View.GONE);
    }

    /**
     * Makes the call banner transparent instead of hiding it.
     *
     * <p>The banner keeps its text and controls; only solid backgrounds are cleared, so the
     * pill no longer draws an opaque plate over the scene. Idempotent: once cleared, the
     * background is null and later passes do nothing.
     */
    private static void clearCallBarBackground(View decor, String pkg) {
        int cleared = 0;
        for (String id : IDS_CALL_BAR) {
            View root = findById(decor, pkg, id);
            if (root == null) continue;
            cleared += clearBackgrounds(root, 0);
        }
        if (cleared > 0) {
            LogGate.log(TAG + ": call banner background cleared (" + cleared + " view(s))");
        }
    }

    private static int clearBackgrounds(View v, int depth) {
        if (v == null || depth > 8) return 0;
        int cleared = 0;
        try {
            if (v.getBackground() != null) {
                v.setBackground(null);
                cleared++;
            }
        } catch (Throwable t) {
            LogGate.log(TAG + ": clear background failed: " + t);
        }
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) {
                cleared += clearBackgrounds(group.getChildAt(i), depth + 1);
            }
        }
        return cleared;
    }

    // ── Battery percentage ───────────────────────────────────────────────────────────────

    private static final String ID_BATTERY_CONTAINER = "battery_icon_container";
    private static final String ID_STATUS_VIEW = "system_status_view";
    private static final int BATTERY_GAP_DP = 3;
    // No extra room after the percentage: the text should sit flush against the pill's edge.
    private static final int BATTERY_END_PAD_DP = 0;
    private static final int BATTERY_LOOSEN_DP = 0;

    private static int batteryFailLogs = 0;

    /** What was done to one battery container, so later layout passes can keep it that way. */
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

    /**
     * Adds a battery percentage label to the right of {@code battery_icon_container}.
     *
     * <p>The dock lives in SystemUX's own (obfuscated) ConstraintLayout, so this module's classes
     * must never be compiled against or cast to ConstraintLayout: that class is not visible from
     * the module's class loader and an {@code instanceof} against it throws or is always false.
     * Everything goes through plain {@link ViewGroup} and reflection on the battery's own
     * LayoutParams instead.
     */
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

    /** The app can reset widths when it relayouts the dock, so they are re-applied each pass. */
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

    /** The clock: the TextView whose text has ':', else the first TextView with text. */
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

    /**
     * Listen only while this status row is attached to the window. A dock can be rebuilt
     * during normal use; the sticky battery broadcast supplies the current value on reattach.
     */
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

    /**
     * Hides the whole avatar: the no-id CardView that wraps {@code profile_photo} (this is the
     * gray circle that stayed after hiding only the photo), the photo itself, the round button
     * background and the hit target. INVISIBLE keeps the slot, so nothing shifts.
     */
    private static void concealProfile(View decor, String pkg) {
        // Capture the width while the avatar is still in the layout, then keep it after GONE.
        // The status pill gets the freed 78 px instead of the whole dock shrinking.
        pinStatusWidth(decor, pkg);
        insetStatus(decor, pkg);
        View photo = findById(decor, pkg, ID_PROFILE_PHOTO);
        if (photo != null) {
            View parent = photo.getParent() instanceof View ? (View) photo.getParent() : null;
            if (parent != null && parent != decor
                    && parent.getClass().getName().toLowerCase().contains("cardview")) {
                setVisibility(parent, PROFILE_VISIBILITY, "profile card");
            } else if (parent != null) {
                LogGate.log(TAG + ": profile photo parent=" + parent.getClass().getName()
                        + " id=" + idName(parent));
            }
            setVisibility(photo, PROFILE_VISIBILITY, ID_PROFILE_PHOTO);
        }
        for (String id : IDS_PROFILE) setVisibilityById(decor, pkg, id, PROFILE_VISIBILITY);
    }

    /**
     * Freezes {@code system_status_view} at the width it had with the avatar, so hiding the
     * avatar widens the status row instead of shortening the whole dock bar.
     */
    private static void pinStatusWidth(View decor, String pkg) {
        View status = findStatusView(decor, pkg);
        if (status == null) return;
        Object saved = status.getTag(TAG_STATUS_WIDTH);
        if (saved instanceof Integer) {
            setWidth(status, (Integer) saved);
            return;
        }
        int width = status.getWidth();
        if (width <= 0) return;
        status.setTag(TAG_STATUS_WIDTH, width);
        setWidth(status, width);
    }

    private static void setWidth(View v, int width) {
        try {
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp != null && lp.width != width) {
                lp.width = width;
                v.setLayoutParams(lp);
            }
        } catch (Throwable t) {
            LogGate.log(TAG + ": width pin failed: " + t);
        }
    }

    /** The pill must not touch the rounded left edge of the dock bar. */
    private static void insetStatus(View decor, String pkg) {
        View status = findStatusView(decor, pkg);
        if (status == null) return;
        int dp = Prefs.dockInset(decor.getContext());
        if (dp <= 0) dp = STATUS_INSET_DP;
        float inset = dp * decor.getResources().getDisplayMetrics().density;
        if (Math.abs(status.getTranslationX() - inset) > 0.5f) {
            status.setTranslationX(inset);
        }
    }

    /**
     * Remembers the live library button and its stock click action. The click itself is
     * intercepted in {@link #hookLibraryClicks()}, so the app can replace its listener freely.
     */
    private static void armLibraryButton(View decor, String pkg) {
        View lib = findById(decor, pkg, ID_LIBRARY);
        if (lib == null) return;
        if (lib != libraryView.get()) {
            libraryView = new WeakReference<>(lib);
            LogGate.log(TAG + ": library armed; id=" + lib.getId()
                    + " class=" + lib.getClass().getName());
        }
        // Keep the root eligible for a long press. Child views are armed by their own
        // onAttachedToWindow callback so whichever child receives the touch can trigger it.
        lib.setLongClickable(true);
    }

    /** Align the Library control to the BarView's right edge using the same dp inset
     * as the clock/status pill on the left. The app strip remains independently centred. */
    private static void alignLibraryButtonRight(View bar) {
        if (bar == null || bar.getWidth() <= 0) return;
        View lib = findById(bar, PKG_SYSTEMUX, ID_LIBRARY);
        if (lib == null || lib.getWidth() <= 0) return;
        try {
            int[] barLocation = new int[2];
            int[] libraryLocation = new int[2];
            bar.getLocationOnScreen(barLocation);
            lib.getLocationOnScreen(libraryLocation);
            int insetDp = Prefs.dockInset(bar.getContext());
            if (insetDp <= 0) insetDp = STATUS_INSET_DP;
            float insetPx = insetDp * bar.getResources().getDisplayMetrics().density;
            float currentRight = libraryLocation[0] - barLocation[0] + lib.getWidth();
            float delta = bar.getWidth() - insetPx - currentRight;
            if (Math.abs(delta) > 0.75f) {
                lib.setTranslationX(lib.getTranslationX() + delta);
                LogGate.log(TAG + ": Library right aligned; inset=" + insetDp
                        + "dp delta=" + Math.round(delta) + "px");
            }
        } catch (Throwable t) {
            LogGate.log(TAG + ": Library right alignment failed: " + t);
        }
    }

    private static final class ClickAction {
        final View view;
        final View.OnClickListener listener;

        ClickAction(View view, View.OnClickListener listener) {
            this.view = view;
            this.listener = listener;
        }
    }

    private static View findLibraryRoot(View v) {
        int id = libraryIdFor(v == null ? null : v.getContext());
        View current = v;
        for (int i = 0; i < 12 && current != null; i++) {
            if (id != 0 && current.getId() == id) return current;
            android.view.ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return null;
    }

    /** Returns both the original listener and the exact child it was attached to. */
    private static ClickAction findClickAction(View v) {
        try {
            Object info = XposedHelpers.getObjectField(v, "mListenerInfo");
            if (info != null) {
                Object listener = XposedHelpers.getObjectField(info, "mOnClickListener");
                if (listener instanceof View.OnClickListener) {
                    return new ClickAction(v, (View.OnClickListener) listener);
                }
            }
        } catch (Throwable t) {
            LogGate.log(TAG + ": listener read failed on " + v.getClass().getName() + ": " + t);
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                ClickAction found = findClickAction(g.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void launchLightning(Context ctx) {
        // Prefer the regular sideloaded build. The Meta Store build uses the
        // ".metastore" applicationId suffix; both share the same launcher code.
        final String[] packages = {
                LIGHTNING_SIDELOAD_PKG,
                LIGHTNING_METASTORE_PKG
        };
        android.content.pm.PackageManager pm = ctx.getPackageManager();
        for (String packageName : packages) {
            try {
                Intent intent = pm.getLaunchIntentForPackage(packageName);
                if (intent == null) continue;
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(intent);
                LogGate.log(TAG + ": Lightning launched (" + packageName + ")");
                return;
            } catch (Throwable t) {
                LogGate.log(TAG + ": Lightning launch failed for "
                        + packageName + ": " + t);
            }
        }
        // The remap must never leave the Library button dead when Lightning is absent,
        // hidden by the package manager, or cannot be started.
        LogGate.log(TAG + ": Lightning unavailable; opening stock Horizon Library");
        launchStockLibrary(ctx);
    }

    /**
     * Prefer the stable resource id, but do not depend on it being present on every Horizon
     * build. The status view class and the battery container's child shape provide fallbacks.
     */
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

    /** Finds the battery ConstraintLayout without loading its implementation class. */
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

    private static View findById(View root, String pkg, String idName) {
        try {
            Resources res = root.getResources();
            int id = res.getIdentifier(idName, "id", pkg);
            if (id == 0) return null;
            return root.findViewById(id);
        } catch (Throwable t) {
            LogGate.log(TAG + ": find " + idName + " failed: " + t);
            return null;
        }
    }

    private static void setVisibilityById(View root, String pkg, String idName, int visibility) {
        View v = findById(root, pkg, idName);
        if (v != null) setVisibility(v, visibility, idName);
    }

    private static void setVisibility(View v, int visibility, String label) {
        try {
            if (v == null || v.getVisibility() == visibility) return;
            v.setVisibility(visibility);
            if (v.getTag(TAG_HIDDEN) == null) {
                v.setTag(TAG_HIDDEN, Boolean.TRUE);
                LogGate.log(TAG + ": " + (visibility == View.GONE ? "gone " : "invisible ")
                        + label + " (" + v.getClass().getName() + ")");
            }
        } catch (Throwable t) {
            LogGate.log(TAG + ": hide " + label + " failed: " + t);
        }
    }


    private static String idName(View v) {
        int id = v.getId();
        if (id == View.NO_ID) return "(no-id)";
        try {
            return v.getResources().getResourceEntryName(id);
        } catch (Throwable t) {
            return "(unknown)";
        }
    }
}
