package dev.hidequestbloat;
import android.app.Activity;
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
import android.view.ViewTreeObserver;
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
    private static final int TAG_ADAPTIVE_GEOMETRY = 0x7ffa0209;
    private static final int TAG_ADAPTIVE_ORIGINAL_WIDTH = 0x7ffa020a;
    private static final int TAG_ADAPTIVE_ORIGINAL_PADDING = 0x7ffa020b;
    private static final int TAG_LIBRARY_LAYOUT_STATE = 0x7ffa02a2;
    private static final Map<ViewGroup, String> LIBRARY_POSITION_STATES =
            Collections.synchronizedMap(new WeakHashMap<ViewGroup, String>());
    private static final Map<View, Boolean> LIBRARY_ARMED_VIEWS =
            Collections.synchronizedMap(new WeakHashMap<View, Boolean>());
    private static final java.util.concurrent.ConcurrentHashMap<String, String> DOCK_FILTER_LOG_STATES =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile String lastDockPolicyLog = "";
    private static volatile String lastFilteredPinnedJson = "";
    private static final java.util.Map<Object, java.lang.ref.WeakReference<ViewGroup>> DOCK_ADAPTER_VIEWS =
            java.util.Collections.synchronizedMap(
                    new java.util.WeakHashMap<Object, java.lang.ref.WeakReference<ViewGroup>>());
    private static final Map<ViewGroup, Integer> LIBRARY_ORIGINAL_POSITIONS =
            Collections.synchronizedMap(new WeakHashMap<ViewGroup, Integer>());
    private static final Set<Class<?>> LIBRARY_TOUCH_HOOKED_CLASSES =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<Class<?>, Boolean>()));
    private static final Map<Class<?>, Class<?>> LIBRARY_DISPATCH_OWNERS =
            Collections.synchronizedMap(new WeakHashMap<Class<?>, Class<?>>());
    private static volatile int libraryId = 0;
    private static volatile boolean libraryVisibilityMigrated;
    private static volatile String libraryPkg = "";
    private static final Object LIBRARY_TAP_LOCK = new Object();
    private static final Handler LIBRARY_TAP_HANDLER = new Handler(Looper.getMainLooper());
    private static View pendingLibraryTapRoot;
    private static Runnable pendingLibraryTap;
    private static View pendingLibraryHoldRoot;
    private static Runnable pendingLibraryHold;
    // Touch events arrive on the main thread; weak keys avoid retaining recycled Library views.
    private static final Map<View, Float> LIBRARY_TOUCH_SLOPS = new WeakHashMap<>();

    private static volatile boolean nativeCoreLoaded;
    private static volatile Context systemContext;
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
    private static native int[] nativeComputeDockLayout(int slotWidth, int itemCount,
            int visibleContentWidth, int statusRight, int extraWidth,
            int pinnedCount, int recentCount, int libraryWidth, int edgeInset);
    private static native boolean[] nativeFilterPackages(String[] packageNames);
    private static native int[] nativePlanDockItems(String[] packageNames, String[] itemKinds,
            int layoutMode, int pinnedLimit, int recentLimit);
    private static native boolean nativeIsHiddenPackage(String packageName);
    private static native void nativeSetLauncherVisible(boolean visible);
    static native boolean nativeIsLightningPackage(String packageName);
    static native boolean nativeIsLightningPackageOrChild(String packageName);
    private static native String nativeDockItemKind(String value);
    static native boolean nativeShouldInspectDockObject(String className, boolean isContainer);

    static boolean nativeCoreAvailable() { return nativeCoreLoaded; }

    private static void loadNativeCore() {
        if (nativeCoreLoaded) return;
        synchronized (DockLibraryHook.class) {
            if (nativeCoreLoaded) return;
            XposedBridge.log(TAG + ": SYSTEMUX_NATIVE_LOAD_BEGIN library=libvrshell_pathway.so abi=" + android.os.Build.SUPPORTED_ABIS[0]);
            System.loadLibrary("vrshell_pathway");
            XposedBridge.log(TAG + ": SYSTEMUX_NATIVE_LOAD_OK library=libvrshell_pathway.so");
            int[] smoke = nativeComputeDockLayout(64, 1, 64, 64, 0, 1, 0, 80, 0);
            if (smoke == null || smoke.length != 4 || !nativeIsHiddenPackage("com.oculus.browser")) {
                throw new IllegalStateException("Rust JNI smoke test returned invalid results");
            }
            XposedBridge.log(TAG + ": SYSTEMUX_NATIVE_JNI_SMOKE_OK layout="
                    + java.util.Arrays.toString(smoke) + " packageFilter=ok");
            nativeCoreLoaded = true;
            LogGate.log(TAG + ": Rust dock core loaded in SystemUX");
        }
    }

    private DockLibraryHook() {}
    static void install(XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || (!PKG_SYSTEMUX.equals(lpparam.packageName)
                && (lpparam.processName == null
                || !(PKG_SYSTEMUX.equals(lpparam.processName)
                || lpparam.processName.startsWith(PKG_SYSTEMUX + ":"))))) return;
        try {
            loadNativeCore();
            XposedBridge.log(TAG + ": SYSTEMUX_NATIVE_CORE_READY");
            NotificationHook.install(lpparam.classLoader);
            hookLibraryClickListener();
            installNavigatorLibraryVisibilityFilter(lpparam.classLoader);
            installPinLimit(lpparam);
            installDynamicPinFilter(lpparam.classLoader);
            installDockHistoryFilter(lpparam.classLoader);
            installDynamicAppsAdapterFilter(lpparam.classLoader);
            installDynamicAppsDataSourceFilter(lpparam.classLoader);
            installDynamicAppsViewModelFilter(lpparam.classLoader);
            installAdaptiveDockWidth(lpparam.classLoader);
            LogGate.log("DockLibraryHook installed");
            XposedBridge.log(TAG + ": SYSTEMUX_DOCK_LIBRARY_HOOKS_COMPLETE nativeCoreLoaded=" + nativeCoreLoaded);
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": SYSTEMUX_DOCK_LIBRARY_INSTALL_FAILED nativeCoreLoaded=" + nativeCoreLoaded
                    + " error=" + android.util.Log.getStackTraceString(t));
            LogGate.log("DockLibraryHook install failed: " + t);
        }
    }
    /** Apply Dock structure independently of the optional Library gesture remap. */
    static void applyDockLayout(View decor, String pkg) {
        if (decor == null || !PKG_SYSTEMUX.equals(pkg)) return;
        positionLibraryButton(decor);
    }

    static void apply(View decor, String pkg) {
        if (decor == null || !PKG_SYSTEMUX.equals(pkg)) return;
        armLibraryButton(decor);
    }

    /** Keep Library last in Expanded and restore its stock index in Vanilla. */
    private static void positionLibraryButton(View decor) {
        int id = libraryIdFor(decor.getContext());
        if (id == 0) return;
        View library = decor.findViewById(id);
        if (library == null) return;
        android.view.ViewParent parentObject = library.getParent();
        if (!(parentObject instanceof ViewGroup)) return;
        ViewGroup parent = (ViewGroup) parentObject;
        int before = parent.indexOfChild(library);
        int count = parent.getChildCount();
        if (before < 0 || count == 0) return;
        Integer original;
        synchronized (LIBRARY_ORIGINAL_POSITIONS) {
            original = LIBRARY_ORIGINAL_POSITIONS.get(parent);
            if (original == null) {
                original = before;
                LIBRARY_ORIGINAL_POSITIONS.put(parent, original);
            }
        }
        int mode = configuredDockLayoutMode();
        int target = mode == 1 ? count - 1 : Math.min(original, count - 1);
        String state = mode + ":" + target + ":" + count;
        if (before != target) {
            ViewGroup.LayoutParams layoutParams = library.getLayoutParams();
            parent.removeView(library);
            parent.addView(library, Math.min(target, parent.getChildCount()), layoutParams);
            parent.requestLayout();
            state = mode + ":" + parent.indexOfChild(library) + ":" + parent.getChildCount();
            LIBRARY_POSITION_STATES.put(parent, state);
            LogGate.log(TAG + ": Library position changed " + before + " -> "
                    + parent.indexOfChild(library) + " mode="
                    + (mode == 1 ? "expanded" : "vanilla"));
        } else {
            String previous = LIBRARY_POSITION_STATES.put(parent, state);
            if (!state.equals(previous)) {
                LogGate.log(TAG + ": Library position already correct mode="
                        + (mode == 1 ? "expanded" : "vanilla")
                        + " index=" + before + " children=" + count);
            }
        }

        // Anchor the sibling Library directly to BarView's END in Expanded mode.
        // Do this independently of RecyclerView item count so an empty dock cannot
        // leave Library at its stock position. Vanilla restores the captured anchors.
        boolean edgeChanged = mode == 1
                ? applyLibraryEdge(library, null, 0,
                        Math.round(ProfileHook.clockInsetPx(decor.getContext())), 0)
                : restoreLibraryLayout(library);
        if (edgeChanged) parent.requestLayout();
    }

    /** Gesture hooks are installed only when hqb_library_remap is enabled. */
    private static void armLibraryButton(View decor) {
        int id = libraryIdFor(decor.getContext());
        if (id == 0) return;
        View library = decor.findViewById(id);
        if (library == null) return;
        synchronized (LIBRARY_ARMED_VIEWS) {
            if (LIBRARY_ARMED_VIEWS.containsKey(library)) return;
            LIBRARY_ARMED_VIEWS.put(library, Boolean.TRUE);
        }
        hookLibraryTouchLifecycle(library);
        library.setLongClickable(true);
        LogGate.log(TAG + ": stock Library view armed id=" + id);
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
                    if (!filtered.equals(lastFilteredPinnedJson)) {
                        lastFilteredPinnedJson = filtered;
                        LogGate.log(TAG + ": dynamic pins filtered");
                    }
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

private static volatile java.lang.reflect.Method recentSnapshotMethod;

private static final java.util.concurrent.ConcurrentHashMap<Class<?>, RecentAppWrapperFactory>
        RECENT_APP_WRAPPER_FACTORIES = new java.util.concurrent.ConcurrentHashMap<>();

/**
 * Builds overflow-recent wrappers from SystemUX's own per-package model data.
 * X.0ny.A01(BarItemData) uses ClickEvent.A0B, ItemKind.APP, the package's
 * X.0gf.A04 source, and App.recentActivityMs converted from milliseconds to seconds.
 * No visible Dock wrapper or stale app-specific metadata is used as a template.
 */
private static final class RecentAppWrapperFactory {
    final java.lang.reflect.Field repository;
    final java.lang.reflect.Field sourceModel;
    final java.lang.reflect.Method sourceForPackage;
    final java.lang.reflect.Field sourceValue;
    final java.lang.reflect.Field recentActivityMs;
    final java.lang.reflect.Constructor<?> constructor;
    final Class<?> appType;
    final Object clickEventValue;
    final Object appKindValue;

    RecentAppWrapperFactory(Class<?> viewModelType, ClassLoader cl)
            throws ReflectiveOperationException {
        Class<?> repositoryType = Class.forName("X.0ny", false, cl);
        repository = requiredDockField(viewModelType, "A0G");
        sourceModel = requiredDockField(repositoryType, "A02");
        sourceForPackage = requiredDockMethod(sourceModel.getType(), "A02", String.class);
        sourceValue = requiredDockField(sourceForPackage.getReturnType(), "A04");

        appType = Class.forName("com.oculus.library.model.App", false, cl);
        recentActivityMs = requiredDockField(appType, "recentActivityMs");
        if (recentActivityMs.getType() != long.class) {
            throw new NoSuchFieldException(appType.getName() + ".recentActivityMs is not long");
        }

        Class<?> clickEventType = Class.forName(
                "com.oculus.common.funnellogger.model.ClickEvent", false, cl);
        clickEventValue = requiredDockField(clickEventType, "A0B").get(null);

        Class<?> kindType = Class.forName("X.0oc", false, cl);
        appKindValue = requiredDockField(kindType, "A02").get(null);

        Class<?> wrapperType = Class.forName("X.0h2", false, cl);
        constructor = wrapperType.getDeclaredConstructor(clickEventType, appType,
                kindType, sourceValue.getType(), int.class);
        constructor.setAccessible(true);
    }

    Object create(Object viewModel, Object appRecord) throws ReflectiveOperationException {
        if (viewModel == null || appRecord == null || !appType.isInstance(appRecord)) {
            return null;
        }
        String packageName = DockItemMatcher.packageName(appRecord);
        if (packageName == null || packageName.isEmpty()) return null;

        Object repositoryObject = repository.get(viewModel);
        if (repositoryObject == null) return null;
        Object sourceModelObject = sourceModel.get(repositoryObject);
        if (sourceModelObject == null) return null;
        Object packageMetadata = sourceForPackage.invoke(sourceModelObject, packageName);
        if (packageMetadata == null) return null;
        Object packageSource = sourceValue.get(packageMetadata);
        if (packageSource == null) return null;

        long recentMs = recentActivityMs.getLong(appRecord);
        long recentSeconds = recentMs / 1000L;
        int recentActivitySeconds = recentSeconds > Integer.MAX_VALUE ? Integer.MAX_VALUE
                : recentSeconds < Integer.MIN_VALUE ? Integer.MIN_VALUE : (int) recentSeconds;
        return constructor.newInstance(clickEventValue, appRecord, appKindValue,
                packageSource, recentActivitySeconds);
    }
}

private static java.lang.reflect.Field requiredDockField(Class<?> type, String name)
        throws NoSuchFieldException {
    for (Class<?> current = type; current != null && current != Object.class;
            current = current.getSuperclass()) {
        try {
            java.lang.reflect.Field field = current.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException ignored) { }
    }
    throw new NoSuchFieldException(type.getName() + "." + name);
}

private static java.lang.reflect.Method requiredDockMethod(Class<?> type, String name,
        Class<?>... parameterTypes) throws NoSuchMethodException {
    for (Class<?> current = type; current != null && current != Object.class;
            current = current.getSuperclass()) {
        try {
            java.lang.reflect.Method method = current.getDeclaredMethod(name, parameterTypes);
            method.setAccessible(true);
            return method;
        } catch (NoSuchMethodException ignored) { }
    }
    throw new NoSuchMethodException(type.getName() + "." + name);
}

private static RecentAppWrapperFactory recentWrapperFactory(Class<?> viewModelType,
        ClassLoader cl) throws ReflectiveOperationException {
    RecentAppWrapperFactory factory = RECENT_APP_WRAPPER_FACTORIES.get(viewModelType);
    if (factory != null) return factory;
    RecentAppWrapperFactory resolved = new RecentAppWrapperFactory(viewModelType, cl);
    RecentAppWrapperFactory previous =
            RECENT_APP_WRAPPER_FACTORIES.putIfAbsent(viewModelType, resolved);
    return previous == null ? resolved : previous;
}

private static Object createRecentDockItem(Object viewModel, Object appRecord,
        RecentAppWrapperFactory factory) {
    if (viewModel == null || appRecord == null || factory == null) return null;
    try {
        Object wrapped = factory.create(viewModel, appRecord);
        if (wrapped == null || !"APP".equals(dockItemKind(wrapped))) return null;
        String expectedPackage = DockItemMatcher.packageName(appRecord);
        String wrappedPackage = dynamicAdapterItemPackage(wrapped);
        return expectedPackage != null && expectedPackage.equals(wrappedPackage)
                ? wrapped : null;
    } catch (Throwable error) {
        String message = TAG + ": recent App wrapper creation unavailable: " + error;
        String previous = DOCK_FILTER_LOG_STATES.put("recent-wrapper-error", message);
        if (!message.equals(previous)) LogGate.log(message);
        return null;
    }
}

/** Calls A09() on the view model's data model, resolving the method once (also on a superclass). */
private static Object invokeRecentSnapshot(Object viewModel) throws Throwable {
    final Object model = XposedHelpers.getObjectField(viewModel, "A02");
    if (model == null) return null;
    java.lang.reflect.Method method = recentSnapshotMethod;
    if (method == null || !method.getDeclaringClass().isInstance(model)) {
        method = null;
        for (Class<?> type = model.getClass();
             type != null && type != Object.class && method == null; type = type.getSuperclass()) {
            try {
                method = type.getDeclaredMethod("A09");
            } catch (NoSuchMethodException ignored) { }
        }
        if (method == null) throw new NoSuchMethodException("A09 on " + model.getClass().getName());
        method.setAccessible(true);
        recentSnapshotMethod = method;
    }
    return method.invoke(model);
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
                    int layoutMode = configuredDockLayoutMode();
                    int recentLimit = MAX_RECENT_APPS;
                    java.util.List<?> pinnedForLog = java.util.Collections.emptyList();
                    java.util.List<?> recentForLog = java.util.Collections.emptyList();
                    Object modelDivider = null;
                    try { modelDivider = XposedHelpers.getObjectField(param.thisObject, "A0F"); }
                    catch (Throwable ignored) { }
                    java.util.ArrayList<Object> working;
                    int queueSize = 0;
                    int queueAdded = 0;
                    boolean fullQueueRead = false;

                    if (layoutMode == 1) {
                        java.util.ArrayList<Object> pinnedItems = new java.util.ArrayList<>();
                        java.util.ArrayList<Object> sourceRecentItems = new java.util.ArrayList<>();
                        java.util.ArrayList<Object> libraryItems = new java.util.ArrayList<>();
                        java.util.ArrayList<Object> navigationItems = new java.util.ArrayList<>();
                        java.util.ArrayList<Object> dividerItems = new java.util.ArrayList<>();
                        boolean afterRecentBoundary = false;

                        // A0V can put Library before the visible recent subset. Split by
                        // item kind first; A09 below supplies the canonical full recent queue.
                        for (Object item : source) {
                            String kind = item == modelDivider ? "DIVIDER" : dockItemKind(item);
                            String packageName = dynamicAdapterItemPackage(item);
                            if ("LIBRARY".equals(kind)) {
                                libraryItems.add(item);
                                afterRecentBoundary = true;
                            } else if ("NAVIGATION_ITEM".equals(kind)) {
                                navigationItems.add(item);
                            } else if ("DIVIDER".equals(kind)) {
                                dividerItems.add(item);
                                afterRecentBoundary = true;
                            } else if (afterRecentBoundary) {
                                sourceRecentItems.add(item);
                            } else {
                                pinnedItems.add(item);
                            }
                        }

                        java.util.HashSet<String> pinnedPackages = new java.util.HashSet<>();
                        for (Object item : pinnedItems) {
                            String packageName = dynamicAdapterItemPackage(item);
                            if (packageName != null) pinnedPackages.add(packageName);
                        }

                        java.util.ArrayList<Object> recentItems = new java.util.ArrayList<>();
                        java.util.HashSet<String> recentPackages = new java.util.HashSet<>();
                        java.util.Set<Object> recentIdentities =
                                java.util.Collections.newSetFromMap(
                                        new java.util.IdentityHashMap<Object, Boolean>());
                        java.util.HashSet<String> visibleRecentPackages = new java.util.HashSet<>();
                        java.util.HashMap<String, Object> visibleRecentWrappers = new java.util.HashMap<>();
                        RecentAppWrapperFactory recentWrapperFactory = null;
                        try {
                            recentWrapperFactory = recentWrapperFactory(param.thisObject.getClass(), cl);
                        } catch (Throwable error) {
                            String message = TAG + ": recent App model factory unavailable: " + error;
                            String previous = DOCK_FILTER_LOG_STATES.put("recent-model-factory-error", message);
                            if (!message.equals(previous)) LogGate.log(message);
                        }
                        for (Object item : sourceRecentItems) {
                            String packageName = dynamicAdapterItemPackage(item);
                            if (packageName != null) {
                                visibleRecentPackages.add(packageName);
                                visibleRecentWrappers.put(packageName, item);
                            }
                        }

                        try {
                            Object allRecentResult = invokeRecentSnapshot(param.thisObject);
                            if (allRecentResult instanceof java.util.List) {
                                fullQueueRead = true;
                                java.util.List<?> allRecent = (java.util.List<?>) allRecentResult;
                                queueSize = allRecent.size();
                                int queueSkippedPinned = 0;
                                int queueSkippedDuplicate = 0;
                                int queueSkippedSpecial = 0;
                                int queueWithoutPackage = 0;
                                int queueWrapperUnavailable = 0;
                                StringBuilder queueTypes = new StringBuilder();
                                for (Object candidate : allRecent) {
                                    // A09() is already the typed recent-app queue. Some Horizon
                                    // builds return raw app records here rather than A0V's
                                    // X.0h3 Dock wrappers, so their kind field is legitimately
                                    // absent. Only reject explicit structural items.
                                    String candidateKind = dockItemKind(candidate);
                                    if ("LIBRARY".equals(candidateKind)
                                            || "DIVIDER".equals(candidateKind)
                                            || "NAVIGATION_ITEM".equals(candidateKind)) {
                                        queueSkippedSpecial++;
                                        continue;
                                    }
                                    String packageName = dynamicAdapterItemPackage(candidate);
                                    if (packageName != null) {
                                        if (pinnedPackages.contains(packageName)) {
                                            queueSkippedPinned++;
                                            continue;
                                        }
                                        if (!recentPackages.add(packageName)) {
                                            queueSkippedDuplicate++;
                                            continue;
                                        }
                                    } else {
                                        queueWithoutPackage++;
                                        if (!recentIdentities.add(candidate)) {
                                            queueSkippedDuplicate++;
                                            continue;
                                        }
                                    }
                                    Object dockItem = candidate;
                                    if (candidateKind == null) {
                                        // Some Horizon versions return raw App records from
                                        // A09, while A0V/RecyclerView requires Dock-item wrappers.
                                        // Reuse a matching visible wrapper when present; otherwise construct one
                                        // from the same app metadata SystemUX uses for Dock items.
                                        dockItem = packageName == null
                                                ? null : visibleRecentWrappers.get(packageName);
                                        if (dockItem == null && packageName != null) {
                                            dockItem = createRecentDockItem(param.thisObject, candidate, recentWrapperFactory);
                                        }
                                        if (dockItem == null) {
                                            queueWrapperUnavailable++;
                                            continue;
                                        }
                                    }
                                    recentItems.add(dockItem);
                                    if (packageName != null
                                            && !visibleRecentPackages.contains(packageName)) queueAdded++;
                                    if (queueTypes.length() < 700) {
                                        if (queueTypes.length() > 0) queueTypes.append(',');
                                        queueTypes.append(candidate.getClass().getName())
                                                .append(':').append(candidateKind)
                                                .append(':').append(packageName);
                                    }
                                }
                                String queueSummary = " size=" + queueSize
                                        + " added=" + queueAdded
                                        + " pinnedSkip=" + queueSkippedPinned
                                        + " duplicateSkip=" + queueSkippedDuplicate
                                        + " structuralSkip=" + queueSkippedSpecial
                                        + " noPackage=" + queueWithoutPackage
                                        + " wrapperUnavailable=" + queueWrapperUnavailable
                                        + " items=[" + queueTypes + "]";
                                String previousQueueSummary =
                                        DOCK_FILTER_LOG_STATES.put("recent-queue-summary", queueSummary);
                                if (!queueSummary.equals(previousQueueSummary)) {
                                    LogGate.log(TAG + ": recent queue snapshot" + queueSummary);
                                }
                            }
                        } catch (Throwable t) {
                            String error = TAG + ": full recent queue snapshot unavailable: " + t;
                            String previous = DOCK_FILTER_LOG_STATES.put("recent-queue-error", error);
                            if (!error.equals(previous)) LogGate.log(error);
                        }

                        // A09 may contain records whose wrapper cannot be rebuilt because
                        // their metadata source is not currently available. Reuse any native
                        // wrappers already supplied by this same A0V result for those packages.
                        // This preserves the visible dock items while the canonical queue is
                        // being refreshed, without caching stale snapshots or polling.
                        if (fullQueueRead && !sourceRecentItems.isEmpty()) {
                            int nativeFallbackAdded = 0;
                            for (Object item : sourceRecentItems) {
                                String packageName = dynamicAdapterItemPackage(item);
                                if (packageName != null && recentPackages.add(packageName)) {
                                    recentItems.add(item);
                                    nativeFallbackAdded++;
                                }
                            }
                            if (nativeFallbackAdded > 0) {
                                String message = TAG + ": native recent wrappers retained="
                                        + nativeFallbackAdded;
                                String previous = DOCK_FILTER_LOG_STATES.put(
                                        "recent-native-fallback", message);
                                if (!message.equals(previous)) LogGate.log(message);
                            }
                        }

                        // A09 is the canonical visible+overflow snapshot. If it is unavailable,
                        // leave Horizon's original A0V result untouched instead of silently
                        // degrading the configured recent count to the visible subset.
                        if (!fullQueueRead) {
                            String error = TAG + ": full recent queue A09 unavailable; source kept";
                            String previous = DOCK_FILTER_LOG_STATES.put("recent-queue-unavailable", error);
                            if (!error.equals(previous)) LogGate.log(error);
                            return;
                        }

                        // A09 may be readable while some raw records cannot be wrapped
                        // (for example, when per-app source metadata is temporarily unavailable).
                        // Keep the native A0V recent wrappers from this same model result rather
                        // than replacing a populated dock with only structural items. Rust still
                        // enforces the five-item recent limit.
                        if (recentItems.isEmpty() && !sourceRecentItems.isEmpty()) {
                            recentItems.addAll(sourceRecentItems);
                            for (Object item : sourceRecentItems) {
                                String packageName = dynamicAdapterItemPackage(item);
                                if (packageName != null) recentPackages.add(packageName);
                            }
                            String message = TAG + ": recent queue wrapper fallback kept native A0V items="
                                    + sourceRecentItems.size();
                            String previous = DOCK_FILTER_LOG_STATES.put("recent-wrapper-fallback", message);
                            if (!message.equals(previous)) LogGate.log(message);
                        }

                        Object divider = dividerItems.isEmpty() ? null : dividerItems.get(0);
                        if (!recentItems.isEmpty() && divider == null && modelDivider != null) {
                            divider = modelDivider;
                        }
                        if (!recentItems.isEmpty() && divider == null) {
                            String error = TAG + ": Horizon divider A0F unavailable; original dock list kept";
                            String previous = DOCK_FILTER_LOG_STATES.put("recent-divider-error", error);
                            if (!error.equals(previous)) LogGate.log(error);
                            return;
                        }
                        // Rust applies the limit after hidden packages are filtered.

                        working = new java.util.ArrayList<>(pinnedItems.size()
                                + recentItems.size() + navigationItems.size()
                                + libraryItems.size() + (recentItems.isEmpty() ? 0 : 1));
                        working.addAll(pinnedItems);
                        if (!recentItems.isEmpty()) working.add(divider);
                        working.addAll(recentItems);
                        working.addAll(navigationItems);
                        working.addAll(libraryItems);
                        pinnedForLog = pinnedItems;
                        recentForLog = recentItems;
                    } else {
                        // Vanilla is deliberately untouched: use Horizon's exact A0V result.
                        working = new java.util.ArrayList<>(source);
                    }

                    String[] packages = new String[working.size()];
                    String[] kinds = new String[working.size()];
                    for (int i = 0; i < working.size(); i++) {
                        Object item = working.get(i);
                        packages[i] = dynamicAdapterItemPackage(item);
                        String kind = item == modelDivider ? "DIVIDER" : dockItemKind(item);
                        // A09 may supply raw App records without the Dock enum wrapper.
                        // Their non-empty package identifies them as app rows.
                        if (kind == null && packages[i] != null && !packages[i].isEmpty()) {
                            kind = "APP";
                        }
                        kinds[i] = kind;
                    }
                    int[] plan = nativePlanDockItems(packages, kinds, layoutMode, configuredDockPinLimit(), recentLimit);
                    if (plan == null || plan.length < 3 || plan[2] < 0
                            || plan[2] > working.size() || plan.length != plan[2] + 3) {
                        LogGate.log(TAG + ": Rust Dock planner returned an invalid result; source kept");
                        return;
                    }

                    if (planDropsAllApps(packages, kinds, plan)) {
                        LogGate.log(TAG + ": Rust Dock planner removed every app; source kept");
                        return;
                    }
                    int keptCount = plan[2];
                    dockPinnedCount = plan[0];
                    dockRecentCount = plan[1];
                    dockFixedCount = 0;
                    dockDividerCount = 0;
                    java.util.ArrayList<Object> ordered = new java.util.ArrayList<>(keptCount);
                    for (int i = 0; i < keptCount; i++) {
                        int sourceIndex = plan[i + 3];
                        if (sourceIndex < 0 || sourceIndex >= working.size()) {
                            LogGate.log(TAG + ": Rust Dock planner returned an invalid source index; source kept");
                            return;
                        }
                        String kind = kinds[sourceIndex];
                        if ("LIBRARY".equals(kind) || "NAVIGATION_ITEM".equals(kind)) {
                            dockFixedCount++;
                        } else if ("DIVIDER".equals(kind)) {
                            dockDividerCount++;
                        }
                        ordered.add(working.get(sourceIndex));
                    }
                    // Library may be a sibling View rather than an A0V model item.
                    dockFixedCount = Math.max(1, dockFixedCount);
                    boolean changed = ordered.size() != source.size();
                    if (!changed) {
                        for (int i = 0; i < ordered.size(); i++) {
                            if (ordered.get(i) != source.get(i)) {
                                changed = true;
                                break;
                            }
                        }
                    }
                    if (changed) param.setResult(ordered);

                    String policy = TAG + ": Rust Dock policy source=" + source.size()
                            + " model=" + working.size() + " pinned=" + dockPinnedCount
                            + " recent=" + dockRecentCount + " queue=" + queueSize
                            + " queueAdded=" + queueAdded + " fullQueue=" + fullQueueRead
                            + " removed=" + (working.size() - keptCount)
                            + " layout=" + (layoutMode == 1 ? "expanded" : "vanilla")
                            + " recentLimit=" + (layoutMode == 1 ? Integer.toString(recentLimit) : "unlimited")
                            + " pinnedPkgs=" + packageCsv(pinnedForLog)
                            + " recentPkgs=" + packageCsv(recentForLog);
                    if (!policy.equals(lastDockPolicyLog)) {
                        lastDockPolicyLog = policy;
                        LogGate.log(policy);
                    }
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

/** True when the plan keeps no app although at least one non-hidden app was offered. */
private static boolean planDropsAllApps(String[] packages, String[] kinds, int[] plan) {
    boolean[] keep = nativeFilterPackages(packages);
    if (keep == null || keep.length != packages.length) return false;
    boolean offered = false;
    for (int i = 0; i < packages.length; i++) {
        if (keep[i] && "APP".equals(kinds[i])) { offered = true; break; }
    }
    if (!offered) return false;
    for (int i = 0; i < plan[2]; i++) {
        int index = plan[i + 3];
        if (index >= 0 && index < kinds.length && "APP".equals(kinds[index])) return false;
    }
    return true;
}

private static void filterDynamicAppsListField(Object owner, String fieldName, String label) {
    if (owner == null) return;
    try {
        Object value = XposedHelpers.getObjectField(owner, fieldName);
        if (!(value instanceof java.util.List)) {
            if ("adapter".equals(label)) {
                XposedBridge.log(TAG + ": DynamicAppsContentAdapter A0C is not a List");
            }
            return;
        }
        java.util.List<?> source = (java.util.List<?>) value;
        String[] packages = new String[source.size()];
        String[] kinds = new String[source.size()];
        boolean hasDivider = false;
        for (int i = 0; i < source.size(); i++) {
            Object item = source.get(i);
            packages[i] = dynamicAdapterItemPackage(item);
            String kind = dockItemKind(item);
            if (kind == null && packages[i] != null && !packages[i].isEmpty()) kind = "APP";
            kinds[i] = kind;
            if ("DIVIDER".equals(kind)) hasDivider = true;
        }

        java.util.ArrayList<Object> filtered = new java.util.ArrayList<>(source.size());
        if (label.startsWith("data source") && configuredDockLayoutMode() == 1 && hasDivider) {
            // A0V is not the only route into RecyclerView: Horizon can repopulate the
            // data-source list directly. Apply the same Rust planner at that boundary
            // so recent limits and divider removal survive those updates as well.
            int[] plan = nativePlanDockItems(packages, kinds, 1, configuredDockPinLimit(), MAX_RECENT_APPS);
            if (plan == null || plan.length < 3 || plan[2] < 0
                    || plan[2] > source.size() || plan.length != plan[2] + 3) return;
            if (planDropsAllApps(packages, kinds, plan)) return;
            for (int i = 0; i < plan[2]; i++) {
                int index = plan[i + 3];
                if (index < 0 || index >= source.size()) return;
                filtered.add(source.get(index));
            }
        } else {
            boolean[] keep = nativeFilterPackages(packages);
            if (keep == null || keep.length != source.size()) return;
            for (int i = 0; i < source.size(); i++) {
                if (keep[i]) filtered.add(source.get(i));
            }
        }
        int removed = source.size() - filtered.size();
        if (removed > 0) setObjectFieldCompat(owner, fieldName, filtered);
        String message = TAG + ": Rust DynamicAppsContentAdapter "
                + ("adapter".equals(label) ? "" : label + " ")
                + "items=" + source.size() + " hiddenRemoved=" + removed
                + " plannedRecent=" + (label.startsWith("data source")
                    && configuredDockLayoutMode() == 1 && hasDivider);
        String previous = DOCK_FILTER_LOG_STATES.put(label, message);
        if (!message.equals(previous)) {
            LogGate.log(message);
            XposedBridge.log(message);
        }
    } catch (Throwable t) {
        String message = TAG + ": DynamicAppsContentAdapter "
                + ("adapter".equals(label) ? "item filter" : label + " filter")
                + " failed: " + t;
        XposedBridge.log(message);
        LogGate.log(message);
    }
}

private static void filterDynamicAppsAdapterItems(Object adapter) {
    filterDynamicAppsListField(adapter, "A0C", "adapter");
}

private static String dynamicAdapterItemPackage(Object item) {
    return DockItemMatcher.packageName(item);
}

private static String packageCsv(java.util.List<?> items) {
    if (items == null || items.isEmpty()) return "";
    StringBuilder out = new StringBuilder();
    for (Object item : items) {
        String pkg = dynamicAdapterItemPackage(item);
        if (pkg == null || pkg.isEmpty()) continue;
        if (out.length() > 0) out.append(',');
        if (out.length() < 480) out.append(pkg);
    }
    return out.toString();
}

/**
 * Dock item kinds use different enum fields in the supplied SystemUX build:
 * X.0h3 stores the kind in A00, while X.0h2 stores it in A08.
 */
private static final java.util.concurrent.ConcurrentHashMap<Class<?>, java.lang.reflect.Field[]>
        DOCK_KIND_FIELDS = new java.util.concurrent.ConcurrentHashMap<>();
private static final String[] DOCK_KIND_FIELD_NAMES = {"A00", "A08"};
private static final java.util.concurrent.ConcurrentHashMap<Class<?>, java.lang.reflect.Method>
        RECYCLER_ADAPTER_GETTERS = new java.util.concurrent.ConcurrentHashMap<>();
private static final java.util.concurrent.ConcurrentHashMap<Class<?>, java.lang.reflect.Field>
        RECYCLER_ADAPTER_FIELDS = new java.util.concurrent.ConcurrentHashMap<>();
private static final java.util.concurrent.ConcurrentHashMap<Class<?>, java.lang.reflect.Method>
        RECYCLER_ITEM_COUNT_METHODS = new java.util.concurrent.ConcurrentHashMap<>();

private static java.lang.reflect.Field[] dockKindFields(Class<?> type) {
    java.lang.reflect.Field[] cached = DOCK_KIND_FIELDS.get(type);
    if (cached != null) return cached;

    java.util.ArrayList<java.lang.reflect.Field> fields = new java.util.ArrayList<>(4);
    for (Class<?> cls = type; cls != null && cls != Object.class; cls = cls.getSuperclass()) {
        for (String name : DOCK_KIND_FIELD_NAMES) {
            try {
                java.lang.reflect.Field field = cls.getDeclaredField(name);
                if (field.getType() == int.class) continue;
                field.setAccessible(true);
                fields.add(field);
            } catch (NoSuchFieldException | RuntimeException ignored) { }
        }
    }
    java.lang.reflect.Field[] resolved = fields.toArray(new java.lang.reflect.Field[0]);
    java.lang.reflect.Field[] previous = DOCK_KIND_FIELDS.putIfAbsent(type, resolved);
    return previous == null ? resolved : previous;
}

private static String dockItemKind(Object item) {
    if (item == null) return null;
    for (java.lang.reflect.Field field : dockKindFields(item.getClass())) {
        try {
            Object value = field.get(item);
            if (value == null) continue;
            String text = value instanceof Enum ? ((Enum<?>) value).name() : value.toString();
            String kind = nativeDockItemKind(text);
            if (kind != null) return kind;
        } catch (Throwable ignored) { }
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
        String[] packages = new String[arr.length()];
        for (int i = 0; i < arr.length(); i++) {
            org.json.JSONObject item = arr.optJSONObject(i);
            if (item == null) {
                packages[i] = null;
            } else {
                String packageName = item.optString("appPackageName", "");
                if (packageName.isEmpty()) packageName = item.optString("packageName", "");
                packages[i] = packageName;
            }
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
    /** Default pin limit; the user can tune it from 5 to 8 in the settings screen. */
    private static final int DEFAULT_DOCK_PIN_LIMIT = 10;
private static final int MAX_RECENT_APPS = 5;
private static volatile int cachedDockPinLimit = DEFAULT_DOCK_PIN_LIMIT;
private static volatile boolean dockPinLimitLoaded;
private static volatile int cachedDockLayoutMode = -1;
private static volatile int cachedDockLengthExtra;
private static volatile boolean dockLengthLoaded;
private static volatile int stableStatusRight;

/** Capture the host Application context from Application.attach; no Xposed helper is required. */
static void setApplicationContext(Context context) {
    if (context == null) return;
    Context application = context.getApplicationContext();
    systemContext = application != null ? application : context;
    markSystemUxActive(systemContext);
    refreshDockSettings();
}

/** Writes the current boot count so SettingsActivity can verify that hooks really loaded. */
private static void markSystemUxActive(Context context) {
    try {
        android.content.ContentResolver resolver = context.getContentResolver();
        int boot = android.provider.Settings.Global.getInt(resolver,
                android.provider.Settings.Global.BOOT_COUNT, -1);
        if (boot >= 0) {
            android.provider.Settings.System.putInt(resolver, Keys.MODULE_ACTIVE_BOOT, boot);
        }
    } catch (Throwable t) {
        LogGate.log(TAG + ": module liveness marker failed: " + t);
    }
}

/** Read settings once per SystemUX process; Apply restarts SystemUX after setting changes. */
private static void refreshDockSettings() {
    cachedDockLayoutMode = -1;
    dockPinLimitLoaded = false;
    dockLengthLoaded = false;
    launcherAllowedLoaded = false;
    Context context = systemContext;
    if (context != null && nativeCoreLoaded) {
        cachedLauncherAllowed = Prefs.showLauncherInDock(context);
        launcherAllowedLoaded = true;
        nativeSetLauncherVisible(cachedLauncherAllowed);
    }
}

static int configuredDockLayoutMode() {
    int cached = cachedDockLayoutMode;
    if (cached >= 0) return cached;
    Context context = systemContext;
    if (context != null) {
        cached = Prefs.dockLayoutMode(context);
        cachedDockLayoutMode = cached;
        return cached;
    }
    return 0;
}
private static int configuredDockPinLimit() {
    if (!dockPinLimitLoaded) {
        Context context = systemContext;
        if (context != null) {
            cachedDockPinLimit = Prefs.dockPinLimit(context);
            dockPinLimitLoaded = true;
        }
    }
    // Rust normalizes this too; keep the hook safe if a snapshot is missing or stale.
        return Math.max(5, Math.min(10, cachedDockPinLimit));
}

/** Manual extra Dock length in pixels from the settings slider (0 = automatic only). */
private static int configuredDockLengthExtra() {
    if (!dockLengthLoaded) {
        Context context = systemContext;
        if (context != null) {
            cachedDockLengthExtra = Prefs.dockLengthExtra(context);
            dockLengthLoaded = true;
        }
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
private static final int TAG_ADAPTIVE_WINDOW_BASE_HEIGHT = 0x7ffa0213;
private static final int TAG_ADAPTIVE_WINDOW_BASE_WIDTH = 0x7ffa0214;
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
private static final String STATUS_VIEW_CLASS =
        "com.oculus.panelapp.anytimeui.bar.status.SystemStatusView";
private static final String RESIZE_SERVICE_CLASS = "com.oculus.vrshell.privateipc.ResizeIPCService";
/** Verified against VrShell's IResizeIPCService binder: AHo(token, width, height) is code 101. */
private static final int RESIZE_IPC_TRANSACTION = 101;
private static final java.util.Map<Activity, ResizeSession> RESIZE_SESSIONS =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<Activity, ResizeSession>());
private static final java.util.Set<Activity> RESIZE_ATTEMPTED =
        java.util.Collections.synchronizedSet(
                java.util.Collections.newSetFromMap(new java.util.WeakHashMap<Activity, Boolean>()));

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
    View decor;
    ViewTreeObserver.OnGlobalLayoutListener resizeObserver;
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
                    refreshDockSettings();
                    RESIZE_ATTEMPTED.remove(activity);
                    prepareResizeSession(activity);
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
    if (configuredDockLayoutMode() != 1 || activity == null || activity.isFinishing()) return;
    if (!RESIZE_ATTEMPTED.add(activity)) return;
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
    RESIZE_ATTEMPTED.remove(activity);
    synchronized (RESIZE_SESSIONS) {
        session = RESIZE_SESSIONS.remove(activity);
    }
    if (session == null) return;
    if (session.decor != null && session.resizeObserver != null) {
        ViewTreeObserver observer = session.decor.getViewTreeObserver();
        if (observer.isAlive()) observer.removeOnGlobalLayoutListener(session.resizeObserver);
        session.resizeObserver = null;
    }
    if (!session.bound) return;
    try {
        activity.unbindService(session.connection);
    } catch (Throwable t) {
        LogGate.log(TAG + ": ResizeIPC unbind failed: " + t);
    }
}

private static void requestOuterPanelResize(android.view.ViewGroup apps, int targetPanelWidth) {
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
    if (!(decor.getTag(TAG_ADAPTIVE_WINDOW_BASE_WIDTH) instanceof Integer)) {
        decor.setTag(TAG_ADAPTIVE_WINDOW_BASE_WIDTH, currentWidth);
    }
    Object baseHeight = decor.getTag(TAG_ADAPTIVE_WINDOW_BASE_HEIGHT);
    if (!(baseHeight instanceof Integer)) {
        decor.setTag(TAG_ADAPTIVE_WINDOW_BASE_HEIGHT, currentHeight);
        baseHeight = currentHeight;
    }
    session.pendingWidth = targetPanelWidth;
    session.pendingHeight = (Integer) baseHeight;
    if (session.pendingWidth != session.lastWidth
            || session.pendingHeight != session.lastHeight) {
        LogGate.log(TAG + ": Rust dock panel plan panel=" + session.pendingWidth);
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
        Activity activity = session.activity;
        View decor = activity.isFinishing() || activity.getWindow() == null
                ? null : activity.getWindow().getDecorView();
        if (session.decor != null && session.resizeObserver != null) {
            ViewTreeObserver previous = session.decor.getViewTreeObserver();
            if (previous.isAlive()) previous.removeOnGlobalLayoutListener(session.resizeObserver);
            session.resizeObserver = null;
        }
        session.decor = decor;
        if (decor != null) {
            ViewTreeObserver observer = decor.getViewTreeObserver();
            if (observer.isAlive()) {
                ViewTreeObserver.OnGlobalLayoutListener verification =
                        new ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override public void onGlobalLayout() {
                        ViewTreeObserver current = decor.getViewTreeObserver();
                        if (current.isAlive()) current.removeOnGlobalLayoutListener(this);
                        if (session.resizeObserver == this) session.resizeObserver = null;
                        int actualWidth = decor.getWidth();
                        if (Math.abs(actualWidth - expectedWidth) <= 2) {
                            LogGate.log(TAG + ": outer AnytimeUI panel resize applied; width="
                                    + actualWidth + "px");
                        } else {
                            LogGate.log(TAG + ": outer AnytimeUI panel resize not reflected; requested="
                                    + expectedWidth + "px actual=" + actualWidth + "px");
                            // A later layout can retry if the Binder request was not applied.
                            if (session.lastWidth == expectedWidth) {
                                session.lastWidth = -1;
                                session.lastHeight = -1;
                            }
                        }
                    }
                };
                session.resizeObserver = verification;
                observer.addOnGlobalLayoutListener(verification);
            }
        }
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

private static java.lang.reflect.Method recyclerAdapterGetter(Class<?> type) {
    java.lang.reflect.Method cached = RECYCLER_ADAPTER_GETTERS.get(type);
    if (cached != null) return cached;
    try {
        java.lang.reflect.Method resolved = type.getMethod("getAdapter");
        java.lang.reflect.Method previous = RECYCLER_ADAPTER_GETTERS.putIfAbsent(type, resolved);
        return previous == null ? resolved : previous;
    } catch (Throwable ignored) {
        return null;
    }
}

private static java.lang.reflect.Field recyclerAdapterField(Class<?> type) {
    java.lang.reflect.Field cached = RECYCLER_ADAPTER_FIELDS.get(type);
    if (cached != null) return cached;
    for (Class<?> cls = type; cls != null && cls != Object.class; cls = cls.getSuperclass()) {
        try {
            java.lang.reflect.Field resolved = cls.getDeclaredField("mAdapter");
            resolved.setAccessible(true);
            java.lang.reflect.Field previous = RECYCLER_ADAPTER_FIELDS.putIfAbsent(type, resolved);
            return previous == null ? resolved : previous;
        } catch (NoSuchFieldException ignored) {
        } catch (Throwable ignored) {
            return null;
        }
    }
    return null;
}

private static java.lang.reflect.Method recyclerItemCountMethod(Class<?> type) {
    java.lang.reflect.Method cached = RECYCLER_ITEM_COUNT_METHODS.get(type);
    if (cached != null) return cached;
    for (Class<?> cls = type; cls != null && cls != Object.class; cls = cls.getSuperclass()) {
        try {
            java.lang.reflect.Method resolved = cls.getDeclaredMethod("getItemCount");
            resolved.setAccessible(true);
            java.lang.reflect.Method previous = RECYCLER_ITEM_COUNT_METHODS.putIfAbsent(type, resolved);
            return previous == null ? resolved : previous;
        } catch (NoSuchMethodException ignored) {
        } catch (Throwable ignored) {
            return null;
        }
    }
    return null;
}

private static final class DockGeometryCache {
    final long key;
    final int contentWidth;
    final int panelWidth;
    final int stripShift;
    final int libraryShift;
    DockGeometryCache(long key, int contentWidth, int panelWidth, int stripShift,
            int libraryShift) {
        this.key = key;
        this.contentWidth = contentWidth;
        this.panelWidth = panelWidth;
        this.stripShift = stripShift;
        this.libraryShift = libraryShift;
    }
}

private static final String[] HORIZONTAL_CONSTRAINT_FIELDS = {
        "leftToLeft", "leftToRight", "rightToLeft", "rightToRight",
        "startToStart", "startToEnd", "endToStart", "endToEnd"
};

private static final class ConstraintLayoutFields {
    final java.lang.reflect.Field[] anchors;
    final java.lang.reflect.Field horizontalBias;
    ConstraintLayoutFields(java.lang.reflect.Field[] anchors,
            java.lang.reflect.Field horizontalBias) {
        this.anchors = anchors;
        this.horizontalBias = horizontalBias;
    }
}

private static final java.util.Map<Class<?>, ConstraintLayoutFields> CONSTRAINT_LAYOUT_FIELDS =
        new java.util.HashMap<Class<?>, ConstraintLayoutFields>();

private static final class LibraryLayoutState {
    final boolean constraintLayout;
    final int[] anchors;
    final float horizontalBias;
    final int marginStart;
    final int marginEnd;
    final int appliedShift;

    LibraryLayoutState(boolean constraintLayout, int[] anchors, float horizontalBias,
            int marginStart, int marginEnd, int appliedShift) {
        this.constraintLayout = constraintLayout;
        this.anchors = anchors;
        this.horizontalBias = horizontalBias;
        this.marginStart = marginStart;
        this.marginEnd = marginEnd;
        this.appliedShift = appliedShift;
    }
}

private static java.lang.reflect.Field dockLayoutField(Class<?> type, String name) {
    for (Class<?> current = type; current != null && current != Object.class;
            current = current.getSuperclass()) {
        try {
            java.lang.reflect.Field field = current.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException ignored) { }
        catch (Throwable ignored) { return null; }
    }
    return null;
}

private static ConstraintLayoutFields constraintLayoutFields(Class<?> type) {
    synchronized (CONSTRAINT_LAYOUT_FIELDS) {
        if (CONSTRAINT_LAYOUT_FIELDS.containsKey(type)) return CONSTRAINT_LAYOUT_FIELDS.get(type);
        java.lang.reflect.Field[] anchors =
                new java.lang.reflect.Field[HORIZONTAL_CONSTRAINT_FIELDS.length];
        for (int i = 0; i < HORIZONTAL_CONSTRAINT_FIELDS.length; i++) {
            anchors[i] = dockLayoutField(type, HORIZONTAL_CONSTRAINT_FIELDS[i]);
            if (anchors[i] == null || anchors[i].getType() != int.class) {
                CONSTRAINT_LAYOUT_FIELDS.put(type, null);
                return null;
            }
        }
        java.lang.reflect.Field bias = dockLayoutField(type, "horizontalBias");
        if (bias == null || bias.getType() != float.class) {
            CONSTRAINT_LAYOUT_FIELDS.put(type, null);
            return null;
        }
        ConstraintLayoutFields resolved = new ConstraintLayoutFields(anchors, bias);
        CONSTRAINT_LAYOUT_FIELDS.put(type, resolved);
        return resolved;
    }
}

private static boolean isConstraintLayoutParams(ViewGroup.LayoutParams params) {
    if (params == null) return false;
    for (Class<?> current = params.getClass(); current != null && current != Object.class;
            current = current.getSuperclass()) {
        if ("androidx.constraintlayout.widget.ConstraintLayout$LayoutParams"
                .equals(current.getName())) return true;
    }
    return false;
}

private static View findLibraryChild(ViewGroup apps, int id) {
    if (apps == null || id == 0) return null;
    for (int i = 0; i < apps.getChildCount(); i++) {
        View child = apps.getChildAt(i);
        if (child != null && child.getId() == id) return child;
    }
    android.view.ViewParent parentObject = apps.getParent();
    if (parentObject instanceof ViewGroup) {
        ViewGroup parent = (ViewGroup) parentObject;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (child != null && child.getId() == id) return child;
        }
    }
    return null;
}

private static int libraryAppliedMargin(View library) {
    Object value = library == null ? null : library.getTag(TAG_LIBRARY_LAYOUT_STATE);
    return value instanceof LibraryLayoutState
            && !((LibraryLayoutState) value).constraintLayout
            ? ((LibraryLayoutState) value).appliedShift : 0;
}

/**
 * Anchor Library through its parent's layout contract, not a per-frame transform.
 * A RecyclerView item gets a persistent start margin; a BarView sibling uses the
 * ConstraintLayout parent's END anchor. RecyclerView's normal item animations remain enabled.
 */
private static boolean applyLibraryEdge(View library, ViewGroup apps, int shift, int edgeInset,
                                       int panelWidth) {
    if (library == null) return false;
    ViewGroup.LayoutParams raw = library.getLayoutParams();
    if (raw == null) return false;
    Object existing = library.getTag(TAG_LIBRARY_LAYOUT_STATE);
    LibraryLayoutState state = existing instanceof LibraryLayoutState
            ? (LibraryLayoutState) existing : null;

    if (library.getParent() == apps && raw instanceof ViewGroup.MarginLayoutParams) {
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) raw;
        int originalStart = state != null && !state.constraintLayout
                ? state.marginStart : params.getMarginStart();
        int originalEnd = state != null && !state.constraintLayout
                ? state.marginEnd : params.getMarginEnd();
        // The Rust estimate uses an ideal slot width; dividers and actual item pitch
        // differ, so refine the margin from the real laid-out Library position. The
        // correction is incremental and converges on "panel edge minus edgeInset".
        int targetStart = Math.max(0, shift);
        if (state != null && !state.constraintLayout && panelWidth > 0
                && library.getWidth() > 0) {
            int desiredLeft = Math.max(0, panelWidth - edgeInset - library.getWidth());
            targetStart = Math.max(0, state.appliedShift + desiredLeft - library.getLeft());
        }
        boolean needsStateUpdate = state == null || state.constraintLayout
                || state.appliedShift != targetStart;
        boolean changed = params.getMarginStart() != targetStart
                || params.getMarginEnd() != originalEnd;
        if (changed) {
            params.setMarginStart(targetStart);
            params.setMarginEnd(originalEnd);
            library.setLayoutParams(params);
        }
        if (needsStateUpdate) {
            library.setTag(TAG_LIBRARY_LAYOUT_STATE, new LibraryLayoutState(false, null, 0f,
                    originalStart, originalEnd, targetStart));
        }
        return changed;
    }

    if (isConstraintLayoutParams(raw)) {
        ConstraintLayoutFields fields = constraintLayoutFields(raw.getClass());
        if (fields == null) return false;
        boolean needsStateUpdate = state == null || !state.constraintLayout;
        int[] anchors = state != null && state.constraintLayout
                ? state.anchors : new int[HORIZONTAL_CONSTRAINT_FIELDS.length];
        float bias = state != null && state.constraintLayout ? state.horizontalBias : 0.5f;
        int originalStart = state != null && state.constraintLayout
                ? state.marginStart : ((ViewGroup.MarginLayoutParams) raw).getMarginStart();
        int originalEnd = state != null && state.constraintLayout
                ? state.marginEnd : ((ViewGroup.MarginLayoutParams) raw).getMarginEnd();
        if (needsStateUpdate) {
            for (int i = 0; i < HORIZONTAL_CONSTRAINT_FIELDS.length; i++) {
                try { anchors[i] = fields.anchors[i].getInt(raw); }
                catch (Throwable ignored) { return false; }
            }
            try { bias = fields.horizontalBias.getFloat(raw); }
            catch (Throwable ignored) { return false; }
        }

        boolean changed = false;
        for (int i = 0; i < HORIZONTAL_CONSTRAINT_FIELDS.length; i++) {
            java.lang.reflect.Field field = fields.anchors[i];
            try {
                int target = i == HORIZONTAL_CONSTRAINT_FIELDS.length - 1 ? 0 : -1;
                if (field.getInt(raw) != target) {
                    field.setInt(raw, target);
                    changed = true;
                }
            } catch (Throwable ignored) { return false; }
        }
        try {
            if (Math.abs(fields.horizontalBias.getFloat(raw) - 1f) > 0.001f) {
                fields.horizontalBias.setFloat(raw, 1f);
                changed = true;
            }
        } catch (Throwable ignored) { return false; }

        ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) raw;
        if (margins.getMarginEnd() != edgeInset) {
            margins.setMarginEnd(edgeInset);
            changed = true;
        }
        if (changed) library.setLayoutParams(raw);
        if (needsStateUpdate) {
            library.setTag(TAG_LIBRARY_LAYOUT_STATE, new LibraryLayoutState(true, anchors, bias,
                    originalStart, originalEnd, 0));
        }
        return changed;
    }
    return false;
}

private static boolean restoreLibraryLayout(View library) {
    if (library == null) return false;
    Object value = library.getTag(TAG_LIBRARY_LAYOUT_STATE);
    if (!(value instanceof LibraryLayoutState)) return false;
    LibraryLayoutState state = (LibraryLayoutState) value;
    ViewGroup.LayoutParams raw = library.getLayoutParams();
    if (raw instanceof ViewGroup.MarginLayoutParams) {
        ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) raw;
        margins.setMarginStart(state.marginStart);
        margins.setMarginEnd(state.marginEnd);
        if (state.constraintLayout) {
            ConstraintLayoutFields fields = constraintLayoutFields(raw.getClass());
            if (fields != null) {
                for (int i = 0; i < HORIZONTAL_CONSTRAINT_FIELDS.length; i++) {
                    try { fields.anchors[i].setInt(raw, state.anchors[i]); }
                    catch (Throwable ignored) { }
                }
                try { fields.horizontalBias.setFloat(raw, state.horizontalBias); }
                catch (Throwable ignored) { }
            }
        }
        library.setLayoutParams(raw);
    }
    library.setTag(TAG_LIBRARY_LAYOUT_STATE, null);
    return true;
}

private static void clearExpandedGeometry(ViewGroup apps) {
    if (apps == null) return;
    boolean changed = false;
    Object originalPadding = apps.getTag(TAG_ADAPTIVE_ORIGINAL_PADDING);
    if (originalPadding instanceof int[]) {
        int[] padding = (int[]) originalPadding;
        if (apps.getPaddingLeft() != padding[0] || apps.getPaddingRight() != padding[1]) {
            apps.setPadding(padding[0], apps.getPaddingTop(), padding[1], apps.getPaddingBottom());
            changed = true;
        }
    }
    Object originalWidth = apps.getTag(TAG_ADAPTIVE_ORIGINAL_WIDTH);
    ViewGroup.LayoutParams appsParams = apps.getLayoutParams();
    if (originalWidth instanceof Integer && appsParams != null
            && appsParams.width != (Integer) originalWidth) {
        appsParams.width = (Integer) originalWidth;
        apps.setLayoutParams(appsParams);
        changed = true;
    }
    int id = libraryIdFor(apps.getContext());
    for (int i = 0; i < apps.getChildCount(); i++) {
        View child = apps.getChildAt(i);
        if (child != null && (id == 0 || child.getId() == id)) {
            changed |= restoreLibraryLayout(child);
        }
    }
    android.view.ViewParent parentObject = apps.getParent();
    if (parentObject instanceof ViewGroup) {
        ViewGroup parent = (ViewGroup) parentObject;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (child != null && child.getId() == id) {
                changed |= restoreLibraryLayout(child);
            }
        }
    }
    apps.setTag(TAG_ADAPTIVE_GEOMETRY, null);
    apps.setTag(TAG_ADAPTIVE_ORIGINAL_WIDTH, null);
    apps.setTag(TAG_ADAPTIVE_ORIGINAL_PADDING, null);
    Activity activity = findActivity(apps.getContext());
    if (activity != null && activity.getWindow() != null) {
        Object baseWidth = activity.getWindow().getDecorView()
                .getTag(TAG_ADAPTIVE_WINDOW_BASE_WIDTH);
        if (baseWidth instanceof Integer) {
            requestOuterPanelResize(apps, (Integer) baseWidth);
        }
    }
    if (changed) apps.requestLayout();
}

private static long dockGeometryKey(int slotWidth, int itemCount, int visibleContentWidth,
        int statusRight, int extraWidth, int pinnedCount, int recentCount, int libraryWidth,
        int edgeInset) {
    long hash = 0xcbf29ce484222325L;
    hash = (hash ^ slotWidth) * 0x100000001b3L;
    hash = (hash ^ itemCount) * 0x100000001b3L;
    hash = (hash ^ visibleContentWidth) * 0x100000001b3L;
    hash = (hash ^ statusRight) * 0x100000001b3L;
    hash = (hash ^ extraWidth) * 0x100000001b3L;
    hash = (hash ^ pinnedCount) * 0x100000001b3L;
    hash = (hash ^ recentCount) * 0x100000001b3L;
    hash = (hash ^ libraryWidth) * 0x100000001b3L;
    hash = (hash ^ edgeInset) * 0x100000001b3L;
    return hash;
}

private static void resizeAdaptiveDock(android.view.ViewGroup apps) {
    if (configuredDockLayoutMode() != 1) {
        clearExpandedGeometry(apps);
        return;
    }
    int count = 0;
    boolean adapterCountKnown = false;
    try {
        Object adapter = null;
        try {
            java.lang.reflect.Method getter = recyclerAdapterGetter(apps.getClass());
            if (getter != null) adapter = getter.invoke(apps);
        } catch (Throwable ignored) { }
        if (adapter == null) {
            // Cached RecyclerView.mAdapter fallback for framework variants without getAdapter().
            try {
                java.lang.reflect.Field field = recyclerAdapterField(apps.getClass());
                if (field != null) adapter = field.get(apps);
            } catch (Throwable ignored) { }
        }
        if (adapter != null) {
            java.lang.reflect.Method itemCount = recyclerItemCountMethod(adapter.getClass());
            if (itemCount != null) {
                Object result = itemCount.invoke(adapter);
                if (result instanceof Integer) {
                    count = (Integer) result;
                    adapterCountKnown = true;
                }
            }
        }
    } catch (Throwable ignored) {
        // Use the model count if this framework variant exposes no readable adapter.
    }
    int adapterCount = count;
    // A successfully read adapter count is authoritative, including zero. Model counts
    // are only a fallback when RecyclerView/its adapter is not available; taking max()
    // here can preserve stale slots after the adapter has removed items.
    int modelCount = dockPinnedCount + dockRecentCount
            + dockDividerCount + dockFixedCount;
    if (!adapterCountKnown) count = modelCount;
    int libraryId = libraryIdFor(apps.getContext());
    View libraryChild = findLibraryChild(apps, libraryId);
    // When Library is a BarView sibling, it is not part of RecyclerView's adapter count.
    // Add only that known fixed slot when the model plan confirms it is missing.
    if (adapterCountKnown && libraryChild != null && libraryChild.getParent() != apps
            && modelCount > adapterCount) {
        count = adapterCount + 1;
    }
    if (adapterCount != lastLoggedAdapterCount || count != lastLoggedDockCount) {
        lastLoggedAdapterCount = adapterCount;
        lastLoggedDockCount = count;
        LogGate.log(TAG + ": adaptive Dock item counts adapter=" + adapterCount
                + " pinned=" + dockPinnedCount + " recent=" + dockRecentCount
                + " widthSlots=" + count);
    }
    if (count < 1) return;

    int slotWidth = 0;
    View firstVisible = null;
    View secondVisible = null;
    for (int i = 0; i < apps.getChildCount(); i++) {
        View child = apps.getChildAt(i);
        if (child == null || child.getVisibility() != View.VISIBLE || child.getWidth() <= 0
                || child.getId() == libraryId) continue;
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
    if (slotWidth <= 0 && libraryChild != null) slotWidth = libraryChild.getWidth();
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
    final int rawVisibleContentPx = contentRight > contentLeft && contentLeft != Integer.MAX_VALUE
            ? contentRight - contentLeft : 0;
    final ViewGroup.LayoutParams appsLp = apps.getLayoutParams();
    if (appsLp == null) return;
    if (apps.getTag(TAG_ADAPTIVE_ORIGINAL_WIDTH) == null) {
        apps.setTag(TAG_ADAPTIVE_ORIGINAL_WIDTH, appsLp.width);
    }
    if (apps.getTag(TAG_ADAPTIVE_ORIGINAL_PADDING) == null) {
        apps.setTag(TAG_ADAPTIVE_ORIGINAL_PADDING,
                new int[]{apps.getPaddingLeft(), apps.getPaddingRight()});
    }

    View bar = apps;
    while (bar.getParent() instanceof View) {
        bar = (View) bar.getParent();
        if ("com.oculus.panelapp.anytimeui.bar.BarView".equals(bar.getClass().getName())) break;
    }

    int statusRight = 0;
    int statusLeft = 0;
    int statusWidth = 0;
    int edgeInset = 0;
    for (int i = 0; i < ((ViewGroup) bar).getChildCount(); i++) {
        View child = ((ViewGroup) bar).getChildAt(i);
        if (child != null && STATUS_VIEW_CLASS.equals(child.getClass().getName())) {
            statusLeft = child.getLeft();
            statusWidth = child.getWidth();
            // SystemStatusView stretches with the bar, so its own width creates a
            // feedback loop with the panel target. Measure the rightmost visible child
            // instead; that width is intrinsic and independent of the bar width.
            int statusTranslation = Math.round(child.getTranslationX());
            int measuredRight = 0;
            if (child instanceof ViewGroup) {
                ViewGroup statusGroup = (ViewGroup) child;
                int statusContentRight = 0;
                for (int j = 0; j < statusGroup.getChildCount(); j++) {
                    View part = statusGroup.getChildAt(j);
                    if (part != null && part.getVisibility() == View.VISIBLE) {
                        int partRight = part.getRight() + Math.round(part.getTranslationX());
                        statusContentRight = Math.max(statusContentRight, partRight);
                    }
                }
                // Child.getRight() is local to SystemStatusView. Convert the actual
                // visible control bounds to BarView coordinates. Never use the stretched
                // status container edge as a fallback: on first layout it can equal the
                // entire panel width and permanently inflate the Dock geometry.
                if (statusContentRight > 0) {
                    measuredRight = child.getLeft() + statusTranslation + statusContentRight;
                }
            } else {
                measuredRight = child.getRight() + statusTranslation;
            }
            statusRight = Math.max(statusRight, measuredRight);
            // The Library uses the configured clock inset even before the first apply pass.
            edgeInset = Math.round(ProfileHook.clockInsetPx(child.getContext()));
        }
    }
    // Keep the last valid measurement only while the status row has no laid-out
    // visible controls. A larger historical width is not authoritative: the row can
    // legitimately shrink after its profile slot is hidden or after the panel resizes.
    if (statusRight > 0) stableStatusRight = statusRight;
    else statusRight = stableStatusRight;

    // The width policy is pure Rust. Java only measures Android views and applies
    // the returned dimensions; negative adjustment now shrinks outer padding instead
    // of being swallowed by the old status-inset minimum.
    // The Library can be a RecyclerView item or a direct BarView sibling.
    // Exclude its persistent start margin from the measured app-content extent.
    final int visibleContentPx = Math.max(0, rawVisibleContentPx
            - libraryAppliedMargin(libraryChild));
    int libraryWidth = 0;
    if (libraryChild != null && libraryChild.getVisibility() == View.VISIBLE
            && libraryChild.getWidth() > 0) {
        libraryWidth = libraryChild.getParent() == apps
                ? Math.max(0, contentRight - libraryChild.getLeft())
                : libraryChild.getWidth();
    }
    if (libraryWidth <= 0) libraryWidth = slotWidth;
    final int extraWidth = configuredDockLengthExtra();
    final long geometryKey = dockGeometryKey(slotWidth, count, visibleContentPx, statusRight,
            extraWidth, dockPinnedCount, dockRecentCount, libraryWidth, edgeInset);
    Object cachedGeometry = apps.getTag(TAG_ADAPTIVE_GEOMETRY);
    final int contentPx;
    final int targetPanel;
    final int stripShift;
    final int libraryShift;
    if (cachedGeometry instanceof DockGeometryCache
            && ((DockGeometryCache) cachedGeometry).key == geometryKey) {
        DockGeometryCache cached = (DockGeometryCache) cachedGeometry;
        contentPx = cached.contentWidth;
        targetPanel = cached.panelWidth;
        stripShift = cached.stripShift;
        libraryShift = cached.libraryShift;
    } else {
        int[] geometry = nativeComputeDockLayout(slotWidth, count, visibleContentPx,
                statusRight, extraWidth, dockPinnedCount, dockRecentCount, libraryWidth,
                edgeInset);
        if (geometry == null || geometry.length < 4) return;
        contentPx = geometry[0];
        targetPanel = geometry[1];
        stripShift = geometry[2];
        libraryShift = geometry[3];
        apps.setTag(TAG_ADAPTIVE_GEOMETRY,
                new DockGeometryCache(geometryKey, contentPx, targetPanel, stripShift,
                        libraryShift));
    }
    // Give the strip the whole panel width and centre the app row with paddingLeft.
    // Library is anchored by its parent layout params; no child translation is required.
    final int appStart = Math.max(0, (targetPanel - contentPx) - stripShift);
    boolean changed = false;
    if (apps.getPaddingLeft() != appStart || apps.getPaddingRight() != 0) {
        apps.setPadding(appStart, apps.getPaddingTop(), 0, apps.getPaddingBottom());
        changed = true;
    }
    if (appsLp.width != targetPanel) {
        appsLp.width = targetPanel;
        apps.setLayoutParams(appsLp);
        changed = true;
    }
    // Layout params own the Library edge. No per-frame observer and no global
    // ItemAnimator changes: RecyclerView keeps its normal animations.
    if (libraryChild != null
            && applyLibraryEdge(libraryChild, apps, libraryShift, edgeInset, targetPanel)) changed = true;
    if (changed) {
        apps.requestLayout();
        LogGate.log(TAG + ": adaptive Dock symmetric strip content=" + contentPx
                + " panel=" + targetPanel + " stripShift=" + stripShift
                + " libraryShift=" + libraryShift + " libraryWidth=" + libraryWidth
                + " edgeInset=" + edgeInset + " items=" + count
                + " statusL=" + statusLeft + " statusW=" + statusWidth
                + " statusR=" + statusRight + " barW=" + bar.getWidth()
                + " padLeft=" + apps.getPaddingLeft()
                + " davW=" + apps.getWidth());
    }
    requestOuterPanelResize(apps, targetPanel);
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

/** Reads the setting from the process-local, observer-invalidated preference snapshot. */
private static volatile boolean cachedLauncherAllowed;
private static volatile boolean launcherAllowedLoaded;
private static boolean launcherAllowedInDock() {
    if (!launcherAllowedLoaded) {
        Context context = systemContext;
        if (context != null) {
            cachedLauncherAllowed = Prefs.showLauncherInDock(context);
            launcherAllowedLoaded = true;
            if (nativeCoreLoaded) nativeSetLauncherVisible(cachedLauncherAllowed);
        }
    }
    return cachedLauncherAllowed;
}

private static volatile Class<?> pinStoreIface;
private static volatile String pinMaxMethod;
private static volatile boolean pinStoreHooked;
private static volatile boolean pinLimitLogged;
// Counts are captured from the actual SystemUX pin store and recent-app model.
private static volatile int dockPinnedCount;
private static volatile int dockRecentCount;
private static volatile int dockFixedCount;
private static volatile int dockDividerCount;
private static volatile int lastLoggedAdapterCount = Integer.MIN_VALUE;
private static volatile int lastLoggedDockCount = Integer.MIN_VALUE;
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
            for (java.lang.reflect.Method m : t.getDeclaredMethods()) {
                if (m.getParameterTypes().length != 0) continue;
                if (m.getReturnType() == int.class) {
                    intName = m.getName();
                    ints++;
                }
                if (m.getReturnType() == java.util.ArrayList.class) {
                    hasList = true;
                }
            }
            if (ints == 1 && hasList) {
                iface = t;
                maxMethod = intName;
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
        // Horizon OS 206's NavigatorItemPinningManagerBinder stores the pin
        // repository through X.0pU; its concrete implementation in this SystemUX
        // build is X.0nz. Hook it directly as well so a restricted DexFile.entries()
        // implementation cannot silently leave the configured pin limit inactive.
        try {
            Class<?> knownStore = Class.forName("X.0nz", false, cl);
            hookPinMax(knownStore);
            LogGate.log(TAG + ": pin store implementation resolved directly: "
                    + knownStore.getName());
        } catch (ClassNotFoundException unavailableOnThisBuild) {
            LogGate.log(TAG + ": direct pin store implementation unavailable; dex discovery retained");
        } catch (Throwable t) {
            LogGate.log(TAG + ": direct pin store hook failed: " + t);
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
    // ZipEntry reports the uncompressed DEX size. Allocate that exact buffer once and
    // fill it directly, avoiding ByteArrayOutputStream's backing array plus toByteArray copy.
    final int maxDexBytes = 128 * 1024 * 1024;
    if (hint > 0 && hint <= maxDexBytes) {
        byte[] data = new byte[hint];
        int offset = 0;
        while (offset < data.length) {
            int read = in.read(data, offset, data.length - offset);
            if (read < 0) break;
            if (read == 0) {
                int value = in.read();
                if (value < 0) break;
                data[offset++] = (byte) value;
            } else {
                offset += read;
            }
        }
        return offset == data.length ? data : java.util.Arrays.copyOf(data, offset);
    }

    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream(
            Math.max(1 << 16, Math.min(hint, 1 << 20)));
    byte[] buffer = new byte[1 << 16];
    int read;
    while ((read = in.read(buffer)) != -1) {
        if (read > 0) bos.write(buffer, 0, read);
    }
    return bos.toByteArray();
}

private static void scanPinDex(byte[] dex, String targetDescriptor, java.util.List<String> out) {
    if (dex == null || dex.length < 0x70 || targetDescriptor == null || out == null) return;
    try {
        if (dex[0] != 'd' || dex[1] != 'e' || dex[2] != 'x' || dex[3] != '\n'
                || dex[7] != 0) return;
        java.nio.ByteBuffer data = java.nio.ByteBuffer.wrap(dex)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int fileSize = data.getInt(0x20);
        if (fileSize < 0x70 || fileSize > dex.length) return;

        int stringCount = data.getInt(0x38);
        int stringOffset = data.getInt(0x3c);
        int typeCount = data.getInt(0x40);
        int typeOffset = data.getInt(0x44);
        int classCount = data.getInt(0x60);
        int classOffset = data.getInt(0x64);
        if (!validDexTable(fileSize, stringOffset, stringCount, 4)
                || !validDexTable(fileSize, typeOffset, typeCount, 4)
                || !validDexTable(fileSize, classOffset, classCount, 32)) return;

        byte[] wanted = targetDescriptor.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        int wantedString = -1;
        for (int i = 0; i < stringCount; i++) {
            int valueOffset = data.getInt(stringOffset + i * 4);
            if (pinStringEquals(data, valueOffset, wanted)) {
                wantedString = i;
                break;
            }
        }
        if (wantedString < 0) return;

        int wantedType = -1;
        for (int i = 0; i < typeCount; i++) {
            if (data.getInt(typeOffset + i * 4) == wantedString) {
                wantedType = i;
                break;
            }
        }
        if (wantedType < 0 || wantedType > 0xffff) return;

        for (int i = 0; i < classCount; i++) {
            int definition = classOffset + i * 32;
            int classType = data.getInt(definition);
            int interfacesOffset = data.getInt(definition + 12);
            if (interfacesOffset <= 0 || interfacesOffset > fileSize - 4) continue;
            int interfaceCount = data.getInt(interfacesOffset);
            if (interfaceCount < 0
                    || !validDexTable(fileSize, interfacesOffset + 4, interfaceCount, 2)) continue;

            boolean implementsTarget = false;
            for (int j = 0; j < interfaceCount; j++) {
                if ((data.getShort(interfacesOffset + 4 + j * 2) & 0xffff) == wantedType) {
                    implementsTarget = true;
                    break;
                }
            }
            if (!implementsTarget || classType < 0 || classType >= typeCount) continue;

            int descriptorString = data.getInt(typeOffset + classType * 4);
            if (descriptorString < 0 || descriptorString >= stringCount) continue;
            int descriptorOffset = data.getInt(stringOffset + descriptorString * 4);
            String descriptor = pinReadString(data, descriptorOffset);
            if (descriptor != null && descriptor.length() > 2
                    && descriptor.charAt(0) == 'L' && descriptor.endsWith(";")) {
                out.add(descriptor.substring(1, descriptor.length() - 1).replace('/', '.'));
            }
        }
    } catch (Throwable t) {
        LogGate.log(TAG + ": invalid DEX during pin-store scan: " + t);
    }
}

private static boolean validDexTable(int dataLength, int offset, int count, int entrySize) {
    if (offset < 0 || count < 0 || entrySize <= 0) return false;
    long end = (long) offset + (long) count * entrySize;
    return offset <= dataLength && end <= dataLength;
}

/** DEX string_data_item lengths are ULEB128 UTF-16 lengths; descriptors are ASCII. */
private static int pinStringLength(java.nio.ByteBuffer data, int offset) {
    if (offset < 0 || offset >= data.limit()) return -1;
    long value = 0;
    int shift = 0;
    for (int i = 0; i < 5; i++) {
        int cursor = offset + i;
        if (cursor >= data.limit()) return -1;
        int part = data.get(cursor) & 0xff;
        value |= (long) (part & 0x7f) << shift;
        if ((part & 0x80) == 0) {
            return value <= Integer.MAX_VALUE ? (int) value : -1;
        }
        shift += 7;
    }
    return -1;
}

private static int pinStringDataOffset(java.nio.ByteBuffer data, int offset) {
    if (offset < 0 || offset >= data.limit()) return -1;
    for (int i = 0; i < 5; i++) {
        int cursor = offset + i;
        if (cursor >= data.limit()) return -1;
        if ((data.get(cursor) & 0x80) == 0) return cursor + 1;
    }
    return -1;
}

private static boolean pinStringEquals(java.nio.ByteBuffer data, int offset, byte[] wanted) {
    int length = pinStringLength(data, offset);
    int start = pinStringDataOffset(data, offset);
    if (length != wanted.length || start < 0
            || wanted.length >= data.limit() - start) return false;
    for (byte value : wanted) if (data.get(start++) != value) return false;
    return data.get(start) == 0;
}

private static String pinReadString(java.nio.ByteBuffer data, int offset) {
    int length = pinStringLength(data, offset);
    int start = pinStringDataOffset(data, offset);
    if (length < 0 || start < 0 || length >= data.limit() - start
            || data.get(start + length) != 0) return null;
    byte[] value = new byte[length];
    for (int i = 0; i < length; i++) value[i] = data.get(start + i);
    return new String(value, java.nio.charset.StandardCharsets.UTF_8);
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
                Object result = param.getResult();
                int limit = configuredDockPinLimit();
                // Preserve stock limits that are already higher; only lift a smaller limit.
                if (result instanceof Integer && ((Integer) result) < limit) {
                    param.setResult(limit);
                    if (!pinLimitLogged) {
                        pinLimitLogged = true;
                        LogGate.log(TAG + ": dock pin limit " + result + " -> " + limit);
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

        // Do not mutate or replace the pin store's returned list. SystemUX may use it
        // as a live backing list or as the working copy for add/remove transactions.
        // Hidden packages are filtered only at the dock model boundary above.
        LogGate.log(TAG + ": pin store list left untouched; dock-only filtering remains active");

        pinStoreHooked = true;
        LogGate.log(TAG + ": pin max hooked on " + impl.getName());
    } catch (Throwable t) {
        LogGate.log(TAG + ": pin max hook failed on " + impl.getName() + ": " + t);
    }
}

/**
 * Wrap only the stock Library button's own click listener. Other SystemUX views and
 * the global View event pipeline remain untouched.
 */
private static void hookLibraryClickListener() {
    try {
        XposedBridge.hookAllMethods(View.class, "setOnClickListener", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (!(param.thisObject instanceof View) || param.args == null || param.args.length == 0) return;
                View view = (View) param.thisObject;
                if (!isLibraryView(view)) return;
                Object listener = param.args[0];
                if (!(listener instanceof View.OnClickListener)
                        || listener instanceof LibraryClickListener) return;
                param.args[0] = new LibraryClickListener((View.OnClickListener) listener);
            }
        });
        XposedBridge.hookAllMethods(View.class, "performClick", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                View v = param.thisObject instanceof View ? (View) param.thisObject : null;
                if (!isLibraryView(v)) return;
                if (!nativeCoreLoaded || !Prefs.libraryRemap(v.getContext())) return;
                View root = v;
                final long key = Integer.toUnsignedLong(System.identityHashCode(root));
                if (nativeLibraryWasRecentlyHeld(key, android.os.SystemClock.uptimeMillis())
                        || recentlyLibraryLongPressed()) {
                    LogGate.log(TAG + ": click suppressed after Library hold");
                    param.setResult(Boolean.TRUE);
                    return;
                }
                handleLibraryTap(root, v, v.getContext(), null);
                param.setResult(Boolean.TRUE);
            }
        });
        XposedBridge.hookAllMethods(View.class, "performLongClick", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                View v = param.thisObject instanceof View ? (View) param.thisObject : null;
                if (!isLibraryView(v)) return;
                if (!nativeCoreLoaded || !Prefs.libraryRemap(v.getContext())) return;
                View root = v;
                final long key = Integer.toUnsignedLong(System.identityHashCode(root));
                if (nativeLibraryWasRecentlyHeld(key, android.os.SystemClock.uptimeMillis())) {
                    // The hold timer already opened the stock Library.
                    param.setResult(Boolean.TRUE);
                    return;
                }
                cancelPendingLibraryTap(root);
                cancelPendingLibraryHold(root);
                nativeLibraryHoldEnd(key);
                libraryLongPressAt = android.os.SystemClock.uptimeMillis();
                LogGate.log(TAG + ": Library long click -> stock Library");
                launchStockLibrary(root.getContext());
                param.setResult(Boolean.TRUE);
            }
        });
        LogGate.log(TAG + ": targeted Library click listener hook installed");
    } catch (Throwable t) {
        LogGate.log(TAG + ": targeted Library click listener hook failed: " + t);
    }
}

