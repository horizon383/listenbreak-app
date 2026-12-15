package com.dsh.listenbreak;

import android.service.notification.NotificationListenerService;
import android.util.Log;

/**
 * 这个服务本身不读通知内容，只用「通知使用权」换取读取媒体会话（正在播什么）的资格。
 * 系统持有它；连接上就把计时引擎拉起来，断开时标记状态并提示用户。
 */
public class MusicListenerService extends NotificationListenerService {
    private static final String TAG = "ListenBreak";
    private static volatile boolean live = false;

    /** 系统是否真的连上了这个监听服务。 */
    public static boolean isLive() {
        return live;
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        live = true;
        Diagnostics.add("通知使用权已连接");
        try {
            Engine.get(this).start();
        } catch (Throwable t) {
            Log.w(TAG, "engine start failed", t);
        }
        // 顺手尝试常驻服务；Android 14+ 后台启动可能被拒，失败就算了
        try {
            if (Perms.allRequiredOn(this)) WatchService.start(this);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onListenerDisconnected() {
        live = false;
        Diagnostics.add("通知使用权断开");
        try {
            Engine.get(this).stop();
        } catch (Throwable t) {
            Log.w(TAG, "engine stop failed", t);
        }
        try {
            if (!Perms.nlsOn(this)) Reminders.permLost(this);
        } catch (Throwable ignored) {
        }
        super.onListenerDisconnected();
    }

    @Override
    public void onDestroy() {
        live = false;
        try {
            Engine.get(this).stop();
        } catch (Throwable t) {
            Log.w(TAG, "engine stop failed", t);
        }
        super.onDestroy();
    }
}
