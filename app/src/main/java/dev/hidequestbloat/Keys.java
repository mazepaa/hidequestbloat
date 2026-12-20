package dev.hidequestbloat;

/** Settings.System keys shared by the settings screen and the hooks. */
public final class Keys {
    /** Hide the profile / avatar button in the System UX dock bar (1 = on). */
    public static final String HIDE_PROFILE = "questalpha_hide_profile";
    /** Hide the dock call banner while leaving per-window controls untouched (1 = on). */
    public static final String HIDE_CALLBAR = "questalpha_hide_callbar";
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
    /** Maximum number of pinned dock apps (3–10, default 10). */
    public static final String DOCK_PIN_LIMIT = "questalpha_dock_pin_limit";
    /** Maximum number of recent (dynamic) dock apps (3–5, default 5). */
    public static final String DOCK_RECENT_LIMIT = "questalpha_dock_recent_limit";
    /** Manual extra length of the Dock bar in pixels (−300…+600, 0 = automatic only). */
    public static final String DOCK_LENGTH = "questalpha_dock_length";
    /** Hide the unread-count badge on the dock notifications button (1 = on). */
    public static final String HIDE_NOTIFICATION_BADGE = "questalpha_hide_notification_badge";
    /** Make the pause destination card surface and image overlay transparent (default on). */
    public static final String TRANSPARENT_DESTINATION_CARD = "questalpha_transparent_destination_card";
    /** Apply the selected custom colour to the transition floor (1 = on). */
    public static final String VRSHELL_ANIMATION_ENABLED = "questalpha_vrshell_animation_enabled";
    /** Hide the two snowflake particle groups in the transition (1 = on). */
    public static final String VRSHELL_SNOWFLAKES_DISABLED = "questalpha_vrshell_snowflakes_disabled";
    /** Hide the two upper cloud-effect groups in the transition (1 = on). */
    public static final String VRSHELL_TOP_CLOUDS_DISABLED = "questalpha_vrshell_top_clouds_disabled";
    /** Hide the side wind streams in the transition (1 = on). */
    public static final String VRSHELL_WIND_DISABLED = "questalpha_vrshell_wind_disabled";
    /** Keep Lightning Launcher in the dock's recently-used list (1 = show it). */
    public static final String SHOW_LAUNCHER_IN_DOCK = "questalpha_show_launcher_in_dock";
    /** Transition colour as a packed 0xRRGGBB integer (default graphite). */
    public static final String VRSHELL_PATHWAY_COLOR = "questalpha_vrshell_pathway_color";
    /** Enable verbose LSPosed diagnostic logging (default off). */
    public static final String DIAGNOSTIC_LOGS = "questalpha_diagnostic_logs";
    /** Language shared with the SystemUX process (ru or en). */
    public static final String APP_LANGUAGE = "questalpha_app_language";
    /** Left inset of the clock pill, dp; hidden tuning value (default 10). */
    public static final String DOCK_INSET = "questalpha_dock_inset";

    private Keys() {}
}
