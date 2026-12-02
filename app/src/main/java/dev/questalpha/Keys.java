package dev.questalpha;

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

    private Keys() {}
}
