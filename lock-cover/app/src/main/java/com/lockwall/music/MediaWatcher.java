package com.lockwall.music;

import java.io.InputStream;
import java.util.List;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Message;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

/**
 * Watches the active media sessions and keeps the lock-screen wallpaper in sync.
 *
 * Why through a NotificationListenerService: it is the only way a normal (non-rooted)
 * app can enumerate other apps' MediaSessions, which is where Spotify / YouTube Music /
 * Poweramp / etc. publish title, artist and album art. That same permission is what lets
 * us notice playback start and stop.
 */
public final class MediaWatcher {

    private static final int MSG_SCAN = 1;

    /** Short delay after an event, so we read metadata once the player has settled. */
    private static final long DEBOUNCE_MS = 450;
    /** While music plays we poll the playback state, because MediaController has no state callback. */
    private static final long TICK_PLAYING_MS = 1500;
    /** Cheap keep-alive while a session exists but is paused/stopped. */
    private static final long TICK_IDLE_MS = 9000;

    private static MediaWatcher sActive;

    private final Context ctx;
    private final ComponentName listenerComponent;
    private MediaSessionManager sessions;
    private NotificationListenerService nls;

    private HandlerThread thread;
    private Handler handler;
    private MediaSessionManager.OnActiveSessionsChangedListener sessionsChanged;

    private long tickDelay = -1;
    private String missingArtKey;

    public static MediaWatcher active() {
        return sActive;
    }

    public MediaWatcher(Context context) {
        ctx = context.getApplicationContext();
        listenerComponent = new ComponentName(ctx, MusicListenerService.class);
    }

    // ---------------------------------------------------------------- lifecycle

    public void attach(NotificationListenerService service) {
        nls = service;
        sessions = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
        if (thread == null) {
            thread = new HandlerThread("lockcover-watch");
            thread.start();
            handler = new Handler(thread.getLooper()) {
                @Override
                public void handleMessage(Message m) {
                    if (m.what == MSG_SCAN) {
                        tickDelay = -1;
                        safeScan("poll");
                    }
                }
            };
        }
        try {
            sessionsChanged = new MediaSessionManager.OnActiveSessionsChangedListener() {
                @Override
                public void onActiveSessionsChanged(List<MediaController> controllers) {
                    scheduleScan("media sessions changed", DEBOUNCE_MS);
                }
            };
            sessions.addOnActiveSessionsChangedListener(sessionsChanged, listenerComponent, handler);
        } catch (Throwable t) {
            Diary.log("session listener unavailable: " + t.getClass().getSimpleName());
        }
        Diary.log("watcher connected");
        scheduleScan("connect", 200);
    }

    public void detach() {
        try {
            if (sessions != null && sessionsChanged != null) {
                sessions.removeOnActiveSessionsChangedListener(sessionsChanged);
            }
        } catch (Throwable ignored) {
        }
        sessionsChanged = null;
        if (thread != null) {
            thread.quit();
            thread = null;
            handler = null;
        }
        nls = null;
        if (sActive == this) {
            sActive = null;
        }
    }

    public void onConnected(NotificationListenerService service) {
        sActive = this;
        attach(service);
    }

    /** Called by the service for every posted/removed notification that may be media related. */
    public void onNotificationEvent(String pkg, boolean posted) {
        scheduleScan((posted ? "notification posted by " : "notification removed from ") + pkg,
                DEBOUNCE_MS);
    }

    /** Used by the settings screen after the user flips an option. */
    public void settingsChanged() {
        Prefs.of(ctx).invalidateAppliedKey();
        missingArtKey = null;
        scheduleScan("settings changed", 120);
    }

    public void requestScan() {
        scheduleScan("manual", 50);
    }

    private void scheduleScan(String reason, long delay) {
        if (handler == null) {
            return;
        }
        handler.removeMessages(MSG_SCAN);
        Message m = Message.obtain(handler, MSG_SCAN);
        m.obj = reason;
        handler.sendMessageDelayed(m, delay);
    }

