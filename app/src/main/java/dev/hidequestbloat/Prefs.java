package dev.hidequestbloat;

import android.content.Context;
import android.database.ContentObserver;
import android.net.Uri;
import android.provider.Settings;

/**
 * Cached read of Settings.System options inside the hooked Quest processes.
 * A layout pass can ask for them many times per second. SettingsProvider change notifications
 * invalidate the process-local snapshot, avoiding time-based polling.
 */
final class Prefs {
    // Android-side cache. Initializers mirror the Rust defaults in settings.rs and are
    // used only until the first successful snapshot; Rust remains the source of truth.
    private static volatile boolean hideProfile = true;
    private static volatile boolean hideCallBar = true;
    private static volatile boolean libraryRemap = true;
    private static volatile boolean batteryPercent = true;
    private static volatile boolean hideBatteryIcon = false;
    private static volatile boolean hideNotifications = false;
    private static volatile boolean hideNotificationBadge = true;
    private static volatile boolean hidePassthrough = true;
    private static volatile boolean transparentDestinationCard = true;
    private static volatile int dockInset = 10;
    private static volatile int dockPinLimit = 8;
    private static volatile int dockLayoutMode = 1;
    private static volatile int dockLengthExtra = 0;
    private static volatile boolean showLauncherInDock = false;
    private static volatile boolean vrShellAnimationEnabled = true;
    private static volatile boolean vrShellSnowflakesDisabled = false;
    private static volatile boolean vrShellTopCloudsDisabled = true;
    private static volatile boolean vrShellWindDisabled = true;
    private static volatile int vrShellPathwayColor = 0;
    private static volatile boolean vrShellSphericalWipeEnabled = true;
    private static volatile int vrShellSphericalWipeColor = 0x000000;
    private static volatile boolean vrShellSphericalWipeDisabled = true;
    private static volatile boolean guardianRoomscaleColorEnabled = false;
    private static volatile int guardianRoomscaleColor = 0x00F50010;
    private static volatile boolean guardianStationaryColorEnabled = false;
    private static volatile int guardianStationaryColor = 0x00F50010;
    private static volatile boolean diagnosticLogs = false;
    private static volatile boolean cacheValid;
    private static volatile boolean fallbackLogged;
    private static volatile boolean observerAttempted;
    private static volatile boolean observerAvailable;
    private static final ContentObserver SETTINGS_OBSERVER = new ContentObserver(null) {
        @Override public void onChange(boolean selfChange, Uri uri) {
            synchronized (Prefs.class) {
                cacheValid = false;
            }
            LogGate.onSettingsChanged();
        }
    };

    private Prefs() {}

    static void invalidate() {
        synchronized (Prefs.class) {
            cacheValid = false;
        }
    }

    static boolean hideProfile(Context c) {
        refresh(c);
        return hideProfile;
    }

    static boolean hideCallBar(Context c) {
        refresh(c);
        return hideCallBar;
    }

    static boolean libraryRemap(Context c) {
        refresh(c);
        return libraryRemap;
    }

    static int dockInset(Context c) {
        refresh(c);
        return dockInset;
    }

    static int dockPinLimit(Context c) {
        refresh(c);
        return dockPinLimit;
    }

    static int dockLayoutMode(Context c) {
        refresh(c);
        return dockLayoutMode;
    }

    static int dockLengthExtra(Context c) {
        refresh(c);
        return dockLengthExtra;
    }

    static boolean batteryPercent(Context c) {
        refresh(c);
        return batteryPercent;
    }

    static boolean hideBatteryIcon(Context c) {
        refresh(c);
        return hideBatteryIcon;
    }

    static boolean hideNotifications(Context c) {
        refresh(c);
        return hideNotifications;
    }

    static boolean hideNotificationBadge(Context c) {
        refresh(c);
        return hideNotificationBadge;
    }

    static boolean hidePassthrough(Context c) {
        refresh(c);
        return hidePassthrough;
    }

