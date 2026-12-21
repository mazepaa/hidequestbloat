package dev.hidequestbloat;
import android.app.Activity;
import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.res.Resources;
import android.os.Handler;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.util.*;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Complete dock and Library integration. These views share one native lifecycle. */
final class DockLibraryHook {
    private static final String TAG = "HideQuestBloat";
    private static final String PKG_SYSTEMUX = "com.oculus.systemux";
    private static final String PKG_VRSHELL = "com.oculus.vrshell";
    private static final String ID_LIBRARY = "navigation_button_library";
    private static final String LIGHTNING_SIDELOAD_PKG = "com.threethan.launcher";
    private static final String LIGHTNING_METASTORE_PKG = "com.threethan.launcher.metastore";
    private static final int STATUS_INSET_DP = 10;
    private static final int TAG_HIDDEN = 0x7ffa0201;
    private static final int TAG_STATUS_WIDTH = 0x7ffa0204;


    private static final int TAG_ADAPTIVE_WINDOW_LAYOUT_OBSERVER = 0x7ffa0214;
    private static final int TAG_DOCK_STRIP_TARGET_TRANSLATION = 0x7ffa0217;
    private static final java.util.Map<Object, java.lang.ref.WeakReference<ViewGroup>> DOCK_ADAPTER_VIEWS =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<Object, java.lang.ref.WeakReference<ViewGroup>>());
    private static final Set<Class<?>> LIBRARY_ACTIVITY_TOUCH_HOOKED_CLASSES =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<Class<?>, Boolean>()));
    private static final Set<Class<?>> LIBRARY_CLICK_HOOKED_CLASSES =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<Class<?>, Boolean>()));
    private static final Set<Class<?>> LIBRARY_LONG_CLICK_HOOKED_CLASSES =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<Class<?>, Boolean>()));
    private static volatile int libraryId = 0;
    private static volatile boolean libraryVisibilityMigrated;
    private static volatile String libraryPkg = "";
    private static final Object LIBRARY_TAP_LOCK = new Object();
    private static final Handler LIBRARY_TAP_HANDLER = new Handler(Looper.getMainLooper());
    private static View pendingLibraryTapRoot;
    private static Runnable pendingLibraryTap;
    private static View pendingLibraryHoldRoot;
    private static Runnable pendingLibraryHold;
    private static volatile boolean libraryTouchCaptured;
    private static volatile boolean dockModelCountsKnown;

    private static volatile boolean nativeCoreLoaded;
    private static native int nativeLibraryTapDecision(long root, long nowMs);
    private static native void nativeLibraryTapReset(long root);
    private static native long nativeLibraryDoubleTapTimeoutMs();
    private static native long nativeLibraryHoldTimeoutMs();
    private static native float nativeLibraryTouchSlop(float platformSlop, float density);
    private static native int nativeLibraryHoldBegin(long root, long nowMs, float x, float y);
    private static native int nativeLibraryHoldMove(long root, float x, float y, float slop);
    private static native void nativeLibraryHoldEnd(long root);
    private static native int nativeLibraryHoldExpired(long root, long nowMs);
    private static native boolean nativeLibraryWasRecentlyHeld(long root, long nowMs);
    private static native boolean nativeIsLibraryHiddenId(String value);
    private static native float nativeDockSyncPrepareTranslation(float targetTranslation);
    private static native float nativeDockSyncTranslation(float targetTranslation,
            int appLeft, int appRight, int statusRight, int libraryParentLeft);
    private static native int[] nativeComputeDockLayout(int slotWidth, int itemCount,
            int visibleContentWidth, int statusRight, int extraWidth, int libraryWidth,
            int edgeInset);
    private static native boolean[] nativeFilterPackages(String[] packageNames);
    private static native int[] nativeFilterDockItems(String[] packageNames, String[] itemKinds);
    private static native int[] nativeOrderDockItems(String[] itemKinds);
    private static native boolean nativeIsHiddenPackage(String packageName);
    private static native boolean nativeContainsHiddenPackage(String text);
    private static native boolean nativeIsLightningPackage(String packageName);

    private static void loadNativeCore() {
        if (nativeCoreLoaded) return;
        synchronized (DockLibraryHook.class) {
            if (nativeCoreLoaded) return;
            System.loadLibrary("vrshell_pathway");
            nativeCoreLoaded = true;
            LogGate.log(TAG + ": Rust dock core loaded in SystemUX");
        }
    }

    private DockLibraryHook() {}
    static void install(XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || !PKG_SYSTEMUX.equals(lpparam.packageName)) return;
        try {
            loadNativeCore();
            installNavigatorLibraryVisibilityFilter(lpparam.classLoader);
            installPinLimit(lpparam);
            installDynamicPinFilter(lpparam.classLoader);
            installDockHistoryFilter(lpparam.classLoader);
            installDynamicAppsAdapterFilter(lpparam.classLoader);
            installDynamicAppsDataSourceFilter(lpparam.classLoader);
            installDynamicAppsViewModelFilter(lpparam.classLoader);
            installAdaptiveDockWidth(lpparam.classLoader);
            LogGate.log("DockLibraryHook installed");
        } catch (Throwable t) { LogGate.log("DockLibraryHook install failed: " + t); }
    }
    static void apply(View decor, String pkg) {
        if (decor == null || !PKG_SYSTEMUX.equals(pkg)) return;
        armLibraryButton(decor);
    }

    private static void armLibraryButton(View decor) {
        int id = libraryIdFor(decor.getContext());
        if (id == 0) {
            LogGate.log(TAG + ": Library resource id unavailable");
            return;
        }
        View library = decor.findViewById(id);
        if (library == null) return;

        // Keep the stock Library control visible even when the dock is hosted in
        // a separate AnytimeUI window that Activity decor cannot reach.
        if (library.getVisibility() != View.VISIBLE) library.setVisibility(View.VISIBLE);
        if (library.getAlpha() != 1f) library.setAlpha(1f);
        hookLibraryActionMethod(library, "performClick", LIBRARY_CLICK_HOOKED_CLASSES);
        // Long press is owned by the Activity touch stream below. Do not intercept
        // performLongClick: that bypasses SystemUX's stock Library navigation path.
        LogGate.log(TAG + ": stock Library view armed id=" + id);
    }

/**
 * Disable animations applied directly to the stock Library button. The outer BarView
 * resize is performed by ResizeIPC and remains untouched, so the dock still animates
 * when its width expands or contracts.
 */
