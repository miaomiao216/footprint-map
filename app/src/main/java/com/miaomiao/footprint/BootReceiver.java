package com.miaomiao.footprint;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** 开机自启：用户开过后台记录时，重启手机后自动恢复记录。 */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        if (!TrackService.isEnabled(context)) return;
        try {
            Intent svc = new Intent(context, TrackService.class);
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(svc);
            else context.startService(svc);
        } catch (Exception ignored) {
            // 个别系统不允许开机拉起定位服务，打开 App 时会再拉起
        }
    }
}
