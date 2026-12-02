package dev.hidequestbloat;

/** Settings.System keys shared by the settings screen and the hooks. */
public final class Keys {
    /** Hide the profile / avatar button in the System UX dock bar (1 = on). */
    public static final String HIDE_PROFILE = "questalpha_hide_profile";
    /** Hide the call bar while keeping the per-window controls (1 = on). */
    public static final String HIDE_CALLBAR = "questalpha_hide_callbar";
    /** Dump the systemux / vrshell view id tree to the log (1 = on). */
    public static final String DEBUG_VIEWS = "questalpha_debug_views";
    /** Library button: tap opens Lightning Launcher, long press opens the stock library (1 = on). */
    public static final String LIBRARY_REMAP = "questalpha_library_remap";
    /** Show the battery percentage in the dock status pill (1 = on). */
    public static final String BATTERY_PERCENT = "questalpha_battery_percent";
    /** Hide the battery icon; only meaningful together with the percentage (1 = on). */
    public static final String HIDE_BATTERY_ICON = "questalpha_hide_battery_icon";
    /** Hide the dock's notifications button (1 = on). */
    public static final String HIDE_NOTIFICATIONS = "questalpha_hide_notifications";
    /** Hide the dock's passthrough button (1 = on). */
    public static final String HIDE_PASSTHROUGH = "questalpha_hide_passthrough";
    /** Maximum number of pinned dock apps (5–12, default 8). */
    public static final String DOCK_PIN_LIMIT = "questalpha_dock_pin_limit";
    /** Hide the unread-count badge on the dock notifications button (1 = on). */
    public static final String HIDE_NOTIFICATION_BADGE = "questalpha_hide_notification_badge";
    /** Left inset of the clock pill, dp; hidden tuning value (default 10). */
    public static final String DOCK_INSET = "questalpha_dock_inset";

    private Keys() {}
}