private static void installLibraryAnimationPolicy(ClassLoader cl) {
    if (libraryAnimationPolicyInstalled) return;
    synchronized (DockLibraryHook.class) {
        if (libraryAnimationPolicyInstalled) return;
        try {
            Class<?> animatorClass = Class.forName(
                    "android.view.ViewPropertyAnimator", false, cl);
            java.lang.reflect.Field targetField = null;
            for (Class<?> c = animatorClass; c != null && c != Object.class; c = c.getSuperclass()) {
                try {
                    targetField = c.getDeclaredField("mView");
                    targetField.setAccessible(true);
                    break;
                } catch (NoSuchFieldException ignored) { }
            }
            libraryAnimatorTargetField = targetField;
            XposedBridge.hookAllMethods(animatorClass, "start", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        java.lang.reflect.Field field = libraryAnimatorTargetField;
                        Object target = field == null ? null : field.get(param.thisObject);
                        if (!(target instanceof View)) return;
                        View view = (View) target;
                        int id = libraryIdFor(view.getContext());
                        if (id != 0 && view.getId() == id) {
                            // Make only the button's own property animation instantaneous.
                            // Parent BarView resizing remains animated by ResizeIPC.
                            ((android.view.ViewPropertyAnimator) param.thisObject).setDuration(0);
                        }
                    } catch (Throwable t) {
                        LogGate.log(TAG + ": Library animator policy failed: " + t);
                    }
                }
            });
            XposedBridge.hookAllMethods(View.class, "startAnimation", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        View view = (View) param.thisObject;
                        int id = libraryIdFor(view.getContext());
                        if (id != 0 && view.getId() == id
                                && param.args != null && param.args.length > 0
                                && param.args[0] instanceof android.view.animation.Animation) {
                            ((android.view.animation.Animation) param.args[0]).setDuration(0);
                        }
                    } catch (Throwable t) {
                        LogGate.log(TAG + ": Library legacy animation policy failed: " + t);
                    }
                }
            });
            libraryAnimationPolicyInstalled = true;
            LogGate.log(TAG + ": Library own animations disabled; panel resize animation retained");
        } catch (Throwable t) {
            LogGate.log(TAG + ": Library animation policy install failed: " + t);
        }
    }
}

