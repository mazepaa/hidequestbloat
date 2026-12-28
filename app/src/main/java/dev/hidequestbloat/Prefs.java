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


    private static volatile boolean hideProfile = false;
    private static volatile boolean hideCallBar = false;
    private static volatile boolean libraryRemap = true;
    private static volatile boolean batteryPercent = false;
    private static volatile boolean hideBatteryIcon = false;
    private static volatile boolean hideNotifications = false;
    private static volatile boolean hideNotificationBadge = false;
    private static volatile boolean hidePassthrough = false;
    private static volatile boolean transparentDestinationCard = true;
    private static volatile int dockInset = 10;
    private static volatile int dockPinLimit = 10;
    private static volatile int dockRecentLimit = 5;
    private static volatile int dockLayoutMode;
    private static volatile int dockLengthExtra;
    private static volatile boolean showLauncherInDock;
    private static volatile boolean cacheValid;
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

    static int dockRecentLimit(Context c) {
        refresh(c);
        return dockRecentLimit;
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
        return c != null && read(c, Keys.VRSHELL_ANIMATION_ENABLED, 1) == 1;
    }

    static boolean vrShellSnowflakesDisabled(Context c) {
        return c != null && read(c, Keys.VRSHELL_SNOWFLAKES_DISABLED, 0) == 1;
    }

    static boolean vrShellTopCloudsDisabled(Context c) {
        return c != null && read(c, Keys.VRSHELL_TOP_CLOUDS_DISABLED, 1) == 1;
    }

    static boolean vrShellWindDisabled(Context c) {
        return c != null && read(c, Keys.VRSHELL_WIND_DISABLED, 1) == 1;
    }

    /** Whether Lightning Launcher stays visible in the dock (off by default). */
    static boolean showLauncherInDock(Context c) {
        refresh(c);
        return showLauncherInDock;
    }

    /** Transition colour as 0xRRGGBB; defaults to graphite. */
    static int vrShellPathwayColor(Context c) {
        if (c == null) return DEFAULT_PATHWAY_COLOR;
        final int value = read(c, Keys.VRSHELL_PATHWAY_COLOR, DEFAULT_PATHWAY_COLOR);
        return value >= 0 && value <= 0xFFFFFF ? value : DEFAULT_PATHWAY_COLOR;
    }

    static final int DEFAULT_PATHWAY_COLOR = 0x121214;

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
                                + "preference snapshot caching disabled: " + error);
            }
        }
    }

    private static synchronized void refresh(Context c) {
        if (c == null) return;
        registerObserver(c);
        if (observerAvailable && cacheValid) return;
        // User-selected defaults: hide the selected dock items.
        hideProfile = read(c, Keys.HIDE_PROFILE, 1) == 1;
        hideCallBar = read(c, Keys.HIDE_CALLBAR, 1) == 1;
        // Default is on: the remap is the point of this build.
        libraryRemap = read(c, Keys.LIBRARY_REMAP, 1) == 1;
        batteryPercent = read(c, Keys.BATTERY_PERCENT, 1) == 1;
        hideBatteryIcon = read(c, Keys.HIDE_BATTERY_ICON) == 1;
        hideNotifications = read(c, Keys.HIDE_NOTIFICATIONS) == 1;
        hideNotificationBadge = read(c, Keys.HIDE_NOTIFICATION_BADGE, 1) == 1;
        hidePassthrough = read(c, Keys.HIDE_PASSTHROUGH, 1) == 1;
        // Default on to preserve the transparent pause-card appearance of 1.3.13.
        transparentDestinationCard = read(c, Keys.TRANSPARENT_DESTINATION_CARD, 1) == 1;
        int inset = read(c, Keys.DOCK_INSET, 10);
        dockInset = Math.max(0, Math.min(40, inset));
        dockPinLimit = read(c, Keys.DOCK_PIN_LIMIT, 10);
        dockRecentLimit = Math.max(3, Math.min(5, read(c, Keys.DOCK_RECENT_LIMIT, 5)));
        int layoutMode = read(c, Keys.DOCK_LAYOUT_MODE, 0);
        dockLayoutMode = layoutMode == 1 ? 1 : 0;
        dockLengthExtra = read(c, Keys.DOCK_LENGTH, 0);
        showLauncherInDock = read(c, Keys.SHOW_LAUNCHER_IN_DOCK, 0) == 1;
        cacheValid = observerAvailable;
    }

    static int read(Context c, String key) {
        return read(c, key, 0);
    }

    static int read(Context c, String key, int def) {
        try {
            String value = Settings.System.getString(c.getContentResolver(), key);
            if (value == null && key != null && key.startsWith("hqb_")) {
                value = Settings.System.getString(c.getContentResolver(),
                        "questalpha_" + key.substring(4));
            }
            return value == null ? def : Integer.parseInt(value);
        } catch (Throwable t) {
            return def;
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
        enabled = Prefs.read(appContext, Keys.DIAGNOSTIC_LOGS) == 1;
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
        enabled = context != null && Prefs.read(context, Keys.DIAGNOSTIC_LOGS) == 1;
        VrshellPathway.updateLogging(enabled);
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