    static boolean transparentDestinationCard(Context c) {
        refresh(c);
        return transparentDestinationCard;
    }

    static boolean vrShellAnimationEnabled(Context c) {
        if (c == null) return false;
        refresh(c);
        return vrShellAnimationEnabled;
    }

    static boolean vrShellSnowflakesDisabled(Context c) {
        if (c == null) return false;
        refresh(c);
        return vrShellSnowflakesDisabled;
    }

    static boolean vrShellTopCloudsDisabled(Context c) {
        if (c == null) return false;
        refresh(c);
        return vrShellTopCloudsDisabled;
    }

    static boolean vrShellWindDisabled(Context c) {
        if (c == null) return false;
        refresh(c);
        return vrShellWindDisabled;
    }

    /** Whether Lightning Launcher stays visible in the dock (off by default). */
    static boolean showLauncherInDock(Context c) {
        refresh(c);
        return showLauncherInDock;
    }

    /** Transition colour as 0xRRGGBB; normalized in the Rust settings snapshot. */
    static int vrShellPathwayColor(Context c) {
        if (c == null) return vrShellPathwayColor;
        refresh(c);
        return vrShellPathwayColor;
    }

    static boolean vrShellSphericalWipeEnabled(Context c) {
        if (c == null) return false;
        refresh(c);
        return vrShellSphericalWipeEnabled;
    }

    /** 0xRRGGBB launch-pulse colour; the switch above decides whether it is applied. */
    static int vrShellSphericalWipeColor(Context c) {
        if (c == null) return vrShellSphericalWipeColor;
        refresh(c);
        return vrShellSphericalWipeColor;
    }

    static boolean vrShellSphericalWipeDisabled(Context c) {
        if (c == null) return false;
        refresh(c);
        return vrShellSphericalWipeDisabled;
    }

    static boolean guardianRoomscaleColorEnabled(Context c) {
        if (c == null) return false;
        refresh(c);
        return guardianRoomscaleColorEnabled;
    }

    static int guardianRoomscaleColor(Context c) {
        if (c == null) return guardianRoomscaleColor;
        refresh(c);
        return guardianRoomscaleColor;
    }

    static boolean guardianStationaryColorEnabled(Context c) {
        if (c == null) return false;
        refresh(c);
        return guardianStationaryColorEnabled;
    }

    static int guardianStationaryColor(Context c) {
        if (c == null) return guardianStationaryColor;
        refresh(c);
        return guardianStationaryColor;
    }


    static boolean diagnosticLogs(Context c) {
        refresh(c);
        return diagnosticLogs;
    }