/** Prevent the translated app strip from being clipped by the Dock's intermediate containers. */
private static void allowDockIconOverflow(View apps, View bar) {
    View current = apps;
    while (current instanceof View) {
        if (current instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) current;
            group.setClipChildren(false);
            group.setClipToPadding(false);
        }
        if (current == bar) break;
        android.view.ViewParent parent = current.getParent();
        current = parent instanceof View ? (View) parent : null;
    }
}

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
                    String[] packages = new String[source.size()];
                    String[] kinds = new String[source.size()];
                    for (int i = 0; i < source.size(); i++) {
                        Object item = source.get(i);
                        packages[i] = dynamicAdapterItemPackage(item);
                        kinds[i] = dockItemKind(item);
                    }

                    // Rust owns the policy mapping for APP/LIBRARY/DIVIDER/NAVIGATION_ITEM.
                    int[] decision = nativeFilterDockItems(
                            packages, kinds);
                    if (decision == null || decision.length != source.size() + 2) {
                        LogGate.log(TAG + ": Rust Dock filter returned an invalid result; source kept");
                        return;
                    }

                    java.util.ArrayList<Object> filtered = new java.util.ArrayList<>(source.size());
                    java.util.ArrayList<String> filteredKinds = new java.util.ArrayList<>(source.size());
                    for (int i = 0; i < source.size(); i++) {
                        if (decision[i + 2] != 0) {
                            filtered.add(source.get(i));
                            filteredKinds.add(kinds[i]);
                        }
                    }
                    dockPinnedCount = decision[0];
                    dockRecentCount = decision[1];
                    dockModelCountsKnown = true;

                    // Rust owns Dock ordering: pinned/recent/navigation retain their
                    // relative order and the Library slot is always the final item.
                    int[] order = nativeOrderDockItems(
                            filteredKinds.toArray(new String[0]));
                    if (order == null || order.length != filtered.size()) {
                        LogGate.log(TAG + ": Rust Dock order returned invalid plan; source kept");
                        return;
                    }
                    java.util.ArrayList<Object> ordered = new java.util.ArrayList<>(filtered.size());
                    boolean[] used = new boolean[filtered.size()];
                    for (int index : order) {
                        if (index < 0 || index >= filtered.size() || used[index]) {
                            LogGate.log(TAG + ": Rust Dock order contained invalid index; source kept");
                            return;
                        }
                        used[index] = true;
                        ordered.add(filtered.get(index));
                    }
                    boolean reordered = false;
                    for (int i = 0; i < order.length; i++) {
                        if (order[i] != i) { reordered = true; break; }
                    }
                    if (filtered.size() != source.size() || reordered) param.setResult(ordered);

                    LogGate.log(TAG + ": Rust Dock policy source=" + source.size()
                            + " pinned=" + dockPinnedCount
                            + " recent=" + dockRecentCount
                            + " removed=" + (source.size() - filtered.size())
                            + " libraryPosition=right-edge"
                            + " reordered=" + reordered
                            + " recentLimit=unlimited");
                } catch (Throwable t) {
                    XposedBridge.log(TAG + ": Rust Dock filter failed: " + t);
                    LogGate.log(TAG + ": Rust Dock filter failed: " + t);
                }
            }
        });
        String message = TAG + ": DynamicAppsViewModel Rust filter hooks A0V="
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
        String[] packages = new String[source.size()];
        for (int i = 0; i < source.size(); i++) {
            packages[i] = dynamicAdapterItemPackage(source.get(i));
        }
        boolean[] keep = nativeFilterPackages(packages);
        if (keep == null || keep.length != source.size()) return;
        java.util.ArrayList<Object> filtered = new java.util.ArrayList<>(source.size());
        for (int i = 0; i < source.size(); i++) {
            if (keep[i]) filtered.add(source.get(i));
        }
        int removed = source.size() - filtered.size();
        if (removed > 0) setObjectFieldCompat(owner, fieldName, filtered);
        String message = TAG + ": Rust DynamicAppsContentAdapter " + label
                + " items=" + source.size() + " hiddenRemoved=" + removed;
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
        String[] packages = new String[source.size()];
        for (int i = 0; i < source.size(); i++) {
            packages[i] = dynamicAdapterItemPackage(source.get(i));
        }
        boolean[] keep = nativeFilterPackages(packages);
        if (keep == null || keep.length != source.size()) return;
        java.util.ArrayList<Object> filtered = new java.util.ArrayList<>(source.size());
        for (int i = 0; i < source.size(); i++) {
            if (keep[i]) filtered.add(source.get(i));
        }
        int removed = source.size() - filtered.size();
        if (removed > 0) setObjectFieldCompat(adapter, "A0C", filtered);
        String message = TAG + ": Rust DynamicAppsContentAdapter items="
                + source.size() + " hiddenRemoved=" + removed;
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
    try {
        for (Class<?> cls = item.getClass();
             cls != null && cls != Object.class;
             cls = cls.getSuperclass()) {
            for (String fieldName : new String[]{"A00", "A08"}) {
                java.lang.reflect.Field field;
                try {
                    field = cls.getDeclaredField(fieldName);
                } catch (NoSuchFieldException ignored) {
                    continue;
                }
                if (field.getType() == int.class) continue;
                try {
                    field.setAccessible(true);
                    Object value = field.get(item);
                    if (value == null) continue;
                    String text = value instanceof Enum ? ((Enum<?>) value).name() : value.toString();
                    if ("APP".equals(text) || "LIBRARY".equals(text)
                            || "NAVIGATION_ITEM".equals(text) || "DIVIDER".equals(text)) {
                        return text;
                    }
                } catch (Throwable ignored) { }
            }
        }
    } catch (Throwable ignored) { }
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
        String[] packages = new String[arr.length()];
        for (int i = 0; i < arr.length(); i++) {
            org.json.JSONObject item = arr.optJSONObject(i);
            packages[i] = item == null ? null
                    : item.optString("appPackageName", item.optString("packageName", ""));
        }

        // JSON parsing and object preservation stay in Java; Rust applies the
        // package visibility policy in one batch, matching the other dock filters.
        boolean[] keep = nativeFilterPackages(packages);
        if (keep == null || keep.length != arr.length()) return null;

        org.json.JSONArray out = new org.json.JSONArray();
        int removed = 0;
        for (int i = 0; i < arr.length(); i++) {
            if (keep[i]) out.put(arr.get(i));
            else removed++;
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
            cachedDockLengthExtra = Math.max(-100, Math.min(200, Math.round(value / 5f) * 5));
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
private static volatile boolean libraryAnimationPolicyInstalled;
private static volatile java.lang.reflect.Field libraryAnimatorTargetField;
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
private static void installAdaptiveDockWidth(ClassLoader cl) {
    try {
        final Class<?> activityClass = Class.forName(
                "com.oculus.panelapp.anytimeui.AnytimeUIActivity", false, cl);
        hookLibraryActivityTouch(activityClass);
        installLibraryAnimationPolicy(cl);
        XposedBridge.hookAllMethods(activityClass, "onCreate", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (param.thisObject instanceof Activity) {
                    migrateLibraryVisibility((Activity) param.thisObject);
                }
            }
        });
        XposedBridge.hookAllMethods(activityClass, "onResume", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (param.thisObject instanceof Activity) {
                    final Activity activity = (Activity) param.thisObject;
                    prepareResizeSession(activity);
                    if (activity.getWindow() != null) {
                        final View decor = activity.getWindow().getDecorView();
                        if (decor != null) {
                            if (decor.getTag(TAG_ADAPTIVE_WINDOW_LAYOUT_OBSERVER) == null) {
                                decor.setTag(TAG_ADAPTIVE_WINDOW_LAYOUT_OBSERVER, Boolean.TRUE);
                                decor.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                                    @Override public void onLayoutChange(View view, int left, int top,
                                            int right, int bottom, int oldLeft, int oldTop,
                                            int oldRight, int oldBottom) {
                                        View currentBar = findBarViewInTree(view);
                                        if (currentBar != null) {
                                            positionLibraryAtDockEdge(currentBar,
                                                    clockTranslationForBar(currentBar));
                                        }
                                    }
                                });
                            }
                            decor.post(new Runnable() {
                                @Override public void run() { apply(decor, PKG_SYSTEMUX); }
                            });
                        }
                    }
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

/**
 * One-time data migration for builds where the Library identifier was persisted as hidden.
 * This edits the stored preference once; it does not intercept future reads or writes.
 */
private static void migrateLibraryVisibility(Context context) {
    if (context == null || libraryVisibilityMigrated) return;
    synchronized (DockLibraryHook.class) {
        if (libraryVisibilityMigrated) return;
        try {
            android.content.SharedPreferences prefs = context.getSharedPreferences(
                    "navigator_hidden_preferences", Context.MODE_PRIVATE);
            java.util.Set<String> stored = prefs.getStringSet(
                    "hide_items_4navigator", java.util.Collections.<String>emptySet());
            java.util.HashSet<String> hidden = new java.util.HashSet<>(
                    stored == null ? java.util.Collections.<String>emptySet() : stored);
            boolean changed = hidden.remove("aui_bar_library");
            changed |= hidden.remove("AUI_BAR_LIBRARY");
            changed |= hidden.remove("navigation_button_library");
            if (changed && !prefs.edit().putStringSet("hide_items_4navigator", hidden).commit()) {
                LogGate.log(TAG + ": Library visibility migration could not be committed");
                return;
            }
            libraryVisibilityMigrated = true;
            if (changed) LogGate.log(TAG + ": removed stale Library hidden preference");
        } catch (Throwable t) {
            LogGate.log(TAG + ": Library visibility migration failed: " + t);
        }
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

private static void requestOuterPanelResize(android.view.ViewGroup apps, int desiredAppsWidth,
        int libraryWidth, int edgeInset) {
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
    int statusRight = 0;
    for (int i = 0; i < ((ViewGroup) bar).getChildCount(); i++) {
        View child = ((ViewGroup) bar).getChildAt(i);
        if (child != null && STATUS_VIEW_CLASS.equals(child.getClass().getName())) {
            statusRight = Math.max(statusRight, child.getRight());
        }
    }
    final int contentWidth = desiredAppsWidth;
    final int extra = configuredDockLengthExtra();
    int[] geometry = nativeComputeDockLayout(0, 0, contentWidth, statusRight, extra,
            libraryWidth, edgeInset);
    if (geometry == null || geometry.length < 4) {
        positionLibraryAtDockEdge(bar, edgeInset);
        return;
    }
    session.pendingWidth = geometry[1];
    session.pendingHeight = (Integer) baseHeight;
    if (session.pendingWidth != session.lastWidth
            || session.pendingHeight != session.lastHeight) {
        LogGate.log(TAG + ": Rust dock panel plan content=" + contentWidth
                + " requestedExtra=" + extra + " panel=" + session.pendingWidth
                + " statusRight=" + statusRight + " libraryWidth=" + libraryWidth
                + " edgeInset=" + edgeInset);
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

/**
 * The stock Library keeps its native ViewPropertyAnimator. Do not clamp translation writes:
 * doing so freezes the transition at the pre-resize coordinate. The BarView and window
 * layout listeners below keep its right edge synchronized as the volumetric panel changes.
 */
/** Locate the AnytimeUI BarView below an Activity decor root. */
private static View findBarViewInTree(View root) {
    if (root == null) return null;
    if ("com.oculus.panelapp.anytimeui.bar.BarView".equals(root.getClass().getName())) {
        return root;
    }
    if (root instanceof ViewGroup) {
        ViewGroup group = (ViewGroup) root;
        for (int i = 0; i < group.getChildCount(); i++) {
            View found = findBarViewInTree(group.getChildAt(i));
            if (found != null) return found;
        }
    }
    return null;
}

/** Keep the standalone stock Library control at a fixed inset from BarView's right edge. */
private static View findBarView(View view) {
    View current = view;
    while (current != null) {
        if ("com.oculus.panelapp.anytimeui.bar.BarView".equals(current.getClass().getName())) {
            return current;
        }
        android.view.ViewParent parent = current.getParent();
        current = parent instanceof View ? (View) parent : null;
    }
    return null;
}

private static int clockTranslationForBar(View bar) {
    if (!(bar instanceof ViewGroup)) return 0;
    ViewGroup group = (ViewGroup) bar;
    for (int i = 0; i < group.getChildCount(); i++) {
        View child = group.getChildAt(i);
        if (child != null && STATUS_VIEW_CLASS.equals(child.getClass().getName())) {
            return Math.round(child.getTranslationX());
        }
    }
    return 0;
}

private static void positionLibraryAtDockEdge(View bar, int clockTranslationX) {
    if (!(bar instanceof ViewGroup) || bar.getWidth() <= 0) return;
    int id = libraryIdFor(bar.getContext());
    if (id == 0) return;
    View library = ((ViewGroup) bar).findViewById(id);
    if (library == null || library.getWidth() <= 0 || !library.isAttachedToWindow()) return;
    // The Library belongs to BarView. Anchor it to that exact stock container,
    // never to an Activity decor root that may represent a different window extent.
    View panel = bar;
    int[] panelLocation = new int[2];
    int[] libraryLocation = new int[2];
    panel.getLocationOnScreen(panelLocation);
    library.getLocationOnScreen(libraryLocation);
    int edgeInset = Math.abs(clockTranslationX);
    float targetRight = panelLocation[0] + panel.getWidth() - edgeInset;
    float untransformedRight = libraryLocation[0] + library.getWidth()
            - library.getTranslationX();
    float targetTranslation = targetRight - untransformedRight;
    if (Math.abs(library.getTranslationX() - targetTranslation) > 0.5f) {
        library.setTranslationX(targetTranslation);
    }
    LogGate.log(TAG + ": Library aligned to AnytimeUI panel edge tx="
            + Math.round(targetTranslation) + " inset=" + edgeInset
            + " panelWidth=" + panel.getWidth() + " barWidth=" + bar.getWidth());
}

private static final int TAG_ADAPTIVE_BAR_LAYOUT_OBSERVER = 0x7ffa0215;
private static final int TAG_LIBRARY_FRAME_OBSERVER = 0x7ffa0216;

/** Keep the stock Library button pinned to the live BarView edge after Horizon animations. */
private static void observeLibraryFramePosition(final View bar) {
    if (bar == null) return;
    final android.view.ViewTreeObserver observer = bar.getViewTreeObserver();
    if (observer == null || !observer.isAlive()) return;
    Object previous = bar.getTag(TAG_LIBRARY_FRAME_OBSERVER);
    if (previous instanceof WeakReference
            && ((WeakReference<?>) previous).get() == observer) return;

    observer.addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
        @Override public boolean onPreDraw() {
            if (!bar.isAttachedToWindow()) return true;
            try {
                positionLibraryAtDockEdge(bar, clockTranslationForBar(bar));
                // Horizon can rewrite the DynamicAppsView translation during its own
                // per-frame animations. Re-apply the last geometry-derived target in
                // the same pre-draw pass that keeps the Library control at the edge.
                Object appsRef = bar.getTag(TAG_ADAPTIVE_BAR_LAYOUT_OBSERVER);
                ViewGroup apps = appsRef instanceof WeakReference
                        ? (ViewGroup) ((WeakReference<?>) appsRef).get() : null;
                if (apps != null && apps.isAttachedToWindow()) {
                    Object target = apps.getTag(TAG_DOCK_STRIP_TARGET_TRANSLATION);
                    if (target instanceof Number) {
                        float tx = ((Number) target).floatValue();
                        applyRustDockSync(bar, apps, tx);
                    }
                }
            } catch (Throwable t) {
                LogGate.log(TAG + ": Dock per-frame alignment failed: " + t);
            }
            return true;
        }
    });
    bar.setTag(TAG_LIBRARY_FRAME_OBSERVER, new WeakReference<android.view.ViewTreeObserver>(observer));
    LogGate.log(TAG + ": Library per-frame edge observer installed");
}

/** Collect Android view bounds; Rust owns the correction and clamping policy. */
private static void applyRustDockSync(View bar, ViewGroup apps, float targetTranslation) {
    final int missing = Integer.MIN_VALUE;
    float preparedTranslation = nativeDockSyncPrepareTranslation(targetTranslation);
    if (Math.abs(apps.getTranslationX() - preparedTranslation) > 0.5f) {
        apps.setTranslationX(preparedTranslation);
    }
    int appLeft = Integer.MAX_VALUE;
    int appRight = Integer.MIN_VALUE;
    int[] location = new int[2];

    for (int i = 0; i < apps.getChildCount(); i++) {
        View child = apps.getChildAt(i);
        if (child == null || child.getVisibility() != View.VISIBLE || child.getWidth() <= 0
                || (libraryIdFor(apps.getContext()) != 0
                    && child.getId() == libraryIdFor(apps.getContext()))) continue;
        child.getLocationOnScreen(location);
        appLeft = Math.min(appLeft, location[0]);
        appRight = Math.max(appRight, location[0] + child.getWidth());
    }

    int libraryParentLeft = missing;
    int libraryId = libraryIdFor(bar.getContext());
    View library = libraryId == 0 ? null : bar.findViewById(libraryId);
    if (library != null && library.getVisibility() == View.VISIBLE) {
        android.view.ViewParent parent = library.getParent();
        View parentView = parent instanceof View ? (View) parent : library;
        parentView.getLocationOnScreen(location);
        libraryParentLeft = location[0];
    }

    int statusRight = missing;
    if (bar instanceof ViewGroup && appLeft != Integer.MAX_VALUE) {
        ViewGroup group = (ViewGroup) bar;
        int minimumWidth = apps.getWidth() / 2;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child == null || child == apps || child.getVisibility() != View.VISIBLE
                    || child.getWidth() <= minimumWidth) continue;
            if (library != null) {
                android.view.ViewParent parent = library.getParent();
                if (parent == child) continue;
            }
            child.getLocationOnScreen(location);
            if (location[0] >= appLeft) continue;
            statusRight = Math.max(statusRight, rightmostVisibleEdge(child));
        }
    }

    float corrected = nativeDockSyncTranslation(targetTranslation,
            appLeft == Integer.MAX_VALUE ? missing : appLeft,
            appRight, statusRight, libraryParentLeft);
    if (Math.abs(apps.getTranslationX() - corrected) > 0.5f) {
        apps.setTranslationX(corrected);
    }
}

/** Mirrors the stock DockSync visible-edge traversal; no layout policy is kept in Java. */
private static int rightmostVisibleEdge(View view) {
    if (view == null || view.getVisibility() != View.VISIBLE || view.getWidth() <= 0
            || view.getAlpha() <= 0.5f) return Integer.MIN_VALUE;
    int[] location = new int[2];
    view.getLocationOnScreen(location);
    int ownRight = location[0] + view.getWidth();
    if (!(view instanceof ViewGroup) || view.getBackground() != null) return ownRight;

    int right = Integer.MIN_VALUE;
    ViewGroup group = (ViewGroup) view;
    for (int i = 0; i < group.getChildCount(); i++) {
        right = Math.max(right, rightmostVisibleEdge(group.getChildAt(i)));
    }
    return right;
}

private static void observeAdaptiveBarLayout(final View bar, final ViewGroup apps) {
    if (bar == null || apps == null || bar == apps) return;
    Object existing = bar.getTag(TAG_ADAPTIVE_BAR_LAYOUT_OBSERVER);
    if (existing instanceof WeakReference) {
        Object current = ((WeakReference<?>) existing).get();
        if (current == apps) return;
    }
    bar.setTag(TAG_ADAPTIVE_BAR_LAYOUT_OBSERVER, new WeakReference<ViewGroup>(apps));
    if (existing != null) return;
    bar.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
        @Override public void onLayoutChange(View view, int left, int top, int right, int bottom,
                int oldLeft, int oldTop, int oldRight, int oldBottom) {
            if (left == oldLeft && top == oldTop && right == oldRight && bottom == oldBottom) return;
            Object tag = view.getTag(TAG_ADAPTIVE_BAR_LAYOUT_OBSERVER);
            if (!(tag instanceof WeakReference)) return;
            Object target = ((WeakReference<?>) tag).get();
            if (!(target instanceof ViewGroup)) return;
            final ViewGroup currentApps = (ViewGroup) target;
            currentApps.post(new Runnable() {
                @Override public void run() {
                    if (currentApps.isAttachedToWindow()) resizeAdaptiveDock(currentApps);
                }
            });
        }
    });
}