    private void setTick(long delay) {
        if (handler == null || delay == tickDelay) {
            return;
        }
        tickDelay = delay;
        handler.removeMessages(MSG_SCAN);
        if (delay > 0) {
            handler.sendMessageDelayed(Message.obtain(handler, MSG_SCAN, "tick"), delay);
        }
    }

    private void safeScan(String reason) {
        try {
            scan(reason);
        } catch (Throwable t) {
            Diary.log("scan error: " + t);
            setTick(TICK_PLAYING_MS);
        }
    }

    // ---------------------------------------------------------------- the actual logic

    @SuppressWarnings("unchecked")
    private void scan(String reason) {
        Prefs prefs = Prefs.of(ctx);

        if (!WallpaperEngine.supported()) {
            Diary.log("Android " + android.os.Build.VERSION.SDK_INT + " cannot set a lock-only wallpaper");
            setTick(0);
            return;
        }
        if (!prefs.isEnabled()) {
            if (prefs.isApplied()) {
                WallpaperEngine.restore(ctx);
                Diary.log("app disabled - wallpaper restored");
            }
            setTick(0);
            return;
        }
        if (nls == null || sessions == null) {
            setTick(0);
            return;
        }

        List<MediaController> list = null;
        try {
            list = sessions.getActiveSessions(listenerComponent);
        } catch (SecurityException e) {
            Diary.log("waiting for notification access");
            setTick(0);
            return;
        } catch (Throwable t) {
            Diary.log("getActiveSessions failed: " + t.getClass().getSimpleName());
            setTick(TICK_IDLE_MS);
            return;
        }
        if (list == null) {
            list = java.util.Collections.EMPTY_LIST;
        }

        MediaController playing = null;
        MediaController withArt = null;
        for (int i = 0; i < list.size(); i++) {
            MediaController c = list.get(i);
            int state = stateOf(c);
            if (withArt == null && c.getMetadata() != null) {
                withArt = c;
            }
            if (isActiveState(state)) {
                if (playing == null || state == PlaybackState.STATE_PLAYING) {
                    playing = c;
                }
            }
        }
        MediaController target = playing != null ? playing : withArt;

        if (target == null) {
            // No media session at all (music app closed / crash / notification cleared).
            if (prefs.isApplied()) {
                if (WallpaperEngine.restore(ctx)) {
                    Diary.log("no media session - original wallpaper restored");
                }
            }
            setTick(0);
            return;
        }

        int state = stateOf(target);
        boolean active = isActiveState(state);
        MediaMetadata md = target.getMetadata();
        String title = text(md, MediaMetadata.METADATA_KEY_TITLE);
        String artist = text(md, MediaMetadata.METADATA_KEY_ARTIST);

        if (!active) {
            // Paused (or buffering after a stop): decide whether the art stays up.
            if (!prefs.restoreOnPause()) {
                setTick(TICK_IDLE_MS);
                return;
            }
            if (prefs.isApplied()) {
                if (WallpaperEngine.restore(ctx)) {
                    Diary.log("playback paused/stopped - original wallpaper restored");
                }
            }
            setTick(TICK_IDLE_MS);
            return;
        }

        String key = WallpaperEngine.trackKey(title, artist);
        if (key.equals(prefs.getAppliedKey())) {
            setTick(TICK_PLAYING_MS);
            return;
        }

        Bitmap art = artwork(target);
        if (art == null) {
            if (!key.equals(missingArtKey)) {
                missingArtKey = key;
                Diary.log("no artwork exposed for \"" + title + "\" - will keep trying");
            }
            setTick(TICK_PLAYING_MS);
            return;
        }
        missingArtKey = null;
        try {
            WallpaperEngine.apply(ctx, art, title, artist);
        } finally {
            if (!art.isRecycled()) {
                art.recycle();
            }
        }
        setTick(TICK_PLAYING_MS);
    }

    private static int stateOf(MediaController c) {
        try {
            PlaybackState st = c.getPlaybackState();
            return st == null ? PlaybackState.STATE_NONE : st.getState();
        } catch (Throwable t) {
            return PlaybackState.STATE_NONE;
        }
    }

