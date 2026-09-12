package com.lockwall.music;

import android.content.Intent;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * The app's only entry point for media events. Android binds this service itself (it stays
 * alive as long as notification access is granted), which is why the app needs no foreground
 * service, no auto-start permission and no battery-optimisation exemption.
 */
public class MusicListenerService extends NotificationListenerService {

    private MediaWatcher watcher;

    @Override
    public void onCreate() {
        super.onCreate();
        watcher = new MediaWatcher(this);
    }

    @Override
    public void onListenerConnected() {
        if (watcher == null) {
            watcher = new MediaWatcher(this);
        }
        watcher.onConnected(this);
    }

    @Override
    public void onListenerDisconnected() {
        if (watcher != null) {
            watcher.detach();
        }
        // Android rebinds us by itself; this just makes the rebind prompt after a crash.
        try {
            requestRebind(new android.content.ComponentName(this, MusicListenerService.class));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onDestroy() {
        if (watcher != null) {
            watcher.detach();
        }
        super.onDestroy();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (watcher != null && sbn != null) {
            watcher.onNotificationEvent(sbn.getPackageName(), true);
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (watcher != null && sbn != null) {
            watcher.onNotificationEvent(sbn.getPackageName(), false);
        }
    }
}