private static void resizeAdaptiveDock(final android.view.ViewGroup apps) {
    int adapterCount = 0;
    boolean adapterCountKnown = false;
    String adapterInfo = "none";
    try {
        Object adapter = null;
        try {
            adapter = apps.getClass().getMethod("getAdapter").invoke(apps);
        } catch (Throwable ignored) { }
        if (adapter == null) {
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
                        adapterCount = (Integer) result;
                        adapterCountKnown = true;
                    }
                    adapterInfo += " items=" + adapterCount;
                    break;
                } catch (NoSuchMethodException ignored) { }
            }
        }
    } catch (Throwable t) {
        adapterInfo = "error:" + t;
    }

    int count;
    if (dockModelCountsKnown) {
        count = Math.max(0, dockPinnedCount + dockRecentCount);
    } else if (adapterCountKnown) {
        int structuralRows = 2 + (dockRecentCount > 0 ? 1 : 0);
        count = Math.max(0, adapterCount - structuralRows);
    } else {
        count = 0;
    }
    LogGate.log(TAG + ": adaptive Dock app counts adapter=" + adapterCount
            + " (" + adapterInfo + ") pinned=" + dockPinnedCount
            + " recent=" + dockRecentCount + " appSlots=" + count
            + " modelKnown=" + dockModelCountsKnown);

    View bar = findBarView(apps);
    if (bar == null) bar = apps;
    armLibraryButton(bar);
    observeAdaptiveBarLayout(bar, apps);
    observeLibraryFramePosition(bar);

    int statusRight = 0;
    int edgeInset = 0;
    View statusView = null;
    if (bar instanceof ViewGroup) {
        ViewGroup group = (ViewGroup) bar;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child != null && STATUS_VIEW_CLASS.equals(child.getClass().getName())) {
                statusView = child;
                statusRight = Math.max(statusRight, child.getRight());
                edgeInset = Math.round(child.getTranslationX());
            }
        }
    }

    int libraryId = libraryIdFor(apps.getContext());
    View libraryView = libraryId != 0 && bar instanceof ViewGroup
            ? ((ViewGroup) bar).findViewById(libraryId) : null;
    int libraryWidth = libraryView != null && libraryView.getVisibility() == View.VISIBLE
            ? Math.max(0, libraryView.getWidth()) : 0;
    if (count < 1) {
        positionLibraryAtDockEdge(bar, edgeInset);
        return;
    }

    int tileWidth = 0;
    ArrayList<View> tileCandidates = new ArrayList<>();
    for (int i = 0; i < apps.getChildCount(); i++) {
        View child = apps.getChildAt(i);
        if (child == null || child.getVisibility() != View.VISIBLE || child.getWidth() <= 0
                || (libraryId != 0 && child.getId() == libraryId)) continue;
        int measured = child.getWidth();
        ViewGroup.LayoutParams childLp = child.getLayoutParams();
        if (childLp instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) childLp;
            measured += margins.leftMargin + margins.rightMargin;
        }
        tileWidth = Math.max(tileWidth, measured);
        tileCandidates.add(child);
    }
    if (tileWidth <= 0) {
        positionLibraryAtDockEdge(bar, edgeInset);
        return;
    }

    int pitch = Integer.MAX_VALUE;
    for (int i = 0; i < tileCandidates.size(); i++) {
        View first = tileCandidates.get(i);
        if (first.getWidth() * 4 < tileWidth * 3) continue;
        for (int k = i + 1; k < tileCandidates.size(); k++) {
            View second = tileCandidates.get(k);
            if (second.getWidth() * 4 < tileWidth * 3) continue;
            int distance = Math.abs(second.getLeft() - first.getLeft());
            if (distance > 0) pitch = Math.min(pitch, distance);
        }
    }
    if (pitch == Integer.MAX_VALUE) pitch = tileWidth;
    pitch = Math.max(tileWidth, pitch);

    long appContentLong = (long) tileWidth + (long) Math.max(0, count - 1) * pitch;
    long combinedContentLong = appContentLong + libraryWidth;
    int combinedContentWidth = (int) Math.min(Integer.MAX_VALUE, combinedContentLong);
    ViewGroup.LayoutParams appsLp = apps.getLayoutParams();
    if (appsLp == null) {
        positionLibraryAtDockEdge(bar, edgeInset);
        return;
    }

    int[] geometry = nativeComputeDockLayout(pitch, count, combinedContentWidth,
            statusRight, configuredDockLengthExtra(), libraryWidth, edgeInset);
    if (geometry == null || geometry.length < 4) return;
    int contentPx = geometry[0];
    int targetPanel = geometry[1];

    // The app strip must occupy the resized panel, not only its content width.
    // Otherwise its right-aligned origin is based on the old viewport and every
    // calculated centring offset is wrong after ResizeIPC changes the BarView.
    boolean relayout = false;
    if (appsLp.width != targetPanel) {
        appsLp.width = targetPanel;
        apps.setLayoutParams(appsLp);
        relayout = true;
    }
    if (apps.getPaddingLeft() != 0 || apps.getPaddingRight() != 0) {
        apps.setPadding(0, apps.getPaddingTop(), 0, apps.getPaddingBottom());
        relayout = true;
    }
    if (Math.abs(apps.getTranslationX()) > 0.5f && relayout) {
        apps.setTranslationX(0f);
    }

    allowDockIconOverflow(apps, bar);
    positionLibraryAtDockEdge(bar, edgeInset);
    requestOuterPanelResize(apps, contentPx, libraryWidth, edgeInset);

    if (relayout || apps.getWidth() != targetPanel) {
        apps.requestLayout();
        LogGate.log(TAG + ": Dock panel layout queued content=" + contentPx
                + " panel=" + targetPanel + " measured=" + apps.getWidth());
        return;
    }

    // The native third value is the remaining safe-span offset. Convert it to
    // the actual left translation inside the full-width panel; using only -geometry[2]
    // omits the panel/content difference and leaves the strip at the wrong edge.
    float targetStripTranslation = targetPanel - contentPx - geometry[2];
    apps.setTag(TAG_DOCK_STRIP_TARGET_TRANSLATION, Float.valueOf(targetStripTranslation));
    if (Math.abs(apps.getTranslationX() - targetStripTranslation) > 0.5f) {
        apps.setTranslationX(targetStripTranslation);
    }
    LogGate.log(TAG + ": Rust Dock strip shift panel=" + targetPanel
            + " content=" + contentPx + " nativeOffset=" + geometry[2]
            + " appliedTx=" + Math.round(targetStripTranslation)
            + " items=" + count);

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
    return nativeIsLightningPackage(pkg);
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
private static volatile boolean pinStoreHooked;
private static volatile boolean pinLimitLogged;
// Counts are captured from the actual SystemUX pin store and recent-app model.
private static volatile int dockPinnedCount;
private static volatile int dockRecentCount;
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
    if (nativeContainsHiddenPackage(text)) return true;
    for (Class<?> c = item.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
        for (java.lang.reflect.Field f : c.getDeclaredFields()) {
            try {
                if (f.getType() != String.class) continue;
                f.setAccessible(true);
                Object v = f.get(item);
                if (v instanceof String && nativeIsHiddenPackage((String) v)) return true;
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
 * Wrap the Library button's click and long-click entry points. The original stock
 * listener is kept for the remap-disabled case and as the Lightning fallback.
 *
 * View.performClick is the authoritative interception point (the stock listener may be
 * replaced by SystemUX between layout and click); the setOnClickListener wrapper remains
 * for code paths that invoke the listener directly.
 */
private static void handleLibraryTap(final View root, final View clicked, final Context context,
        final View.OnClickListener stockListener) {
        final long rootKey = Integer.toUnsignedLong(System.identityHashCode(root));
        if (nativeLibraryWasRecentlyHeld(rootKey, android.os.SystemClock.uptimeMillis())) return;
        final long now = android.os.SystemClock.uptimeMillis();
    final int decision = nativeLibraryTapDecision(rootKey, now);
    if (decision == 0) return; // Nested views reported the same physical tap.
    if (decision < 0) {
        LogGate.log(TAG + ": Rust Library tap engine rejected event: " + decision);
        return;
    }

    if (decision == 2) {
        synchronized (LIBRARY_TAP_LOCK) {
            if (pendingLibraryTap != null) LIBRARY_TAP_HANDLER.removeCallbacks(pendingLibraryTap);
            pendingLibraryTap = null;
            pendingLibraryTapRoot = null;
        }
        LogGate.log(TAG + ": Rust Library tap engine -> task switcher");
        TaskManagerDialog.show(context);
        return;
    }

    synchronized (LIBRARY_TAP_LOCK) {
        if (pendingLibraryTap != null) {
            LIBRARY_TAP_HANDLER.removeCallbacks(pendingLibraryTap);
            nativeLibraryTapReset(Integer.toUnsignedLong(
                    System.identityHashCode(pendingLibraryTapRoot)));
        }
        pendingLibraryTapRoot = root;
        final View clickedView = clicked;
        final Runnable tap = new Runnable() {
            @Override public void run() {
                synchronized (LIBRARY_TAP_LOCK) {
                    if (pendingLibraryTap != this) return;
                    pendingLibraryTap = null;
                    pendingLibraryTapRoot = null;
                }
                nativeLibraryTapReset(rootKey);
                performSingleLibraryAction(clickedView, context, stockListener);
            }
        };
        pendingLibraryTap = tap;
        LIBRARY_TAP_HANDLER.postDelayed(tap, nativeLibraryDoubleTapTimeoutMs());
    }
}

private static void performSingleLibraryAction(
        View clicked, Context context, View.OnClickListener stockListener) {
    // Single tap is permanently mapped to Lightning. Keep the stock listener only
    // as a recovery path if the launcher is not installed or cannot be started.
    if (!launchLightning(context)) {
        if (stockListener != null) stockListener.onClick(clicked);
        else launchStockLibrary(context);
    }
}

private static int libraryIdFor(Context c) {
    if (c == null) return 0;
    int cached = libraryId;
    if (cached != 0 && PKG_SYSTEMUX.equals(libraryPkg)) return cached;
    try {
        // The Library control is owned by SystemUX (resource 0x7f0902b7 in the
        // supplied Horizon build), even when a nested panel View carries a wrapped
        // or panel-specific Context. Resolve against the owning package, not the
        // incidental Context package of whichever child received the XR event.
        Resources resources = c.getPackageManager().getResourcesForApplication(PKG_SYSTEMUX);
        int id = resources.getIdentifier(ID_LIBRARY, "id", PKG_SYSTEMUX);
        if (id != 0) {
            libraryId = id;
            libraryPkg = PKG_SYSTEMUX;
        }
        return id;
    } catch (Throwable t) {
        LogGate.log(TAG + ": Library resource lookup failed from context="
                + c.getPackageName() + ": " + t);
        return 0;
    }
}

private static boolean isLibraryView(View v) {
    int id = libraryIdFor(v.getContext());
    return id != 0 && v.getId() == id;
}


/** Remove only stale Library identifiers at SystemUX's navigator-hidden storage boundary. */
private static void installNavigatorLibraryVisibilityFilter(ClassLoader cl) {
    try {
        final Class<?> storage = Class.forName("X.1IS", false, cl);
        java.util.Set<XC_MethodHook.Unhook> hooks =
                XposedBridge.hookAllMethods(storage, "A00", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                Object result = param.getResult();
                if (!(result instanceof java.util.List)) return;
                java.util.List<?> source = (java.util.List<?>) result;
                java.util.ArrayList<Object> visible = new java.util.ArrayList<>(source.size());
                int removed = 0;
                for (Object value : source) {
                    if (value instanceof String && nativeIsLibraryHiddenId((String) value)) removed++;
                    else visible.add(value);
                }
                if (removed > 0) {
                    param.setResult(visible);
                    LogGate.log(TAG + ": Rust Library visibility filter removed " + removed
                            + " stale hidden identifier(s)");
                }
            }
        });
        LogGate.log(TAG + ": Library visibility storage hook="
                + (hooks == null ? 0 : hooks.size()));
    } catch (Throwable t) {
        LogGate.log(TAG + ": Library visibility storage hook unavailable: " + t);
    }
}

/**
 * Install the Activity-level touch observer for the AnytimeUI window. This sees the
 * complete pointer stream even when SystemUX transfers a ray gesture between child Views.
 * Gesture state and timing remain in the Rust Library state machine.
 */
// Observe the owning Activity stream so a long press survives child-view target handoff.
private static void hookLibraryActivityTouch(Class<?> activityClass) {
    if (activityClass == null) return;
    Class<?> dispatchOwner = activityClass;
    while (dispatchOwner != null && Activity.class.isAssignableFrom(dispatchOwner)) {
        try {
            dispatchOwner.getDeclaredMethod("dispatchTouchEvent", MotionEvent.class);
            break;
        } catch (NoSuchMethodException ignored) {
            dispatchOwner = dispatchOwner.getSuperclass();
        } catch (Throwable t) {
            LogGate.log(TAG + ": Library Activity dispatch lookup failed: " + t);
            return;
        }
    }
    if (dispatchOwner == null || !Activity.class.isAssignableFrom(dispatchOwner)) {
        LogGate.log(TAG + ": Library Activity dispatchTouchEvent implementation not found");
        return;
    }
    synchronized (LIBRARY_ACTIVITY_TOUCH_HOOKED_CLASSES) {
        if (!LIBRARY_ACTIVITY_TOUCH_HOOKED_CLASSES.add(dispatchOwner)) return;
    }
    try {
        final Class<?> targetActivity = activityClass;
        Set<XC_MethodHook.Unhook> hooks = XposedBridge.hookAllMethods(
                dispatchOwner, "dispatchTouchEvent", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (!(param.thisObject instanceof Activity)
                        || !targetActivity.isInstance(param.thisObject)
                        || param.args == null || param.args.length == 0
                        || !(param.args[0] instanceof MotionEvent)) return;
                if (handleLibraryActivityTouch((Activity) param.thisObject,
                        (MotionEvent) param.args[0])) {
                    // Consume the Library pointer stream so the system drag/reorder
                    // recognizer cannot pull the fixed navigation control into the app row.
                    param.setResult(Boolean.TRUE);
                }
            }
        });
        LogGate.log(TAG + ": Library activity touch pipeline owner="
                + dispatchOwner.getName() + " target=" + activityClass.getName()
                + " hooks=" + (hooks == null ? 0 : hooks.size()));
    } catch (Throwable t) {
        LIBRARY_ACTIVITY_TOUCH_HOOKED_CLASSES.remove(dispatchOwner);
        LogGate.log(TAG + ": Library activity touch pipeline failed: " + t);
    }
}

