package com.lockwall.music;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;

import android.util.Log;

/**
 * Small in-memory log. The main screen shows the tail of it so it is obvious why
 * the wallpaper did or did not change on a given phone.
 */
public final class Diary {

    private static final String TAG = "LockCover";
    private static final int MAX = 60;
    private static final ArrayDeque<String> LINES = new ArrayDeque<String>();
    private static final SimpleDateFormat FMT = new SimpleDateFormat("HH:mm:ss");

    private Diary() {
    }

    public static synchronized void log(String msg) {
        String line = FMT.format(new Date()) + "  " + msg;
        Log.i(TAG, msg);
        LINES.addLast(line);
        while (LINES.size() > MAX) {
            LINES.removeFirst();
        }
    }

    public static synchronized String tail(int n) {
        ArrayList<String> all = new ArrayList<String>(LINES);
        int from = Math.max(0, all.size() - n);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < all.size(); i++) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(all.get(i));
        }
        return sb.length() == 0 ? "no events yet" : sb.toString();
    }
}
