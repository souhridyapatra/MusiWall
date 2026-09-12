package com.lockwall.music;

import android.media.session.PlaybackState;

/**
 * Plain-JVM unit tests for the parts of the app that are pure arithmetic: the
 * playing/not-playing rule, the wallpaper canvas size, the track identity used to decide
 * whether to repaint, and the blur kernel. Run with tools/selftest.sh.
 *
 * These live in the app's package on purpose: they call the package-private statics, so what
 * is tested is exactly the code the APK runs.
 */
public class SelfTest {

    private static int checks = 0;
    private static int failures = 0;
    private static final StringBuilder OUT = new StringBuilder();

    public static final class Result {
        public final int checks;
        public final int failures;
        public final String report;

        Result(int checks, int failures, String report) {
            this.checks = checks;
            this.failures = failures;
            this.report = report;
        }
    }

    public static void main(String[] args) {
        Result r = runAll();
        System.out.println();
        if (r.failures == 0) {
            System.out.println("SelfTest: " + r.checks + " checks passed");
        } else {
            System.out.println("SelfTest: " + r.failures + " of " + r.checks + " checks FAILED");
            System.exit(1);
        }
    }

    /** Runs every check and returns the tally instead of exiting, so a test runner can use it. */
    public static Result runAll() {
        OUT.setLength(0);
        checks = 0;
        failures = 0;
        playbackRule();
        canvasSize();
        trackIdentity();
        backupDecision();
        blurKernel();
        return new Result(checks, failures, OUT.toString());
    }

    // ------------------------------------------------------------------ the core rule
    private static void playbackRule() {
        System.out.println("playback state -> does the album art stay up?");
        // "music is playing" must be true for anything the user perceives as playing...
        checkTrue("PLAYING counts as playing", MediaWatcher.isActiveState(PlaybackState.STATE_PLAYING));
        checkTrue("BUFFERING counts as playing (no flicker on network stalls)",
                MediaWatcher.isActiveState(PlaybackState.STATE_BUFFERING));
        checkTrue("CONNECTING counts as playing", MediaWatcher.isActiveState(PlaybackState.STATE_CONNECTING));
        checkTrue("skipping forward counts as playing",
                MediaWatcher.isActiveState(PlaybackState.STATE_SKIPPING_TO_NEXT));
        checkTrue("rewinding counts as playing", MediaWatcher.isActiveState(PlaybackState.STATE_REWINDING));
        // ...and false for everything else, which is what triggers the restore.
        checkFalse("PAUSED is not playing", MediaWatcher.isActiveState(PlaybackState.STATE_PAUSED));
        checkFalse("STOPPED is not playing", MediaWatcher.isActiveState(PlaybackState.STATE_STOPPED));
        checkFalse("NONE is not playing", MediaWatcher.isActiveState(PlaybackState.STATE_NONE));
        checkFalse("ERROR is not playing", MediaWatcher.isActiveState(PlaybackState.STATE_ERROR));
        // The numeric values are the framework's; if they ever move, this fails loudly.
        checkEq("state numbers are the framework ones", 3, PlaybackState.STATE_PLAYING);
        checkEq("state numbers are the framework ones", 2, PlaybackState.STATE_PAUSED);
        checkEq("state numbers are the framework ones", 1, PlaybackState.STATE_STOPPED);
    }