private static boolean handleLibraryActivityTouch(Activity activity, MotionEvent event) {
    if (activity == null || event == null || activity.getWindow() == null) return false;
    final int action = event.getActionMasked();
    if (action == MotionEvent.ACTION_DOWN) {
        View decor = activity.getWindow().getDecorView();
        int id = libraryIdFor(activity);
        View library = id == 0 ? null : decor.findViewById(id);
        if (library == null || !Prefs.libraryRemap(activity)) return false;
        int[] location = new int[2];
        library.getLocationOnScreen(location);
        float x = event.getRawX(), y = event.getRawY();
        if (x < location[0] || x >= location[0] + library.getWidth()
                || y < location[1] || y >= location[1] + library.getHeight()) return false;

        View previous = pendingLibraryHoldRoot;
        if (previous != null) {
            long previousKey = Integer.toUnsignedLong(System.identityHashCode(previous));
            nativeLibraryHoldEnd(previousKey);
            cancelPendingLibraryHold(previous);
        }
        final View root = library;
        final long key = Integer.toUnsignedLong(System.identityHashCode(root));
        nativeLibraryHoldBegin(key, android.os.SystemClock.uptimeMillis(), x, y);
        pendingLibraryHoldRoot = root;
        libraryTouchCaptured = true;
        pendingLibraryHold = new Runnable() {
            @Override public void run() {
                if (pendingLibraryHoldRoot != root || pendingLibraryHold != this) return;
                pendingLibraryHold = null;
                pendingLibraryHoldRoot = null;
                if (nativeLibraryHoldExpired(key, android.os.SystemClock.uptimeMillis()) > 0) {
                    cancelPendingLibraryTap(root);
                    LogGate.log(TAG + ": Library hold confirmed by Activity stream");
                    launchStockLibrary(root.getContext());
                }
            }
        };
        LIBRARY_TAP_HANDLER.postDelayed(pendingLibraryHold, nativeLibraryHoldTimeoutMs());
        return true;
    }

    if (!libraryTouchCaptured) return false;
    View root = pendingLibraryHoldRoot;
    if (action == MotionEvent.ACTION_MOVE) {
        // A Library press is not a drag gesture. Keep ownership of the complete
        // pointer stream even if the controller ray moves outside the icon bounds.
        return true;
    }
    if (action == MotionEvent.ACTION_UP) {
        libraryTouchCaptured = false;
        if (root != null) {
            long key = Integer.toUnsignedLong(System.identityHashCode(root));
            long now = android.os.SystemClock.uptimeMillis();
            if (nativeLibraryHoldExpired(key, now) > 0) {
                cancelPendingLibraryTap(root);
                LogGate.log(TAG + ": Library hold confirmed on release");
                launchStockLibrary(root.getContext());
            } else {
                nativeLibraryHoldEnd(key);
                cancelPendingLibraryHold(root);
                handleLibraryTap(root, root, root.getContext(), null);
            }
        }
        return true;
    }
    if (action == MotionEvent.ACTION_CANCEL) {
        libraryTouchCaptured = false;
        if (root != null) {
            long key = Integer.toUnsignedLong(System.identityHashCode(root));
            nativeLibraryHoldEnd(key);
            cancelPendingLibraryHold(root);
        }
        LogGate.log(TAG + ": Library pointer stream cancelled");
        return true;
    }
    return true;
}

