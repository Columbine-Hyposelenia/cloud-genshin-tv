package com.cloudgenshin.tv;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

public class KeepAliveService extends Service {
    private static final int NOTIFICATION_ID = 1001;

    @Override
    public void onCreate() {
        super.onCreate();
        log("SERVICE create");
        startForeground(NOTIFICATION_ID, buildNotification());
        log("SERVICE foreground");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        log("SERVICE start flags=" + flags + " startId=" + startId);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        log("SERVICE destroy");
        stopForeground(true);
        super.onDestroy();
    }

    private void log(String text) {
        InputLogger logger = InputLogger.get();
        if (logger != null) {
            logger.logEvent(text);
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private Notification buildNotification() {
        Intent launch = new Intent(this, MainActivity.class);
        PendingIntent pending = PendingIntent.getActivity(
                this, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(R.string.app_name))
                .setContentIntent(pending)
                .setOngoing(true)
                .setPriority(Notification.PRIORITY_LOW)
                .build();
    }
}