    // ------------------------------------------------------------------ canvas size
    private static void canvasSize() {
        System.out.println("wallpaper canvas size");
        int[] s;

        s = WallpaperEngine.chooseSize(1080, 2400, 0, 0);
        checkEq("phone portrait width", 1080, s[0]);
        checkEq("phone portrait height", 2400, s[1]);

        s = WallpaperEngine.chooseSize(2400, 1080, 0, 0);
        checkEq("landscape screen is still portrait", 1080, s[0]);
        checkEq("landscape screen is still portrait", 2400, s[1]);

        // The wallpaper service rejects (or crops) anything below its minimums.
        s = WallpaperEngine.chooseSize(1080, 2400, 1440, 3120);
        checkTrue("honours system minimum width", s[0] >= 1440);
        checkTrue("honours system minimum height", s[1] >= 3120);

        s = WallpaperEngine.chooseSize(100, 200, 0, 0);
        checkTrue("never below the floor", s[0] >= WallpaperEngine.MIN_W && s[1] >= WallpaperEngine.MIN_H);

        // A giant display must not make us allocate a 40 MB bitmap.
        s = WallpaperEngine.chooseSize(4096, 8192, 0, 0);
        long px = (long) s[0] * s[1];
        checkTrue("capped for memory (" + s[0] + "x" + s[1] + ")",
                px <= (long) (WallpaperEngine.MAX_PIXELS * 1.10));
        checkEq("width stays a multiple of 16", 0, s[0] % 16);
        checkEq("height stays a multiple of 16", 0, s[1] % 16);

        // ...but the system minimum outranks our cap, otherwise the write gets refused.
        s = WallpaperEngine.chooseSize(4000, 8000, 3900, 7800);
        checkTrue("system minimum outranks the memory cap", s[0] >= 3900 && s[1] >= 7800);

        // Weird OEM report of zero minimums must not produce a zero-sized canvas.
        s = WallpaperEngine.chooseSize(1080, 2400, 0, 0);
        checkTrue("no zero dimensions", s[0] > 0 && s[1] > 0);
    }

    // ------------------------------------------------------------------ repaint decision
    private static void trackIdentity() {
        System.out.println("track identity (only repaint when the song really changed)");
        checkEq("same title+artist -> same key", WallpaperEngine.trackKey("Song", "Artist"),
                WallpaperEngine.trackKey("Song", "Artist"));
        checkFalse("different title -> different key",
                WallpaperEngine.trackKey("Song A", "Artist").equals(WallpaperEngine.trackKey("Song B", "Artist")));
        checkFalse("different artist -> different key",
                WallpaperEngine.trackKey("Song", "A").equals(WallpaperEngine.trackKey("Song", "B")));
        // A player that reports artist=null and one that reports artist="" are the same song:
        // they must produce the same key, or every tick would repaint the wallpaper.
        checkTrue("null artist is the same track as empty artist",
                WallpaperEngine.trackKey("Song", null).equals(WallpaperEngine.trackKey("Song", "")));
        checkFalse("null artist differs from a real artist",
                WallpaperEngine.trackKey("Song", null).equals(WallpaperEngine.trackKey("Song", "Artist")));
        checkTrue("null title does not crash", WallpaperEngine.trackKey(null, null).length() >= 0);
        // "\u0001" separator: "ab" + "c" must not collide with "a" + "bc"
        checkFalse("no concatenation collisions",
                WallpaperEngine.trackKey("ab", "c").equals(WallpaperEngine.trackKey("a", "bc")));
    }

    // ------------------------------------------------------------------ backup of the original
    private static void backupDecision() {
        System.out.println("what we can remember of the old wallpaper");
        // A live wallpaper wins the decision: no app may switch a live wallpaper back on.
        checkEq("live wallpaper beats everything", WallpaperEngine.KIND_LIVE,
                WallpaperEngine.kindFor(true, true, true));
        checkEq("live wallpaper, nothing readable", WallpaperEngine.KIND_LIVE,
                WallpaperEngine.kindFor(true, false, false));
        // The on-disk file is preferred: byte-exact and no bitmap allocation.
        checkEq("readable file -> restore by stream", WallpaperEngine.KIND_STREAM,
                WallpaperEngine.kindFor(false, true, true));
        checkEq("no file but drawable -> rendered PNG", WallpaperEngine.KIND_IMAGE,
                WallpaperEngine.kindFor(false, false, true));
        checkEq("nothing readable -> give up gracefully", WallpaperEngine.KIND_NONE,
                WallpaperEngine.kindFor(false, false, false));

        checkTrue("STREAM can be written back as-is", WallpaperEngine.restoresByStream(WallpaperEngine.KIND_STREAM));
        checkTrue("IMAGE can be written back as-is", WallpaperEngine.restoresByStream(WallpaperEngine.KIND_IMAGE));
        checkFalse("LIVE must not be overwritten by our own bytes",
                WallpaperEngine.restoresByStream(WallpaperEngine.KIND_LIVE));
        checkFalse("NONE has nothing to write back",
                WallpaperEngine.restoresByStream(WallpaperEngine.KIND_NONE));

        // The user changed the wallpaper by hand while a song played: do not wipe that.
        checkTrue("id changed -> skip the restore", WallpaperEngine.shouldSkipRestore(7, 9));
        checkFalse("same id -> go ahead and restore", WallpaperEngine.shouldSkipRestore(7, 7));
        checkFalse("device reports no id -> restore anyway", WallpaperEngine.shouldSkipRestore(-1, 4));
        checkFalse("id unknown now -> restore anyway", WallpaperEngine.shouldSkipRestore(4, -1));
    }

