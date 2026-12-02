package dev.hidequestbloat;

import android.content.Context;
import android.provider.Settings;

/**
 * Cached read of the three Settings.System flags inside the hooked Quest processes.
 * A layout pass can ask for them many times per second, so the values live for 300 ms.
 */
final class Prefs {

    private static final long TTL_MS = 300;

    private static volatile boolean hideProfile = false;
    private static volatile boolean hideCallBar = false;
    private static volatile boolean debugViews = false;
    private static volatile boolean libraryRemap = true;
    private static volatile int dockInset = 10;
    private static volatile long readAt = 0;

    private Prefs() {}

    static boolean hideProfile(Context c) {
        refresh(c);
        return hideProfile;
    }

    static boolean hideCallBar(Context c) {
        refresh(c);
        return hideCallBar;
    }

    static boolean debugViews(Context c) {
        refresh(c);
        return debugViews;
    }

    static boolean libraryRemap(Context c) {
        refresh(c);
        return libraryRemap;
    }

    static int dockInset(Context c) {
        refresh(c);
        return dockInset;
    }

    private static void refresh(Context c) {
        long now = android.os.SystemClock.uptimeMillis();
        long last = readAt;
        if (last != 0 && now - last < TTL_MS) return;
        if (c == null) return;
        readAt = now;
        hideProfile = read(c, Keys.HIDE_PROFILE) == 1;
        hideCallBar = read(c, Keys.HIDE_CALLBAR) == 1;
        debugViews = read(c, Keys.DEBUG_VIEWS) == 1;
        // Default is on: the remap is the point of this build.
        libraryRemap = read(c, Keys.LIBRARY_REMAP, 1) == 1;
        int inset = read(c, Keys.DOCK_INSET, 10);
        dockInset = Math.max(0, Math.min(40, inset));
    }

    static int read(Context c, String key) {
        return read(c, key, 0);
    }

    static int read(Context c, String key, int def) {
        try {
            return Settings.System.getInt(c.getContentResolver(), key, def);
        } catch (Throwable t) {
            return def;
        }
    }
}