private static void cancelPendingLibraryHold(View root) {
    if (pendingLibraryHold == null
            || (root != null && pendingLibraryHoldRoot != root)) return;
    LIBRARY_TAP_HANDLER.removeCallbacks(pendingLibraryHold);
    pendingLibraryHold = null;
    pendingLibraryHoldRoot = null;
}

private static void hookLibraryActionMethod(final View library, final String method,
        final Set<Class<?>> hookedClasses) {
    Class<?> owner = library.getClass();
    while (owner != null && View.class.isAssignableFrom(owner)) {
        try {
            owner.getDeclaredMethod(method);
            break;
        } catch (NoSuchMethodException ignored) {
            owner = owner.getSuperclass();
        } catch (Throwable t) {
            LogGate.log(TAG + ": Library " + method + " lookup failed: " + t);
            return;
        }
    }
    if (owner == null || !View.class.isAssignableFrom(owner)) {
        LogGate.log(TAG + ": Library " + method + " implementation not found");
        return;
    }
    synchronized (hookedClasses) {
        if (!hookedClasses.add(owner)) return;
    }
    try {
        final Class<?> actionOwner = owner;
        Set<XC_MethodHook.Unhook> hooks = XposedBridge.hookAllMethods(
                actionOwner, method, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (!(param.thisObject instanceof View)) return;
                View view = (View) param.thisObject;
                if (!isLibraryView(view) || !Prefs.libraryRemap(view.getContext())) return;
                View root = findLibraryRoot(view);
                if (root == null) root = view;
                long key = Integer.toUnsignedLong(System.identityHashCode(root));
                long now = android.os.SystemClock.uptimeMillis();
                if ("performClick".equals(method)) {
                    if (nativeLibraryWasRecentlyHeld(key, now)) {
                        param.setResult(Boolean.TRUE);
                        return;
                    }
                    handleLibraryTap(root, view, view.getContext(), null);
                } else {
                    cancelPendingLibraryTap(root);
                    if (nativeLibraryHoldExpired(key, now) > 0) {
                        cancelPendingLibraryHold(root);
                        launchStockLibrary(root.getContext());
                    }
                }
                // The remapped action owns this event; never invoke the stock click
                // listener after Lightning/Task Manager/Library has been dispatched.
                param.setResult(Boolean.TRUE);
            }
        });
        LogGate.log(TAG + ": Library " + method + " adapter owner="
                + actionOwner.getName() + " hooks=" + (hooks == null ? 0 : hooks.size()));
    } catch (Throwable t) {
        hookedClasses.remove(owner);
        LogGate.log(TAG + ": Library " + method + " hook failed: " + t);
    }
}