private static volatile long libraryLongPressAt;

private static boolean recentlyLibraryLongPressed() {
    long at = libraryLongPressAt;
    return at != 0 && android.os.SystemClock.uptimeMillis() - at < 700;
}

private static boolean isLibraryView(View view) {
    if (view == null) return false;
    int id = libraryIdFor(view.getContext());
    return id != 0 && view.getId() == id;
}

private static final class LibraryClickListener implements View.OnClickListener {
    final View.OnClickListener stock;
    LibraryClickListener(View.OnClickListener stock) { this.stock = stock; }
    @Override public void onClick(View view) {
        if (!Prefs.libraryRemap(view.getContext())) {
            if (stock != null) stock.onClick(view);
            return;
        }
        if (recentlyLibraryLongPressed()) return;
        handleLibraryTap(view, view, view.getContext(), stock);
    }
}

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
 * Install the touch observer on the actual dispatchTouchEvent implementation used by
 * the Library control. Hooking View.class alone misses subclasses that override
 * dispatchTouchEvent (notably custom SystemUX XR controls).
 *
 * The adapter observes platform events only; gesture decisions and time thresholds
 * remain in the Rust Library state machine.
 */
private static Class<?> libraryDispatchOwner(Class<?> viewClass) {
    synchronized (LIBRARY_DISPATCH_OWNERS) {
        if (LIBRARY_DISPATCH_OWNERS.containsKey(viewClass)) {
            return LIBRARY_DISPATCH_OWNERS.get(viewClass);
        }
        Class<?> owner = viewClass;
        while (owner != null && View.class.isAssignableFrom(owner)) {
            try {
                owner.getDeclaredMethod("dispatchTouchEvent", MotionEvent.class);
                break;
            } catch (NoSuchMethodException ignored) {
                owner = owner.getSuperclass();
            } catch (Throwable t) {
                LogGate.log(TAG + ": Library dispatch method lookup failed: " + t);
                owner = null;
                break;
            }
        }
        if (owner != null && !View.class.isAssignableFrom(owner)) owner = null;
        LIBRARY_DISPATCH_OWNERS.put(viewClass, owner);
        return owner;
    }
}

