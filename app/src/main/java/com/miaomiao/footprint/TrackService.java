package com.miaomiao.footprint;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;

import java.io.File;
import java.io.FileWriter;

/**
 * 后台轨迹记录前台服务（location 类型）。
 * 关掉 App 界面后继续记点：移动约 25m 记一点，精度差/跳点丢弃，
 * 点追加写入 filesDir/track_native.txt（每行 lat,lng,ts），
 * WebView 打开时经 JS 桥 drain 合并进 localStorage 轨迹并清空文件。
 * 省电：正常采样 20s/25m；连续静止后降到 60s/50m，移动后恢复。
 */
public class TrackService extends Service implements LocationListener {
    public static final String PREFS = "footprint_prefs";
    public static final String KEY_BG_ENABLED = "bg_track_enabled";
    public static final String ACTION_STOP = "com.miaomiao.footprint.STOP_TRACK";
    private static final String CHANNEL_ID = "footprint_track";
    private static final int NOTIF_ID = 2001;
    private static final float MIN_DIST_M = 25f;

    private LocationManager lm;
    private Location lastSaved;
    private long lastSavedAt;
    private int stillCount;
    private boolean slowMode;

    public static boolean isEnabled(Context ctx) {
        return ctx.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_BG_ENABLED, false);
    }
    public static void setEnabledPref(Context ctx, boolean on) {
        ctx.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_BG_ENABLED, on).apply();
    }
    public static File trackFile(Context ctx) {
        return new File(ctx.getFilesDir(), "track_native.txt");
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            setEnabledPref(this, false);
            stopSelf();
            return START_NOT_STICKY;
        }
        Notification notif = buildNotification();
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            } else {
                startForeground(NOTIF_ID, notif);
            }
        } catch (Exception e) {
            stopSelf();
            return START_NOT_STICKY;
        }
        startLocating(false);
        return START_STICKY;
    }

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null
                && nm.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "足迹记录", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("后台记录足迹轨迹");
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(this, 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, TrackService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 2, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return b.setContentTitle("足迹地图正在记录足迹")
                .setContentText("走过的地方会自动点亮，点开查看")
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentIntent(openPi)
                .setOngoing(true)
                .addAction(android.R.drawable.ic_media_pause, "暂停记录", stopPi)
                .build();
    }

    private void startLocating(boolean slow) {
        slowMode = slow;
        if (lm == null) lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        if (lm == null) return;
        try { lm.removeUpdates(this); } catch (Exception ignored) {}
        long minTime = slow ? 60000L : 20000L;
        float minDist = slow ? 50f : 20f;
        // 1.31 省电：静止降频时 GPS（最耗电）采样再拉长到 120s，网络定位 60s 兜底感知移动，
        // 动起来（>25m）即恢复 20s 正常采样，轨迹密度不受影响
        long gpsMinTime = slow ? 120000L : minTime;
        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER))
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, gpsMinTime, minDist, this);
        } catch (Exception ignored) {}
        try {
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER))
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, minTime, minDist, this);
        } catch (Exception ignored) {}
    }

    @Override public void onLocationChanged(Location loc) {
        if (loc == null) return;
        if (loc.hasAccuracy() && loc.getAccuracy() > 100f) return; // 太飘不记
        long now = System.currentTimeMillis();
        if (lastSaved != null) {
            float d = loc.distanceTo(lastSaved);
            if (d < MIN_DIST_M) {
                if (++stillCount >= 5 && !slowMode) startLocating(true); // 静止降频省电
                return;
            }
            if (now - lastSavedAt < 3000 && d > 500f) return; // 疑似跳点
            if (slowMode) startLocating(false); // 动起来恢复正常采样
        }
        stillCount = 0;
        lastSaved = loc;
        lastSavedAt = now;
        try {
            FileWriter w = new FileWriter(trackFile(this), true);
            w.write(String.format(java.util.Locale.US, "%.6f,%.6f,%d\n",
                    loc.getLatitude(), loc.getLongitude(), now));
            w.close();
        } catch (Exception ignored) {}
    }

    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {}

    @Override public void onDestroy() {
        if (lm != null) {
            try { lm.removeUpdates(this); } catch (Exception ignored) {}
        }
        super.onDestroy();
    }
}