private static View findLibraryRoot(View view) {
    int id = view == null ? 0 : libraryIdFor(view.getContext());
    View current = view;
    for (int depth = 0; id != 0 && current != null && depth < 12; depth++) {
        if (current.getId() == id) return current;
        android.view.ViewParent parent = current.getParent();
        current = parent instanceof View ? (View) parent : null;
    }
    return null;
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

private static void launchStockLibrary(Context context) {
    if (context == null) return;
    try {
        ComponentName component = new ComponentName(PKG_SYSTEMUX,
                "com.oculus.panelapp.library.LibraryActivity");
        Intent intent = new Intent().setComponent(component);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (!(context instanceof Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        // LibraryActivity is the exported, singleTask entry point declared by the
        // supplied SystemUX build. Launch that component directly from its owner.
        context.startActivity(intent);
        LogGate.log(TAG + ": stock Library launched component=" + component.flattenToShortString());
    } catch (Throwable t) {
        LogGate.log(TAG + ": stock Library launch failed: " + t);
    }
}

private static boolean launchLightning(Context ctx) {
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
            return true;
        } catch (Throwable t) {
            LogGate.log(TAG + ": Lightning launch failed for "
                    + packageName + ": " + t);
        }
    }
    // The remap must never leave the Library button dead when Lightning is absent,
    // hidden by the package manager, or cannot be started.
    LogGate.log(TAG + ": Lightning unavailable; stock Library click will be used");
    return false;
}
}