    /** package-private + pure so the "playing vs not playing" rule is unit testable */
    static boolean isActiveState(int state) {
        return state == PlaybackState.STATE_PLAYING
                || state == PlaybackState.STATE_BUFFERING
                || state == PlaybackState.STATE_CONNECTING
                || state == PlaybackState.STATE_SKIPPING_TO_NEXT
                || state == PlaybackState.STATE_SKIPPING_TO_PREVIOUS
                || state == PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM
                || state == PlaybackState.STATE_FAST_FORWARDING
                || state == PlaybackState.STATE_REWINDING;
    }

    private static String text(MediaMetadata md, String key) {
        if (md == null) {
            return null;
        }
        try {
            String s = md.getString(key);
            if (!TextUtils.isEmpty(s)) {
                return s;
            }
            MediaDescription d = md.getDescription();
            if (d != null) {
                if (MediaMetadata.METADATA_KEY_TITLE.equals(key) && d.getTitle() != null) {
                    return d.getTitle().toString();
                }
                if (MediaMetadata.METADATA_KEY_ARTIST.equals(key) && d.getSubtitle() != null) {
                    return d.getSubtitle().toString();
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** Artwork, best source first: session metadata, then the media notification, then a URI. */
    private Bitmap artwork(MediaController c) {
        Bitmap b = null;
        try {
            MediaMetadata md = c.getMetadata();
            if (md != null) {
                b = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                if (b == null) {
                    b = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
                }
                if (b == null) {
                    b = md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
                }
                if (b == null && md.getDescription() != null) {
                    b = md.getDescription().getIconBitmap();
                }
                if (b == null) {
                    b = fromUri(md.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI));
                }
                if (b == null) {
                    b = fromUri(md.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI));
                }
            }
        } catch (Throwable ignored) {
        }
        if (usable(b)) {
            return b;
        }
        b = fromNotification(c.getPackageName());
        return usable(b) ? b : null;
    }

    private Bitmap fromNotification(String pkg) {
        if (nls == null || TextUtils.isEmpty(pkg)) {
            return null;
        }
        Bitmap best = null;
        try {
            StatusBarNotification[] notifs = nls.getActiveNotifications();
            if (notifs == null) {
                return null;
            }
            for (int i = 0; i < notifs.length && best == null; i++) {
                StatusBarNotification sbn = notifs[i];
                if (sbn == null || !pkg.equals(sbn.getPackageName())) {
                    continue;
                }
                Notification n = sbn.getNotification();
                Bundle ex = n == null ? null : n.extras;
                if (ex == null) {
                    continue;
                }
                best = bitmapFrom(ex, Notification.EXTRA_LARGE_ICON, pkg);
                if (best == null) {
                    best = bitmapFrom(ex, Notification.EXTRA_PICTURE, pkg);
                }
                if (best == null) {
                    best = bitmapFrom(ex, "android.headline.bigIcon", pkg);
                }
            }
        } catch (Throwable ignored) {
        }
        return best;
    }

    private Bitmap bitmapFrom(Bundle ex, String key, String pkg) {
        try {
            Object o = ex.getParcelable(key);
            if (o instanceof Bitmap) {
                return (Bitmap) o;
            }
            if (o instanceof Integer) {
                int id = (Integer) o;
                if (id > 0) {
                    Context other = ctx.createPackageContext(pkg, Context.CONTEXT_IGNORE_SECURITY);
                    Drawable d = other.getResources().getDrawable(id);
                    int w = Math.max(64, d.getIntrinsicWidth());
                    int h = Math.max(64, d.getIntrinsicHeight());
                    Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    d.setBounds(0, 0, w, h);
                    d.draw(new Canvas(bmp));
                    return bmp;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private Bitmap fromUri(String s) {
        if (TextUtils.isEmpty(s)) {
            return null;
        }
        try {
            Uri uri = Uri.parse(s);
            InputStream in = ctx.getContentResolver().openInputStream(uri);
            if (in == null) {
                return null;
            }
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                return BitmapFactory.decodeStream(in, null, o);
            } finally {
                in.close();
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean usable(Bitmap b) {
        return b != null && !b.isRecycled() && b.getWidth() >= 48 && b.getHeight() >= 48;
    }
}
