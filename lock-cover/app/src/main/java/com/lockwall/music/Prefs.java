package com.lockwall.music;

import android.content.Context;
import android.content.SharedPreferences;

/** Tiny wrapper over SharedPreferences so every class reads the same settings. */
public final class Prefs {

    public static final int STYLE_BLUR = 0;
    public static final int STYLE_COVER = 1;
    public static final int STYLE_FIT = 2;

    private static final String FILE = "lockcover";

    private static final String K_ENABLED = "enabled";
    private static final String K_STYLE = "style";
    private static final String K_DARKEN = "darken";
    private static final String K_RESTORE_ON_PAUSE = "restore_on_pause";
    private static final String K_APPLIED = "applied";
    private static final String K_APPLIED_KEY = "applied_key";
    private static final String K_LAST_TRACK = "last_track";
    private static final String K_APPLIED_ID = "applied_wallpaper_id";

    private final SharedPreferences p;

    private Prefs(Context c) {
        p = c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static Prefs of(Context c) {
        return new Prefs(c);
    }

    public boolean isEnabled() {
        return p.getBoolean(K_ENABLED, true);
    }

    public void setEnabled(boolean v) {
        p.edit().putBoolean(K_ENABLED, v).apply();
    }

    public int getStyle() {
        return p.getInt(K_STYLE, STYLE_BLUR);
    }

    public void setStyle(int v) {
        p.edit().putInt(K_STYLE, v).apply();
    }

    /** 0..60 -> percent of black overlay added for lock-screen text legibility. */
    public int getDarken() {
        return p.getInt(K_DARKEN, 20);
    }

    public void setDarken(int v) {
        p.edit().putInt(K_DARKEN, v).apply();
    }

    public boolean restoreOnPause() {
        return p.getBoolean(K_RESTORE_ON_PAUSE, true);
    }

    public void setRestoreOnPause(boolean v) {
        p.edit().putBoolean(K_RESTORE_ON_PAUSE, v).apply();
    }

    public boolean isApplied() {
        return p.getBoolean(K_APPLIED, false);
    }

    public String getAppliedKey() {
        return p.getString(K_APPLIED_KEY, null);
    }

    public String getLastTrack() {
        return p.getString(K_LAST_TRACK, null);
    }

    /**
     * WallpaperManager.getWallpaperId(FLAG_LOCK) right after we set ours. If it differs later,
     * the user changed the lock wallpaper by hand and must not be overwritten. -1 = unknown.
     */
    public int getAppliedWallpaperId() {
        return p.getInt(K_APPLIED_ID, -1);
    }

    /** Written only after a successful wallpaper change. */
    public void markApplied(String key, String track, int wallpaperId) {
        p.edit().putBoolean(K_APPLIED, true).putString(K_APPLIED_KEY, key)
                .putString(K_LAST_TRACK, track).putInt(K_APPLIED_ID, wallpaperId).apply();
    }

    /** Keeps the saved original wallpaper but forces the art to be repainted (style/darken change). */
    public void invalidateAppliedKey() {
        p.edit().remove(K_APPLIED_KEY).apply();
    }

    public void markRestored() {
        p.edit().putBoolean(K_APPLIED, false).remove(K_APPLIED_KEY).remove(K_APPLIED_ID).apply();
    }
}
