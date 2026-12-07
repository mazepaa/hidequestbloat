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
    /** Maximum number of pinned dock apps (5–8, default 8). */
    public static final String DOCK_PIN_LIMIT = "questalpha_dock_pin_limit";
    /** Hide the unread-count badge on the dock notifications button (1 = on). */
    public static final String HIDE_NOTIFICATION_BADGE = "questalpha_hide_notification_badge";
    /** Make the pause destination card surface and image overlay transparent (default on). */
    public static final String TRANSPARENT_DESTINATION_CARD = "questalpha_transparent_destination_card";
    /** Enable the VrShell Transition FBCLAY replacement (on by default). */
    public static final String VRSHELL_PATHWAY_ENABLED = "questalpha_vrshell_pathway_enabled";
    /** Hide only the white sky dome in the exit transition (1 = hide). */
    public static final String VRSHELL_EXIT_SKY_ENABLED = "questalpha_vrshell_exit_sky_enabled";
    /** Replace the two VrShell pathway fisheye textures (1 = on). */
    public static final String HOME_SKY_EFFECTS_ENABLED = "questalpha_home_sky_effects_enabled";
    /** Hide the wind-ribbon group in the VrShell transition scene (1 = hide). */
    public static final String VRSHELL_WIND_ENABLED = "questalpha_vrshell_wind_enabled";
    /** Hide snowflake particles in the VrShell transition scene (1 = hide). */
    public static final String VRSHELL_SNOW_ENABLED = "questalpha_vrshell_snow_enabled";
    /** Hide the inner and outer pulse meshes in the VrShell transition scene (1 = hide). */
    public static final String VRSHELL_PULSE_ENABLED = "questalpha_vrshell_pulse_enabled";
    /** Transition colour as a packed 0xRRGGBB integer (default black). */
    public static final String VRSHELL_PATHWAY_COLOR = "questalpha_vrshell_pathway_color";
    /** Enable verbose LSPosed diagnostic logging (default off). */
    public static final String DIAGNOSTIC_LOGS = "questalpha_diagnostic_logs";
    /** Left inset of the clock pill, dp; hidden tuning value (default 10). */
    public static final String DOCK_INSET = "questalpha_dock_inset";

    private Keys() {}
}