    // ------------------------------------------------------------------ blur
    private static void blurKernel() {
        System.out.println("blur kernel");
        int w = 64;
        int h = 64;

        // 1. A flat image must come out untouched (a box blur is an average, mean == value).
        int[] flat = new int[w * h];
        for (int i = 0; i < flat.length; i++) {
            flat[i] = 0xFF2468AC;
        }
        int[] flatCopy = flat.clone();
        Blur.applyInPlace(flat, w, h, 6, 3);
        boolean same = true;
        for (int i = 0; i < flat.length; i++) {
            if (flat[i] != flatCopy[i]) {
                same = false;
                break;
            }
        }
        checkTrue("flat colour is preserved exactly", same);
        checkTrue("alpha stays fully opaque", (flat[w * h / 2] >>> 24) == 255);

        // 2. A linear ramp is the analytic invariant of a box blur: the centre must not move.
        int[] ramp = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int v = x * 3;
                ramp[y * w + x] = 0xFF000000 | (v << 16) | (v << 8) | v;
            }
        }
        Blur.applyInPlace(ramp, w, h, 4, 2);
        int centre = ramp[32 * w + 32] & 255;
        checkTrue("ramp keeps its centre value (" + centre + " vs 96)", Math.abs(centre - 96) <= 1);
        int edge = ramp[0 * w + 0] & 255;
        checkTrue("edge is pulled inward by the clamped window", edge > 0 && edge < 96);

        // 3. A hard step edge must become a gradient.
        int[] step = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                step[y * w + x] = x < w / 2 ? 0xFF000000 : 0xFFFFFFFF;
            }
        }
        checkEq("step edge before blur is still black", 0, step[32 * w + 31] & 255);
        Blur.applyInPlace(step, w, h, 3, 3);
        int atEdge = step[32 * w + 32] & 255;
        checkTrue("step edge is smoothed after blur (" + atEdge + ")", atEdge > 20 && atEdge < 235);
        checkTrue("far from the edge stays black", (step[32 * w + 4] & 255) < 3);
        checkTrue("far from the edge stays white", (step[32 * w + 60] & 255) > 252);

        // 4. Radius clamping must keep tiny images safe.
        int r = Blur.effectiveRadius(50, 4, 4);
        checkTrue("radius clamped to the image", r >= 1 && r <= 2);
        int[] tiny = new int[4];
        for (int i = 0; i < 4; i++) {
            tiny[i] = 0x80808080;
        }
        Blur.applyInPlace(tiny, 2, 2, 50, 3);
        checkTrue("2x2 image survives blurring", tiny[0] == 0x80808080);
        checkTrue("single row is a no-op instead of a crash", noThrow(tiny, 1, 2));
    }

    private static boolean noThrow(int[] px, int w, int h) {
        try {
            Blur.applyInPlace(px, w, h, 3, 1);
            return true;
        } catch (Throwable t) {
            System.out.println("      threw: " + t);
            return false;
        }
    }

    // ------------------------------------------------------------------ harness
    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) {
            failures++;
        }
        String line = "      [" + (ok ? "ok  " : "FAIL") + "] " + what;
        OUT.append(line).append('\n');
        System.out.println(line);
    }

    private static void checkTrue(String what, boolean ok) {
        check(what, ok);
    }

    private static void checkFalse(String what, boolean ok) {
        check(what, !ok);
    }

    private static void checkEq(String what, int expected, int actual) {
        check(what + (expected == actual ? "" : " (expected " + expected + ", got " + actual + ")"),
                expected == actual);
    }

    private static void checkEq(String what, Object expected, Object actual) {
        check(what + (expected.equals(actual) ? "" : " (expected " + expected + ", got " + actual + ")"),
                expected.equals(actual));
    }
}