    /** Stored language is a string; Rust owns validation and normalization of ru/en. */
    static String readLanguage(Context c) {
        if (c == null) return null;
        try {
            String value = Settings.System.getString(c.getContentResolver(), Keys.APP_LANGUAGE);
            if (value == null) {
                value = Settings.System.getString(c.getContentResolver(), "questalpha_app_language");
            }
            return value;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static void registerObserver(Context context) {
        if (context == null || observerAttempted) return;
        synchronized (Prefs.class) {
            if (observerAttempted) return;
            observerAttempted = true;
            Context app = context.getApplicationContext();
            if (app == null) app = context;
            try {
                app.getContentResolver().registerContentObserver(
                        Settings.System.CONTENT_URI, true, SETTINGS_OBSERVER);
                observerAvailable = true;
            } catch (Throwable error) {
                observerAvailable = false;
                de.robv.android.xposed.XposedBridge.log(
                        "HideQuestBloat: Settings.System observer unavailable; "
                                + "settings refresh depends on explicit hook updates or process restart: " + error);
            }
        }
    }

    private static synchronized void refresh(Context c) {
        if (c == null) return;
        registerObserver(c);
        if (observerAvailable && cacheValid) return;

        // Android owns Settings.System access. Rust owns defaults, flag semantics,
        // colour validation and numeric bounds in one snapshot call.
        int[] raw = {
                readRaw(c, Keys.HIDE_PROFILE),
                readRaw(c, Keys.HIDE_CALLBAR),
                readRaw(c, Keys.LIBRARY_REMAP),
                readRaw(c, Keys.BATTERY_PERCENT),
                readRaw(c, Keys.HIDE_BATTERY_ICON),
                readRaw(c, Keys.HIDE_NOTIFICATIONS),
                readRaw(c, Keys.HIDE_NOTIFICATION_BADGE),
                readRaw(c, Keys.HIDE_PASSTHROUGH),
                readRaw(c, Keys.TRANSPARENT_DESTINATION_CARD),
                readRaw(c, Keys.DOCK_INSET),
                readRaw(c, Keys.DOCK_PIN_LIMIT),
                readRaw(c, Keys.DOCK_LAYOUT_MODE),
                readRaw(c, Keys.DOCK_LENGTH),
                readRaw(c, Keys.SHOW_LAUNCHER_IN_DOCK),
                readRaw(c, Keys.VRSHELL_ANIMATION_ENABLED),
                readRaw(c, Keys.VRSHELL_SNOWFLAKES_DISABLED),
                readRaw(c, Keys.VRSHELL_TOP_CLOUDS_DISABLED),
                readRaw(c, Keys.VRSHELL_WIND_DISABLED),
                readRaw(c, Keys.VRSHELL_PATHWAY_COLOR),
                readRaw(c, Keys.DIAGNOSTIC_LOGS),
                readRaw(c, Keys.VRSHELL_SPHERICAL_WIPE_ENABLED),
                readRaw(c, Keys.VRSHELL_SPHERICAL_WIPE_COLOR),
                readRaw(c, Keys.VRSHELL_SPHERICAL_WIPE_DISABLED),
                readRaw(c, Keys.GUARDIAN_ROOMSCALE_COLOR_ENABLED),
                readRaw(c, Keys.GUARDIAN_ROOMSCALE_COLOR),
                readRaw(c, Keys.GUARDIAN_STATIONARY_COLOR_ENABLED),
                readRaw(c, Keys.GUARDIAN_STATIONARY_COLOR)
        };
        final int[] values;
        try {
            values = NativeSettings.nativeNormalizeSettings(raw);
        } catch (Throwable error) {
            if (!fallbackLogged) {
                fallbackLogged = true;
                de.robv.android.xposed.XposedBridge.log(
                        "HideQuestBloat: Rust settings snapshot failed; using built-in defaults: " + error);
            }
            cacheValid = observerAvailable;
            return;
        }
        if (values == null || values.length != 27) {
            if (!fallbackLogged) {
                fallbackLogged = true;
                de.robv.android.xposed.XposedBridge.log(
                        "HideQuestBloat: Rust settings snapshot returned an invalid result; "
                                + "using built-in defaults");
            }
            cacheValid = observerAvailable;
            return;
        }

        hideProfile = values[0] == 1;
        hideCallBar = values[1] == 1;
        libraryRemap = values[2] == 1;
        batteryPercent = values[3] == 1;
        hideBatteryIcon = values[4] == 1;
        hideNotifications = values[5] == 1;
        hideNotificationBadge = values[6] == 1;
        hidePassthrough = values[7] == 1;
        transparentDestinationCard = values[8] == 1;
        dockInset = values[9];
        dockPinLimit = values[10];
        dockLayoutMode = values[11];
        dockLengthExtra = values[12];
        showLauncherInDock = values[13] == 1;
        vrShellAnimationEnabled = values[14] == 1;
        vrShellSnowflakesDisabled = values[15] == 1;
        vrShellTopCloudsDisabled = values[16] == 1;
        vrShellWindDisabled = values[17] == 1;
        vrShellPathwayColor = values[18];
        diagnosticLogs = values[19] == 1;
        vrShellSphericalWipeEnabled = values[20] == 1;
        vrShellSphericalWipeColor = values[21];
        vrShellSphericalWipeDisabled = values[22] == 1;
        guardianRoomscaleColorEnabled = values[23] == 1;
        guardianRoomscaleColor = values[24];
        guardianStationaryColorEnabled = values[25] == 1;
        guardianStationaryColor = values[26];
        fallbackLogged = false;
        cacheValid = true;
    }

    static int read(Context c, String key) {
        return read(c, key, 0);
    }

    static int read(Context c, String key, int def) {
        int index = settingIndex(key);
        if (index >= 0) {
            refresh(c);
            return normalizedSetting(index);
        }
        int value = readRaw(c, key);
        return value == Integer.MIN_VALUE ? def : value;
    }

    private static int normalizedSetting(int index) {
        switch (index) {
            case 0: return hideProfile ? 1 : 0;
            case 1: return hideCallBar ? 1 : 0;
            case 2: return libraryRemap ? 1 : 0;
            case 3: return batteryPercent ? 1 : 0;
            case 4: return hideBatteryIcon ? 1 : 0;
            case 5: return hideNotifications ? 1 : 0;
            case 6: return hideNotificationBadge ? 1 : 0;
            case 7: return hidePassthrough ? 1 : 0;
            case 8: return transparentDestinationCard ? 1 : 0;
            case 9: return dockInset;
            case 10: return dockPinLimit;
            case 11: return dockLayoutMode;
            case 12: return dockLengthExtra;
            case 13: return showLauncherInDock ? 1 : 0;
            case 14: return vrShellAnimationEnabled ? 1 : 0;
            case 15: return vrShellSnowflakesDisabled ? 1 : 0;
            case 16: return vrShellTopCloudsDisabled ? 1 : 0;
            case 17: return vrShellWindDisabled ? 1 : 0;
            case 18: return vrShellPathwayColor;
            case 19: return diagnosticLogs ? 1 : 0;
            case 20: return vrShellSphericalWipeEnabled ? 1 : 0;
            case 21: return vrShellSphericalWipeColor;
            case 22: return vrShellSphericalWipeDisabled ? 1 : 0;
            case 23: return guardianRoomscaleColorEnabled ? 1 : 0;
            case 24: return guardianRoomscaleColor;
            case 25: return guardianStationaryColorEnabled ? 1 : 0;
            case 26: return guardianStationaryColor;
            default: return 0;
        }
    }

    private static int settingIndex(String key) {
        if (Keys.HIDE_PROFILE.equals(key)) return 0;
        if (Keys.HIDE_CALLBAR.equals(key)) return 1;
        if (Keys.LIBRARY_REMAP.equals(key)) return 2;
        if (Keys.BATTERY_PERCENT.equals(key)) return 3;
        if (Keys.HIDE_BATTERY_ICON.equals(key)) return 4;
        if (Keys.HIDE_NOTIFICATIONS.equals(key)) return 5;
        if (Keys.HIDE_NOTIFICATION_BADGE.equals(key)) return 6;
        if (Keys.HIDE_PASSTHROUGH.equals(key)) return 7;
        if (Keys.TRANSPARENT_DESTINATION_CARD.equals(key)) return 8;
        if (Keys.DOCK_INSET.equals(key)) return 9;
        if (Keys.DOCK_PIN_LIMIT.equals(key)) return 10;
        if (Keys.DOCK_LAYOUT_MODE.equals(key)) return 11;
        if (Keys.DOCK_LENGTH.equals(key)) return 12;
        if (Keys.SHOW_LAUNCHER_IN_DOCK.equals(key)) return 13;
        if (Keys.VRSHELL_ANIMATION_ENABLED.equals(key)) return 14;
        if (Keys.VRSHELL_SNOWFLAKES_DISABLED.equals(key)) return 15;
        if (Keys.VRSHELL_TOP_CLOUDS_DISABLED.equals(key)) return 16;
        if (Keys.VRSHELL_WIND_DISABLED.equals(key)) return 17;
        if (Keys.VRSHELL_PATHWAY_COLOR.equals(key)) return 18;
        if (Keys.DIAGNOSTIC_LOGS.equals(key)) return 19;
        if (Keys.VRSHELL_SPHERICAL_WIPE_ENABLED.equals(key)) return 20;
        if (Keys.VRSHELL_SPHERICAL_WIPE_COLOR.equals(key)) return 21;
        if (Keys.VRSHELL_SPHERICAL_WIPE_DISABLED.equals(key)) return 22;
        if (Keys.GUARDIAN_ROOMSCALE_COLOR_ENABLED.equals(key)) return 23;
        if (Keys.GUARDIAN_ROOMSCALE_COLOR.equals(key)) return 24;
        if (Keys.GUARDIAN_STATIONARY_COLOR_ENABLED.equals(key)) return 25;
        if (Keys.GUARDIAN_STATIONARY_COLOR.equals(key)) return 26;
        return -1;
    }

    private static int readRaw(Context c, String key) {
        if (c == null || key == null) return Integer.MIN_VALUE;
        try {
            String value = Settings.System.getString(c.getContentResolver(), key);
            if (value == null && key.startsWith("hqb_")) {
                value = Settings.System.getString(c.getContentResolver(),
                        "questalpha_" + key.substring(4));
            }
            return value == null ? Integer.MIN_VALUE : Integer.parseInt(value);
        } catch (Throwable ignored) {
            return Integer.MIN_VALUE;
        }
    }
}


/** Central switch for module diagnostics with a durable per-target-process log. */
final class LogGate {
    private static volatile android.content.Context appContext;
    private static volatile boolean enabled = false;
    private static java.io.File logFile;
    private static final long MAX_LOG_BYTES = 256L * 1024L;

    private LogGate() {}

    static synchronized void setContext(android.content.Context context) {
        if (context == null) return;
        android.content.Context app = context.getApplicationContext();
        appContext = app == null ? context : app;
        Prefs.registerObserver(appContext);
        enabled = Prefs.diagnosticLogs(appContext);
        try {
            logFile = new java.io.File(context.getFilesDir(), "hidequestbloat-pathway.log");
            if (logFile.exists() && logFile.length() > MAX_LOG_BYTES) {
                java.io.File old = new java.io.File(logFile.getParentFile(),
                        "hidequestbloat-pathway.log.1");
                if (old.exists()) old.delete();
                logFile.renameTo(old);
            }
            log("LOGGER_READY enabled=" + enabled + " file=" + logFile.getAbsolutePath());
        } catch (Throwable ignored) {
            // Diagnostics must never interfere with System UX hooks.
        }
    }

    static void onSettingsChanged() {
        android.content.Context context = appContext;
        enabled = context != null && Prefs.diagnosticLogs(context);
        VrshellPathway.updateLogging(enabled);
        GuardianBoundaryColors.onSettingsChanged(context);
    }

    static void log(String message) {
        try {
            if (!enabled) return;
            String line = java.text.DateFormat.getDateTimeInstance().format(new java.util.Date())
                    + " HideQuestBloat: " + message + System.lineSeparator();
            synchronized (LogGate.class) {
                android.content.Context context = appContext;
                if (logFile == null && context != null) {
                    logFile = new java.io.File(context.getFilesDir(), "hidequestbloat-pathway.log");
                }
                if (logFile != null) {
                    if (logFile.length() > MAX_LOG_BYTES) {
                        java.io.File old = new java.io.File(logFile.getParentFile(),
                                "hidequestbloat-pathway.log.1");
                        if (old.exists()) old.delete();
                        logFile.renameTo(old);
                    }
                    try (java.io.FileOutputStream out = new java.io.FileOutputStream(logFile, true)) {
                        out.write(line.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                }
            }
            de.robv.android.xposed.XposedBridge.log("HideQuestBloat: " + message);
        } catch (Throwable ignored) {
            // Diagnostics must never interfere with System UX hooks.
        }
    }
}
