package com.lockwall.music;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

import android.app.WallpaperManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.util.DisplayMetrics;

/**
 * Everything that touches {@link WallpaperManager}: remembering the user's real lock
 * wallpaper, painting album art onto a wallpaper-sized canvas, and putting the original
 * back afterwards.
 *
 * Only the LOCK target is ever written, so the home-screen wallpaper is untouched.
 */
public final class WallpaperEngine {

    private static int sRestoreWarnings;

    private static final String BACKUP_IMG = "original_lock.dat";
    private static final String BACKUP_KIND = "original_lock.kind";
    static final String KIND_STREAM = "STREAM";
    static final String KIND_IMAGE = "IMAGE";
    static final String KIND_LIVE = "LIVE";
    static final String KIND_NONE = "NONE";

    /**
     * What we managed to capture of the wallpaper that is about to be replaced decides how it
     * can be put back, so the decision is isolated and unit tested:
     *
     *  - a live wallpaper can never be re-activated by an app (the user must re-pick it);
     *  - the wallpaper *file* is the best backup: exact bytes, no decode, no re-encode;
     *  - otherwise a rendered copy of the drawable, which is a PNG we re-submit;
     *  - and if even that is unreadable, the only option left is to clear our own wallpaper.
     */
    static String kindFor(boolean liveWallpaper, boolean gotFile, boolean gotDrawable) {
        if (liveWallpaper) {
            return KIND_LIVE;
        }
        if (gotFile) {
            return KIND_STREAM;
        }
        if (gotDrawable) {
            return KIND_IMAGE;
        }
        return KIND_NONE;
    }

    /** True when the saved backup can be handed straight back to the wallpaper service. */
    static boolean restoresByStream(String kind) {
        return KIND_STREAM.equals(kind) || KIND_IMAGE.equals(kind);
    }

    /**
     * The user may change the lock wallpaper themselves while a song is playing. Restoring our
     * saved copy then would wipe their choice, so compare the wallpaper id we recorded.
     * A negative id means the device does not report one: restore normally in that case.
     */
    static boolean shouldSkipRestore(int savedId, int currentId) {
        return savedId >= 0 && currentId >= 0 && savedId != currentId;
    }

    private static int currentWallpaperId(WallpaperManager wm) {
        try {
            return wm.getWallpaperId(WallpaperManager.FLAG_LOCK);
        } catch (Throwable t) {
            return -1;
        }
    }

    static final int MIN_W = 480;
    static final int MIN_H = 800;
    static final long MAX_PIXELS = 9000000L;

    private WallpaperEngine() {
    }

    /**
     * WallpaperManager.FLAG_LOCK (the separate lock-screen wallpaper slot) is API 24, as is
     * getWallpaperFile(int) which we use to remember the original, so Android 7.0 is the floor.
     */
    public static boolean supported() {
        return Build.VERSION.SDK_INT >= 24;
    }

    /** True when this device plus this app can actually write the lock-screen wallpaper slot. */
    public static boolean canSetWallpaper(Context c) {
        if (!supported()) {
            return false;
        }
        try {
            WallpaperManager wm = WallpaperManager.getInstance(c);
            return wm.isWallpaperSupported() && wm.isSetWallpaperAllowed();
        } catch (Throwable t) {
            return false;
        }
    }

    public static String describePermission(Context c) {
        if (!supported()) {
            return "needs Android 7.0 or newer";
        }
        try {
            WallpaperManager wm = WallpaperManager.getInstance(c);
            if (!wm.isWallpaperSupported()) {
                return "device has no wallpaper support";
            }
            if (!wm.isSetWallpaperAllowed()) {
                return "BLOCKED: OEM/lockscreen policy denies wallpaper writes";
            }
            if (wm.getWallpaperInfo() != null) {
                return "allowed, but a live wallpaper is active";
            }
            return "allowed";
        } catch (Throwable t) {
            return "unknown (" + t.getClass().getSimpleName() + ")";
        }
    }

