package com.dsh.listenbreak;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机 / 应用更新后把常驻监听拉起来，并重建周报闹钟。 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        try {
            String a = intent == null ? null : intent.getAction();
            if (a == null) return;
            if (Intent.ACTION_BOOT_COMPLETED.equals(a)
                    || Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)
                    || "android.intent.action.QUICKBOOT_POWERON".equals(a)) {
                Diagnostics.add("收到广播：" + a);
                if (Perms.allRequiredOn(c)) {
                    WatchService.start(c);
                } else {
                    Diagnostics.add("权限不全，暂不启动 FGS");
                }
                WeeklyDigest.schedule(c);
            }
        } catch (Throwable t) {
            Diagnostics.add("BootReceiver 失败：" + t);
        }
    }
}
