package com.lockwall.music;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * One screen: what the app sees, the switches, and a log so it is obvious on a given phone
 * whether the problem is notification access, the OEM wallpaper policy, or a player that
 * publishes no artwork.
 */
public class MainActivity extends Activity
        implements View.OnClickListener, CompoundButton.OnCheckedChangeListener,
        SeekBar.OnSeekBarChangeListener {

    private TextView status;
    private TextView warn;
    private TextView log;
    private TextView darkLabel;
    private CheckBox enabled;
    private CheckBox restorePause;
    private RadioGroup styles;
    private SeekBar darken;
    private final Handler ui = new Handler();

    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            refresh();
            ui.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.main);

        status = (TextView) findViewById(R.id.status);
        warn = (TextView) findViewById(R.id.warn);
        log = (TextView) findViewById(R.id.log);
        darkLabel = (TextView) findViewById(R.id.dark_label);
        enabled = (CheckBox) findViewById(R.id.cb_enabled);
        restorePause = (CheckBox) findViewById(R.id.cb_restore_pause);
        styles = (RadioGroup) findViewById(R.id.styles);
        darken = (SeekBar) findViewById(R.id.seek_darken);

        findViewById(R.id.btn_access).setOnClickListener(this);
        findViewById(R.id.btn_restore).setOnClickListener(this);
        findViewById(R.id.btn_test).setOnClickListener(this);
        findViewById(R.id.btn_rescan).setOnClickListener(this);

        final Prefs p = Prefs.of(this);
        enabled.setChecked(p.isEnabled());
        restorePause.setChecked(p.restoreOnPause());
        if (p.getStyle() == Prefs.STYLE_COVER) {
            styles.check(R.id.rb_cover);
        } else if (p.getStyle() == Prefs.STYLE_FIT) {
            styles.check(R.id.rb_fit);
        } else {
            styles.check(R.id.rb_blur);
        }
        darken.setMax(60);
        darken.setProgress(p.getDarken());
        darkLabel.setText(getString(R.string.darken, p.getDarken()));

        enabled.setOnCheckedChangeListener(this);
        restorePause.setOnCheckedChangeListener(this);
        styles.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                int style = checkedId == R.id.rb_cover ? Prefs.STYLE_COVER
                        : checkedId == R.id.rb_fit ? Prefs.STYLE_FIT : Prefs.STYLE_BLUR;
                p.setStyle(style);
                pushSettings();
            }
        });
        darken.setOnSeekBarChangeListener(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.postDelayed(refresher, 0);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(refresher);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        ui.removeCallbacks(refresher);
    }

    // ---------------------------------------------------------------- ui plumbing

    @Override
    public void onClick(View v) {
        int id = v.getId();
        if (id == R.id.btn_access) {
            openNotificationAccessSettings();
        } else if (id == R.id.btn_restore) {
            Diary.log("restore requested from the app screen");
            if (!WallpaperEngine.restore(this)) {
                Diary.log("nothing to restore right now");
            }
            pushSettings();
        } else if (id == R.id.btn_test) {
            Diary.log("test image: drawing sample art");
            Bitmap art = sampleArt();
            boolean ok = WallpaperEngine.apply(this, art, "Lock Cover test", "no music needed");
            Diary.log(ok ? "test applied: the wallpaper write works on this device"
                    : "test FAILED: the system refused the wallpaper write");
            art.recycle();
        } else if (id == R.id.btn_rescan) {
            MediaWatcher w = MediaWatcher.active();
            if (w == null) {
                Diary.log("listener not running yet - grant notification access first");
            } else {
                w.requestScan();
            }
        }
        refresh();
    }

    @Override
    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
        Prefs p = Prefs.of(this);
        if (buttonView.getId() == R.id.cb_enabled) {
            p.setEnabled(isChecked);
        } else if (buttonView.getId() == R.id.cb_restore_pause) {
            p.setRestoreOnPause(isChecked);
        }
        pushSettings();
    }

    @Override
    public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
        darkLabel.setText(getString(R.string.darken, progress));
    }

    @Override
    public void onStartTrackingTouch(SeekBar seekBar) {
    }

    @Override
    public void onStopTrackingTouch(SeekBar seekBar) {
        Prefs.of(this).setDarken(seekBar.getProgress());
        pushSettings();
    }

    private void pushSettings() {
        MediaWatcher w = MediaWatcher.active();
        if (w != null) {
            w.settingsChanged();
        }
    }

    private void refresh() {
        Prefs p = Prefs.of(this);
        boolean access = hasNotificationAccess(this);
        StringBuilder sb = new StringBuilder();
        sb.append(access ? "Notification access: ON" : "Notification access: OFF");
        sb.append("\nWallpaper write: ").append(WallpaperEngine.describePermission(this));
        if (p.isApplied()) {
            sb.append("\nNow on the lock screen: ").append(p.getLastTrack());
        } else {
            sb.append("\nLock screen: ").append(getString(R.string.your_own_wallpaper));
        }
        sb.append(access ? "" : "\n\nTap the button below, find \u201c"
                + getString(R.string.app_name) + "\u201d and switch it on.");
        status.setText(sb.toString());
        log.setText(Diary.tail(14));

        boolean trouble = !access || !WallpaperEngine.canSetWallpaper(this);
        warn.setVisibility(trouble ? View.VISIBLE : View.GONE);
        if (trouble) {
            warn.setText(!access ? getString(R.string.warn_access) : getString(R.string.warn_wallpaper));
        }
    }

    public static boolean hasNotificationAccess(Context c) {
        try {
            String flat = Settings.Secure.getString(c.getContentResolver(),
                    "enabled_notification_listeners");
            return flat != null && flat.contains(c.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    private void openNotificationAccessSettings() {
        Intent i = null;
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            try {
                i = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS);
                i.putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                        new ComponentName(this, MusicListenerService.class));
            } catch (Throwable t) {
                i = null;
            }
        }
        if (i == null) {
            i = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
        }
        try {
            startActivity(i);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            } catch (Throwable ignored) {
                Diary.log("this device does not expose the notification-access settings screen");
            }
        }
        // Ask SystemUI to (re)bind the listener as soon as the user flips the switch.
        try {
            if (android.os.Build.VERSION.SDK_INT >= 24) {
                NotificationListenerService.requestRebind(
                        new ComponentName(this, MusicListenerService.class));
            }
        } catch (Throwable ignored) {
        }
    }

    /** A fake cover so the wallpaper pipeline can be tested without playing music. */
    private static Bitmap sampleArt() {
        int s = 900;
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint();
        p.setShader(new LinearGradient(0, 0, s, s, new int[] {
                Color.parseColor("#1f6feb"), Color.parseColor("#8957e5"), Color.parseColor("#f778ba")
        }, new float[] { 0f, 0.5f, 1f }, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, s, s, p);
        p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        p.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        p.setTextSize(s * 0.13f);
        c.drawText("LOCK", s * 0.09f, s * 0.45f, p);
        p.setTextSize(s * 0.13f);
        c.drawText("COVER", s * 0.09f, s * 0.60f, p);
        return b;
    }
}