private static void hookLibraryTouchLifecycle(final View library) {
    if (library == null) return;
    if (!nativeCoreLoaded) {
        XposedBridge.log(TAG + ": LIBRARY_TOUCH_HOOK_SKIPPED reason=native-core-not-loaded");
        return;
    }
    Class<?> owner = libraryDispatchOwner(library.getClass());
    if (owner == null) {
        LogGate.log(TAG + ": Library dispatchTouchEvent implementation not found");
        return;
    }
    synchronized (LIBRARY_TOUCH_HOOKED_CLASSES) {
        if (!LIBRARY_TOUCH_HOOKED_CLASSES.add(owner)) return;
    }
    try {
        final Class<?> dispatchOwner = owner;
        Set<XC_MethodHook.Unhook> hooks = XposedBridge.hookAllMethods(
                dispatchOwner, "dispatchTouchEvent", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (!(param.thisObject instanceof View)
                        || param.args == null || param.args.length == 0
                        || !(param.args[0] instanceof MotionEvent)) return;
                View touched = (View) param.thisObject;
                if (!isLibraryView(touched)) return;
                handleLibraryTouchEvent(touched, (MotionEvent) param.args[0]);
            }
        });
        LogGate.log(TAG + ": Library touch adapter owner=" + dispatchOwner.getName()
                + " hooks=" + (hooks == null ? 0 : hooks.size()));
    } catch (Throwable t) {
        LIBRARY_TOUCH_HOOKED_CLASSES.remove(owner);
        LogGate.log(TAG + ": Library touch lifecycle hook failed: " + t);
    }
}