    /** Replaces the lock-screen wallpaper with the artwork. True when the system accepted it. */
    public static synchronized boolean apply(Context c, Bitmap art, String title, String artist) {
        if (!supported() || art == null || art.getWidth() < 8 || art.getHeight() < 8) {
            return false;
        }
        Prefs prefs = Prefs.of(c);
        WallpaperManager wm = WallpaperManager.getInstance(c);
        int[] size = targetSize(c, wm);

        if (!hasBackup(c)) {
            rememberOriginal(c, wm, size);
        }

        Bitmap out = null;
        try {
            out = compose(art, size[0], size[1], prefs.getStyle(), prefs.getDarken());
            setLock(wm, out);
            String track = (title == null || title.isEmpty() ? "?" : title)
                    + (artist == null || artist.isEmpty() ? "" : " \u2014 " + artist);
            prefs.markApplied(trackKey(title, artist), track, currentWallpaperId(wm));
            Diary.log("lock wallpaper updated: " + track + " (" + size[0] + "x" + size[1] + ")");
            return true;
        } catch (IOException e) {
            Diary.log("could not set wallpaper: " + e.getMessage());
            return false;
        } catch (Throwable t) {
            Diary.log("could not set wallpaper: " + t);
            return false;
        } finally {
            if (out != null && !out.isRecycled()) {
                out.recycle();
            }
        }
    }

    /** Puts back whatever the user had before we touched the wallpaper. */
    public static synchronized boolean restore(Context c) {
        Prefs prefs = Prefs.of(c);
        if (!prefs.isApplied()) {
            return false;
        }
        WallpaperManager wm = WallpaperManager.getInstance(c);
        String kind = readKind(c);
        if (shouldSkipRestore(prefs.getAppliedWallpaperId(), currentWallpaperId(wm))) {
            Diary.log("you changed the lock wallpaper yourself - keeping your choice, not the backup");
            deleteBackup(c);
            prefs.markRestored();
            return false;
        }
        try {
            if (restoresByStream(kind)) {
                if (!writeBack(c, wm)) {
                    // Stay "applied" so a later tick retries, but do not fill the log every 9s.
                    if (sRestoreWarnings++ % 8 == 0) {
                        Diary.log("backup not readable yet, will keep trying");
                    }
                    return false;
                }
                Diary.log("original lock wallpaper restored (" + kind.toLowerCase() + ")");
            } else if (KIND_LIVE.equals(kind)) {
                Diary.log("your wallpaper is a live one: pick it again in Settings > Wallpaper");
            } else {
                clearLock(wm);
                Diary.log("nothing to restore, cleared our lock wallpaper instead");
            }
            deleteBackup(c);
            prefs.markRestored();
            return true;
        } catch (Throwable t) {
            Diary.log("restore failed: " + t);
            return false;
        }
    }

    static String trackKey(String title, String artist) {
        return (title == null ? "" : title) + "\u0001" + (artist == null ? "" : artist);
    }

    // ---------------------------------------------------------------- wallpaper writes

    /**
     * destHintAlwaysSizedForArtwork = true tells the system not to crop the picture for the
     * parallax effect, so what we compose is exactly what shows on the lock screen. Some
     * OEM builds reject that flag, hence the retry.
     */
    private static void setLock(WallpaperManager wm, Bitmap bmp) throws IOException {
        try {
            wm.setBitmap(bmp, null, true, WallpaperManager.FLAG_LOCK);
        } catch (IOException e) {
            wm.setBitmap(bmp, null, false, WallpaperManager.FLAG_LOCK);
        } catch (UnsupportedOperationException e) {
            wm.setBitmap(bmp, null, false, WallpaperManager.FLAG_LOCK);
        }
    }

    private static void clearLock(WallpaperManager wm) {
        try {
            wm.clear(WallpaperManager.FLAG_LOCK);
        } catch (Throwable t) {
            Diary.log("clear(FLAG_LOCK) not permitted: " + t.getClass().getSimpleName());
        }
    }

    // ---------------------------------------------------------------- backup of the original

    private static File backupFile(Context c) {
        return new File(c.getFilesDir(), BACKUP_IMG);
    }

    private static File kindFile(Context c) {
        return new File(c.getFilesDir(), BACKUP_KIND);
    }

    private static boolean hasBackup(Context c) {
        return kindFile(c).exists();
    }

    static boolean isOverridden(Context c) {
        return hasBackup(c);
    }

