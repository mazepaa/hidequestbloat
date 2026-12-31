package dev.hidequestbloat;

/** Settings.System keys shared by the settings screen and the hooks. */
public final class Keys {
    /** Hide the profile / avatar button in the System UX dock bar (1 = on). */
    public static final String HIDE_PROFILE = "hqb_hide_profile";
    /** Hide the dock call banner while leaving per-window controls untouched (1 = on). */
    public static final String HIDE_CALLBAR = "hqb_hide_callbar";
    /** Library button: tap opens Lightning Launcher, long press opens the stock library (1 = on). */
    public static final String LIBRARY_REMAP = "hqb_library_remap";
    /** Show the battery percentage in the dock status pill (1 = on). */
    public static final String BATTERY_PERCENT = "hqb_battery_percent";
    /** Hide the battery icon; only meaningful together with the percentage (1 = on). */
    public static final String HIDE_BATTERY_ICON = "hqb_hide_battery_icon";
    /** Hide the dock's notifications button (1 = on). */
    public static final String HIDE_NOTIFICATIONS = "hqb_hide_notifications";
    /** Hide the dock's passthrough button (1 = on). */
    public static final String HIDE_PASSTHROUGH = "hqb_hide_passthrough";
    /** Maximum number of pinned dock apps (3–10, default 10). */
    public static final String DOCK_PIN_LIMIT = "hqb_dock_pin_limit";
    /** Maximum recent apps shown in the expanded dock (3–5, default 3). */
    public static final String DOCK_RECENT_LIMIT = "hqb_dock_recent_limit";
    /** Dock layout: 0 = vanilla stock order, 1 = expanded with five recent apps and Library last. */
    public static final String DOCK_LAYOUT_MODE = "hqb_dock_layout_mode";
    /** Manual Dock length adjustment in pixels (−200…+200, 0 = Auto; 25 px steps). */
    public static final String DOCK_LENGTH = "hqb_dock_length";
    /** Hide the unread-count badge on the dock notifications button (1 = on). */
    public static final String HIDE_NOTIFICATION_BADGE = "hqb_hide_notification_badge";
    /** Make the pause destination card surface and image overlay transparent (default on). */
    public static final String TRANSPARENT_DESTINATION_CARD = "hqb_transparent_destination_card";
    /** Apply the selected custom colour to the transition floor (1 = on). */
    public static final String VRSHELL_ANIMATION_ENABLED = "hqb_vrshell_animation_enabled";
    /** Hide the two snowflake particle groups in the transition (1 = on). */
    public static final String VRSHELL_SNOWFLAKES_DISABLED = "hqb_vrshell_snowflakes_disabled";
    /** Hide the two upper cloud-effect groups in the transition (1 = on). */
    public static final String VRSHELL_TOP_CLOUDS_DISABLED = "hqb_vrshell_top_clouds_disabled";
    /** Hide the side wind streams in the transition (1 = on). */
    public static final String VRSHELL_WIND_DISABLED = "hqb_vrshell_wind_disabled";
    /** Keep Lightning Launcher in the dock's recently-used list (1 = show it). */
    public static final String SHOW_LAUNCHER_IN_DOCK = "hqb_show_launcher_in_dock";
    /** Transition colour as a packed 0xRRGGBB integer (default graphite). */
    public static final String VRSHELL_PATHWAY_COLOR = "hqb_vrshell_pathway_color";
    /** Apply the selected colour to the circular launch-pulse glow (default on). */
    public static final String VRSHELL_SPHERICAL_WIPE_ENABLED = "hqb_vrshell_spherical_wipe_enabled";
    /** Launch-pulse glow colour as a packed 0xRRGGBB integer (default black). */
    public static final String VRSHELL_SPHERICAL_WIPE_COLOR = "hqb_vrshell_spherical_wipe_color";
    /** Hide the circular launch-pulse glow entirely (default on). */
    public static final String VRSHELL_SPHERICAL_WIPE_DISABLED = "hqb_vrshell_spherical_wipe_disabled";
    /** Apply a custom colour to the roomscale Guardian boundary (1 = on, default on). */
    public static final String GUARDIAN_ROOMSCALE_COLOR_ENABLED = "hqb_guardian_roomscale_color_enabled";
    /** Roomscale Guardian boundary colour as a packed 0xRRGGBB integer (default white). */
    public static final String GUARDIAN_ROOMSCALE_COLOR = "hqb_guardian_roomscale_color";
    /** Apply a custom colour to the stationary Guardian boundary (1 = on, default on). */
    public static final String GUARDIAN_STATIONARY_COLOR_ENABLED = "hqb_guardian_stationary_color_enabled";
    /** Stationary Guardian boundary colour as a packed 0xRRGGBB integer (default white). */
    public static final String GUARDIAN_STATIONARY_COLOR = "hqb_guardian_stationary_color";
    /** Enable verbose LSPosed diagnostic logging (default off). */
    public static final String DIAGNOSTIC_LOGS = "hqb_diagnostic_logs";
    /** Language shared with the SystemUX process (ru or en). */
    public static final String APP_LANGUAGE = "hqb_app_language";
    /** Left inset of the clock pill, dp; hidden tuning value (default 10). */
    public static final String DOCK_INSET = "hqb_dock_inset";
    /** Boot count in which SystemUX installed the dock hooks (liveness marker, not a setting). */
    public static final String MODULE_ACTIVE_BOOT = "hqb_module_active_boot";

    private Keys() {}
}