private static void handleLibraryTouchEvent(final View root, MotionEvent event) {
    if (root == null) return;
    final long key = Integer.toUnsignedLong(System.identityHashCode(root));
    switch (event.getActionMasked()) {
        case MotionEvent.ACTION_DOWN:
            nativeLibraryHoldBegin(key, android.os.SystemClock.uptimeMillis(),
                    event.getRawX(), event.getRawY());
            LIBRARY_TOUCH_SLOPS.put(root, nativeLibraryTouchSlop(
                    ViewConfiguration.get(root.getContext()).getScaledTouchSlop(),
                    root.getResources().getDisplayMetrics().density));
            if (pendingLibraryHold != null) LIBRARY_TAP_HANDLER.removeCallbacks(pendingLibraryHold);
            pendingLibraryHoldRoot = root;
            pendingLibraryHold = new Runnable() {
                @Override public void run() {
                    if (pendingLibraryHoldRoot != root || pendingLibraryHold != this) return;
                    pendingLibraryHold = null;
                    pendingLibraryHoldRoot = null;
                    if (nativeLibraryHoldExpired(key, android.os.SystemClock.uptimeMillis()) > 0) {
                        cancelPendingLibraryTap(root);
                        launchStockLibrary(root.getContext());
                    }
                }
            };
            LIBRARY_TAP_HANDLER.postDelayed(pendingLibraryHold, nativeLibraryHoldTimeoutMs());
            break;
        case MotionEvent.ACTION_MOVE:
            Float slop = LIBRARY_TOUCH_SLOPS.get(root);
            if (slop != null
                    && nativeLibraryHoldMove(key, event.getRawX(), event.getRawY(), slop) == 0) {
                cancelPendingLibraryHold(root);
            }
            break;
        case MotionEvent.ACTION_CANCEL:
            // XR dock targets can transfer the ray gesture between nested views. Treat
            // CANCEL as a possible hand-off: real ray movement is handled by ACTION_MOVE
            // with the deliberately generous slop, so CANCEL itself must not drop the
            // pending hold (it would abort opening a moment before the timeout).
            break;
        case MotionEvent.ACTION_UP:
            LIBRARY_TOUCH_SLOPS.remove(root);
            nativeLibraryHoldEnd(key);
            cancelPendingLibraryHold(root);
            break;
        default:
            break;
    }
}

private static void cancelPendingLibraryHold(View root) {
    if (pendingLibraryHold == null
            || (root != null && pendingLibraryHoldRoot != root)) return;
    LIBRARY_TAP_HANDLER.removeCallbacks(pendingLibraryHold);
    pendingLibraryHold = null;
    pendingLibraryHoldRoot = null;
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
        Intent intent = new Intent();
        intent.setComponent(new ComponentName(PKG_SYSTEMUX,
                "com.oculus.panelapp.library.LibraryActivity"));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        context.startActivity(intent);
        LogGate.log(TAG + ": stock Library launched");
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
