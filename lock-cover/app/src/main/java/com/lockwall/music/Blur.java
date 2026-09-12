package com.lockwall.music;

import android.graphics.Bitmap;

/**
 * Separable box blur (3 passes ~= gaussian), run at a very small resolution: the result is
 * scaled up to full screen size afterwards, so the blockiness disappears. No Renderscript /
 * RenderEffect dependency, so it behaves the same on every API level and OEM skin.
 *
 * The pixel math lives in {@link #applyInPlace} as plain int[] work so it can be unit tested
 * on a JVM without a device (see tools/selftest.sh).
 */
public final class Blur {

    private Blur() {
    }

    public static Bitmap of(Bitmap src, int radius, int passes) {
        final int w = src.getWidth();
        final int h = src.getHeight();
        if (w <= 1 || h <= 1) {
            return src;
        }
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        applyInPlace(px, w, h, radius, passes);
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    }

    /** Returns the blur radius actually used for a given channel count (clamped to the image). */
    public static int effectiveRadius(int radius, int width, int height) {
        int r = Math.max(1, radius);
        int limit = Math.max(1, Math.min(width, height) / 2);
        return Math.min(r, limit);
    }

    /**
     * Blur ARGB_8888 pixels in place. Alpha is blurred like a colour channel, which is what
     * we want: fully transparent margins should fade, not leave a hard box.
     */
    public static void applyInPlace(int[] px, int w, int h, int radius, int passes) {
        if (w <= 1 || h <= 1) {
            return;
        }
        int r = effectiveRadius(radius, w, h);
        for (int i = 0; i < Math.max(1, passes); i++) {
            horizontal(px, w, h, r);
            vertical(px, w, h, r);
        }
    }

    private static void horizontal(int[] px, int w, int h, int r) {
        int[] line = new int[w];
        int div = r + r + 1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            long a = 0, rr = 0, gg = 0, bb = 0;
            for (int i = -r; i <= r; i++) {
                int c = px[row + clamp(i, w)];
                a += (c >>> 24);
                rr += (c >> 16) & 255;
                gg += (c >> 8) & 255;
                bb += c & 255;
            }
            for (int x = 0; x < w; x++) {
                line[x] = pack(a / div, rr / div, gg / div, bb / div);
                int add = px[row + clamp(x + r + 1, w)];
                int sub = px[row + clamp(x - r, w)];
                a += (add >>> 24) - (sub >>> 24);
                rr += ((add >> 16) & 255) - ((sub >> 16) & 255);
                gg += ((add >> 8) & 255) - ((sub >> 8) & 255);
                bb += (add & 255) - (sub & 255);
            }
            System.arraycopy(line, 0, px, row, w);
        }
    }

    private static void vertical(int[] px, int w, int h, int r) {
        int[] line = new int[h];
        int div = r + r + 1;
        for (int x = 0; x < w; x++) {
            long a = 0, rr = 0, gg = 0, bb = 0;
            for (int i = -r; i <= r; i++) {
                int c = px[clamp(i, h) * w + x];
                a += (c >>> 24);
                rr += (c >> 16) & 255;
                gg += (c >> 8) & 255;
                bb += c & 255;
            }
            for (int y = 0; y < h; y++) {
                line[y] = pack(a / div, rr / div, gg / div, bb / div);
                int add = px[clamp(y + r + 1, h) * w + x];
                int sub = px[clamp(y - r, h) * w + x];
                a += (add >>> 24) - (sub >>> 24);
                rr += ((add >> 16) & 255) - ((sub >> 16) & 255);
                gg += ((add >> 8) & 255) - ((sub >> 8) & 255);
                bb += (add & 255) - (sub & 255);
            }
            for (int y = 0; y < h; y++) {
                px[y * w + x] = line[y];
            }
        }
    }

    private static int pack(long a, long r, long g, long b) {
        return (clampByte(a) << 24) | (clampByte(r) << 16) | (clampByte(g) << 8) | clampByte(b);
    }

    private static int clampByte(long v) {
        int i = (int) v;
        return i < 0 ? 0 : (i > 255 ? 255 : i);
    }

    /** Clamp an index so the edges are extended instead of wrapping or going transparent. */
    private static int clamp(int v, int max) {
        return v < 0 ? 0 : (v >= max ? max - 1 : v);
    }
}
