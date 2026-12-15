package com.dsh.listenbreak;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * 常驻前台服务：让计时引擎不因为应用退到后台被系统冻结。
 * Android 14+ 用 specialUse 类型，声明在清单里。
 */
public class WatchService extends Service {
    public static final int ID = 2001;
    private static final String CH = "watch";
    private static volatile boolean running;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            try {
                refresh();
                WeeklyDigest.maybeRun(WatchService.this);
            } catch (Throwable ignored) {
            }
            h.postDelayed(this, 30000L);
        }
    };

    public static boolean isRunning() {
        return running;
    }

    public static void start(Context c) {
        try {
            Intent i = new Intent(c, WatchService.class);
            if (Build.VERSION.SDK_INT >= 26) {
                c.startForegroundService(i);
            } else {
                c.startService(i);
            }
        } catch (Throwable t) {
            Diagnostics.add("FGS 启动失败：" + t);
        }
    }

    public static void stop(Context c) {
        try {
            c.stopService(new Intent(c, WatchService.class));
        } catch (Throwable t) {
            Diagnostics.add("FGS 停止失败：" + t);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            ensureChannel();
            startForeground(ID, build("正在连接系统媒体会话…"));
            running = true;
            Engine.get(this).start();
            h.postDelayed(refresher, 1500L);
            Diagnostics.add("FGS 启动（specialUse）");
        } catch (Throwable t) {
            Diagnostics.add("FGS onCreate 失败：" + t);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            ensureChannel();
            startForeground(ID, build(text()));
            Engine.get(this).start();
        } catch (Throwable t) {
            Diagnostics.add("FGS onStartCommand 失败：" + t);
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        h.removeCallbacks(refresher);
        try {
            stopForeground(true);
        } catch (Throwable ignored) {
        }
        Diagnostics.add("FGS 停止");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void refresh() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(ID, build(text()));
        } catch (Throwable ignored) {
        }
    }

    private String text() {
        try {
            Engine e = Engine.peek();
            if (e == null || !e.isStarted()) return "监听未连接（点开检查权限）";
            long[] s = e.snapshot();
            return "今日已听 " + Util.fmtShort(s[0] + s[1]) + " · 本轮 " + Util.fmtShort(s[3]);
        } catch (Throwable t) {
            return "监听中";
        }
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CH, "监听状态",
                NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("常驻通知，表示听歇正在监听媒体会话");
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    private Notification build(String t) {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 21, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("听歇在监听")
                .setContentText(t)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setContentIntent(pi);
        if (Build.VERSION.SDK_INT >= 26) b.setChannelId(CH);
        return b.build();
    }
}