    private static String readKind(Context c) {
        File f = kindFile(c);
        if (!f.exists()) {
            return KIND_NONE;
        }
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            byte[] b = new byte[16];
            int n = in.read(b);
            return n <= 0 ? KIND_NONE : new String(b, 0, n, "UTF-8").trim();
        } catch (IOException e) {
            return KIND_NONE;
        } finally {
            close(in);
        }
    }

    private static void writeKind(Context c, String kind) {
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(kindFile(c));
            out.write(kind.getBytes("UTF-8"));
        } catch (IOException e) {
            Diary.log("could not write backup marker: " + e.getMessage());
        } finally {
            close(out);
        }
    }

    private static void deleteBackup(Context c) {
        backupFile(c).delete();
        kindFile(c).delete();
    }

    private static void close(java.io.Closeable c) {
        if (c != null) {
            try {
                c.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static void rememberOriginal(Context c, WallpaperManager wm, int[] size) {
        boolean gotFile = copyWallpaperFile(wm, backupFile(c));
        Drawable d = null;
        if (!gotFile) {
            try {
                // getDrawable(int) only exists from API 34; older releases can read the
                // system copy, which is the same picture unless the user picked a lock-only one.
                d = SDK_34_OR_NEWER ? wm.getDrawable(WallpaperManager.FLAG_LOCK) : wm.getDrawable();
            } catch (Throwable t) {
                Diary.log("cannot read the current wallpaper: " + t.getClass().getSimpleName());
            }
        }
        if (wm.getWallpaperInfo() != null) {
            // A live wallpaper cannot be re-activated by an app; the user has to re-pick it.
            writeKind(c, KIND_LIVE);
            backupFile(c).delete();
            return;
        }
        String kind = kindFor(false, gotFile, d != null);
        if (KIND_NONE.equals(kind)) {
            writeKind(c, KIND_NONE);
            Diary.log("no readable lock wallpaper to remember");
            return;
        }
        if (KIND_STREAM.equals(kind)) {
            writeKind(c, KIND_STREAM);
            Diary.log("kept an exact copy of the current lock wallpaper file");
            return;
        }
        Bitmap bmp = null;
        boolean recycle = false;
        FileOutputStream out = null;
        try {
            if (d instanceof BitmapDrawable && ((BitmapDrawable) d).getBitmap() != null) {
                bmp = ((BitmapDrawable) d).getBitmap();
            } else {
                int w = d.getIntrinsicWidth() > 0 ? d.getIntrinsicWidth() : size[0];
                int h = d.getIntrinsicHeight() > 0 ? d.getIntrinsicHeight() : size[1];
                bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                d.setBounds(0, 0, w, h);
                d.draw(new Canvas(bmp));
                recycle = true;
            }
            out = new FileOutputStream(backupFile(c));
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
            writeKind(c, kind);
            Diary.log("remembered the current lock wallpaper (" + bmp.getWidth() + "x" + bmp.getHeight() + ")");
        } catch (Throwable t) {
            Diary.log("could not save the original wallpaper: " + t);
            backupFile(c).delete();
            writeKind(c, KIND_NONE);
        } finally {
            close(out);
            if (recycle && bmp != null && !bmp.isRecycled()) {
                bmp.recycle();
            }
        }
    }

    private static final boolean SDK_34_OR_NEWER = Build.VERSION.SDK_INT >= 34;

    /**
     * Copies the wallpaper image the system keeps on disk. Best possible backup: byte-exact,
     * and it costs no bitmap allocation. Returns false on the many OEM builds that refuse it.
     */
    private static boolean copyWallpaperFile(WallpaperManager wm, File dest) {
        android.os.ParcelFileDescriptor pfd = null;
        FileInputStream in = null;
        FileOutputStream out = null;
        try {
            pfd = wm.getWallpaperFile(WallpaperManager.FLAG_LOCK);
            if (pfd == null) {
                return false;
            }
            in = new FileInputStream(pfd.getFileDescriptor());
            out = new FileOutputStream(dest);
            byte[] buf = new byte[16384];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                total += n;
            }
            out.flush();
            if (total > 128) {
                return true;
            }
            // A near-empty "wallpaper file" means the service handed us an unusable slot.
            dest.delete();
            return false;
        } catch (Throwable t) {
            dest.delete();
            return false;
        } finally {
            close(out);
            close(in);
            if (pfd != null) {
                try {
                    pfd.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** Hands the saved bytes back to the wallpaper service, falling back to a decode. */
    private static boolean writeBack(Context c, WallpaperManager wm) {
        File f = backupFile(c);
        if (!f.exists()) {
            return false;
        }
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            try {
                wm.setStream(in, null, true, WallpaperManager.FLAG_LOCK);
                return true;
            } catch (IOException e) {
                // Some builds reject the dest-hint variant; retry letting the system scale.
                close(in);
                in = new FileInputStream(f);
                wm.setStream(in, null, false, WallpaperManager.FLAG_LOCK);
                return true;
            }
        } catch (Throwable streamFailure) {
            try {
                Bitmap bmp = loadBackup(c, targetSize(c, wm)[1]);
                if (bmp == null) {
                    return false;
                }
                try {
                    setLock(wm, bmp);
                    return true;
                } finally {
                    bmp.recycle();
                }
            } catch (Throwable bitmapFailure) {
                Diary.log("could not write the backup back: " + bitmapFailure);
                return false;
            }
        } finally {
            close(in);
        }
    }

    private static Bitmap loadBackup(Context c, int maxDim) {
        File f = backupFile(c);
        if (!f.exists()) {
            return null;
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            BitmapFactory.decodeFileDescriptor(in.getFD(), null, bounds);
        } catch (Throwable t) {
            return null;
        } finally {
            close(in);
        }
        int sample = 1;
        int longest = Math.max(bounds.outWidth, bounds.outHeight);
        while (longest / sample > Math.max(1440, maxDim) * 2 && sample < 8) {
            sample *= 2;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inMutable = false;
        in = null;
        try {
            in = new FileInputStream(f);
            return BitmapFactory.decodeStream(in, null, opts);
        } catch (Throwable t) {
            return null;
        } finally {
            close(in);
        }
    }

    // ---------------------------------------------------------------- composing the picture

    /**
     * Size of the canvas we draw on. It must be at least the screen *and* at least what the
     * wallpaper service advertises through getDesiredMinimum*, otherwise the system throws
     * "Invalid bitmap dimensions" or crops the picture.
     */
    static int[] targetSize(Context c, WallpaperManager wm) {
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        int minW = 0;
        int minH = 0;
        try {
            minW = wm.getDesiredMinimumWidth();
            minH = wm.getDesiredMinimumHeight();
        } catch (Throwable ignored) {
        }
        return chooseSize(dm.widthPixels, dm.heightPixels, minW, minH);
    }

    /**
     * Pure (no Android objects) so it can be unit tested on a JVM: wallpaper canvas size for a
     * given screen and the wallpaper service minimums.
     *
     * Rules, in order of importance:
     *  - portrait: the short side becomes the width, no matter how the screen is rotated;
     *  - never smaller than what the system advertises, otherwise the write is rejected or the
     *    picture gets cropped/zoomed by the parallax logic;
     *  - a hard pixel ceiling so a tablet or foldable cannot make us allocate a 40 MB bitmap;
     *  - multiples of 16 keep the OEM croppers happy.
     */
    static int[] chooseSize(int screenW, int screenH, int minW, int minH) {
        int w = Math.max(1, Math.min(screenW, screenH));
        int h = Math.max(1, Math.max(screenW, screenH));
        if (minW > 0) {
            w = Math.max(w, minW);
        }
        if (minH > 0) {
            h = Math.max(h, minH);
        }
        w = Math.max(w, MIN_W);
        h = Math.max(h, MIN_H);
        long pixels = (long) w * (long) h;
        if (pixels > MAX_PIXELS) {
            double s = Math.sqrt((double) MAX_PIXELS / (double) pixels);
            int cw = round16(w * s);
            int ch = round16(h * s);
            // Shrink only as far as the system minimum allows: a bitmap below it can be
            // rejected outright, which matters more than saving memory.
            if (cw >= Math.max(1, minW) && ch >= Math.max(1, minH) && cw >= MIN_W && ch >= MIN_H) {
                w = cw;
                h = ch;
            }
        }
        return new int[] { Math.max(w, MIN_W), Math.max(h, MIN_H) };
    }

    private static int round16(double v) {
        int i = (int) Math.ceil(v / 16.0) * 16;
        return i < 16 ? 16 : i;
    }

    static Bitmap compose(Bitmap art, int W, int H, int style, int darkenPct) {
        Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);

        if (style == Prefs.STYLE_COVER) {
            canvas.drawBitmap(coverCrop(art, W, H), 0, 0, paint);
        } else if (style == Prefs.STYLE_FIT) {
            canvas.drawColor(Color.BLACK);
            Bitmap fit = scaleInto(art, (int) (W * 0.92f), (int) (H * 0.60f));
            canvas.drawBitmap(fit, (W - fit.getWidth()) / 2f, (H - fit.getHeight()) / 2f, paint);
            fit.recycle();
        } else {
            // Blurred backdrop: cover-crop tiny, blur while tiny (fast), scale back up.
            int tw = Math.max(12, W / 8);
            int th = Math.max(12, H / 8);
            Bitmap small = coverCrop(art, tw, th);
            Bitmap blurred = Blur.of(small, Math.max(1, Math.min(tw, th) / 6), 3);
            small.recycle();
            Bitmap bg = Bitmap.createScaledBitmap(blurred, W, H, true);
            blurred.recycle();
            canvas.drawBitmap(bg, 0, 0, paint);
            bg.recycle();

            float cardW = W * 0.74f;
            float cardH = H * 0.40f;
            Bitmap card = scaleInto(art, (int) cardW, (int) cardH);
            float left = (W - card.getWidth()) / 2f;
            float top = H * 0.42f - card.getHeight() / 2f;
            float radius = Math.max(6f, W * 0.035f);
            drawShadow(canvas, left, top, card.getWidth(), card.getHeight(), radius);
            drawRounded(canvas, card, left, top, radius, paint);
            card.recycle();
        }

        int pct = Math.max(0, Math.min(60, darkenPct));
        if (pct > 0) {
            int a = (int) (255f * pct / 100f);
            canvas.drawColor(Color.argb(a, 0, 0, 0));
        }
        // Extra shading top and bottom so the clock and the notifications stay readable.
        Paint grad = new Paint();
        grad.setShader(new LinearGradient(0, 0, 0, H * 0.34f,
                Color.argb(150, 0, 0, 0), Color.argb(0, 0, 0, 0), Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, W, H * 0.34f, grad);
        grad.setShader(new LinearGradient(0, H * 0.72f, 0, H,
                Color.argb(0, 0, 0, 0), Color.argb(120, 0, 0, 0), Shader.TileMode.CLAMP));
        canvas.drawRect(0, H * 0.72f, W, H, grad);
        return out;
    }

    private static void drawShadow(Canvas canvas, float l, float t, float w, float h, float r) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.FILL);
        for (int i = 3; i >= 1; i--) {
            p.setColor(Color.argb(28, 0, 0, 0));
            canvas.drawRoundRect(new RectF(l - i * 6f, t - i * 6f + 8, l + w + i * 6f,
                    t + h + i * 6f + 8), r + i * 6f, r + i * 6f, p);
        }
    }

    private static void drawRounded(Canvas canvas, Bitmap bmp, float l, float t, float r, Paint paint) {
        int save = canvas.save();
        Path clip = new Path();
        clip.addRoundRect(new RectF(l, t, l + bmp.getWidth(), t + bmp.getHeight()), r, r,
                Path.Direction.CW);
        canvas.clipPath(clip);
        canvas.drawBitmap(bmp, l, t, paint);
        canvas.restoreToCount(save);
    }

    /** Scale + center crop so the result fills W x H exactly. */
    static Bitmap coverCrop(Bitmap src, int W, int H) {
        float s = Math.max((float) W / src.getWidth(), (float) H / src.getHeight());
        int sw = Math.max(1, Math.round(src.getWidth() * s));
        int sh = Math.max(1, Math.round(src.getHeight() * s));
        Bitmap scaled = Bitmap.createScaledBitmap(src, sw, sh, true);
        Matrix m = new Matrix();
        m.postTranslate((W - sw) / 2f, (H - sh) / 2f);
        Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawColor(Color.BLACK);
        c.drawBitmap(scaled, m, new Paint(Paint.FILTER_BITMAP_FLAG));
        if (scaled != src && !scaled.isRecycled()) {
            scaled.recycle();
        }
        return out;
    }

    /** Scale to fit inside maxW x maxH, keeping the aspect ratio. */
    static Bitmap scaleInto(Bitmap src, int maxW, int maxH) {
        float s = Math.min(1f, Math.min((float) maxW / src.getWidth(), (float) maxH / src.getHeight()));
        int w = Math.max(1, Math.round(src.getWidth() * s));
        int h = Math.max(1, Math.round(src.getHeight() * s));
        if (w == src.getWidth() && h == src.getHeight()) {
            return src.copy(Bitmap.Config.ARGB_8888, false);
        }
        return Bitmap.createScaledBitmap(src, w, h, true);
    }
}
