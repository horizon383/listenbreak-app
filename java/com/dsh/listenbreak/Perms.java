package com.dsh.listenbreak;

import android.app.AlarmManager;
import android.app.AppOpsManager;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.os.Process;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.List;

/**
 * 权限与系统设置的统一入口：查询状态、跳转设置页。
 * 每一项都可能因厂商魔改而打不开，调用方都要 try/catch 并回退。
 */
public final class Perms {
    public static final String K_NLS = "nls";
    public static final String K_OVERLAY = "overlay";
    public static final String K_BATTERY = "battery";
    public static final String K_NOTIF = "notif";
    public static final String K_FULLSCREEN = "fullscreen";
    public static final String K_EXACT = "exact";
    public static final String K_AUTOSTART = "autostart";

    public static final class Item {
        public final String key;
        public final String title;
        public final String why;
        public final String lack;
        public final boolean required;
        /** 系统没有接口可查，需要用户自己去确认。 */
        public final boolean manual;

        Item(String key, String title, String why, String lack, boolean required, boolean manual) {
            this.key = key;
            this.title = title;
            this.why = why;
            this.lack = lack;
            this.required = required;
            this.manual = manual;
        }
    }

    private static final List<Item> ITEMS = new ArrayList<>();

    static {
        ITEMS.add(new Item(K_NLS, "通知使用权",
                "让「听歇」读取系统的媒体会话：哪个 App 在放、放的是哪首歌、是播放还是暂停。它不读你的通知内容。",
                "没有它，App 完全不知道你在听什么，所有功能都不会动。", true, false));
        ITEMS.add(new Item(K_OVERLAY, "显示在其他应用上层",
                "强提醒需要一张全屏卡片盖在音乐 App 上，确保你真的看见。",
                "强提醒会退化成通知栏提醒，锁屏或全屏播放时可能看不到。", true, false));
        ITEMS.add(new Item(K_BATTERY, "电池不限制",
                "锁屏后继续计时，不被系统冻结。",
                "锁屏久了可能漏记时长、错过提醒。", true, false));
        ITEMS.add(new Item(K_NOTIF, "通知权限",
                "弱提醒、常驻监听状态、周报都要发通知。",
                "所有提醒都发不出来。", true, false));
        ITEMS.add(new Item(K_FULLSCREEN, "全屏通知（Android 14+）",
                "屏幕关着时，用全屏页点亮屏幕提醒你。",
                "锁屏时只能出一条普通通知，可能错过。", false, false));
        ITEMS.add(new Item(K_EXACT, "精确闹钟（Android 12+）",
                "让每周报告的提醒准点送达。",
                "周报可能晚一点，其余功能不受影响。", false, false));
        ITEMS.add(new Item(K_AUTOSTART, "自启动 / 后台弹窗（厂商设置）",
                "手机重启后自动恢复监听，不用手动打开 App。",
                "重启后需要自己打开一次 App。", false, true));
    }

    private Perms() {}

    public static List<Item> items() {
        return ITEMS;
    }

    public static Item item(String key) {
        for (int i = 0; i < ITEMS.size(); i++) {
            if (ITEMS.get(i).key.equals(key)) return ITEMS.get(i);
        }
        return null;
    }

    public static boolean on(Context c, String key) {
        try {
            if (K_NLS.equals(key)) return nlsOn(c);
            if (K_OVERLAY.equals(key)) return Settings.canDrawOverlays(c);
            if (K_BATTERY.equals(key)) {
                PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
                return pm != null && pm.isIgnoringBatteryOptimizations(c.getPackageName());
            }
            if (K_NOTIF.equals(key)) return notifOn(c);
            if (K_FULLSCREEN.equals(key)) return fullScreenOn(c);
            if (K_EXACT.equals(key)) {
                if (Build.VERSION.SDK_INT < 31) return true;
                AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
                return am != null && am.canScheduleExactAlarms();
            }
            if (K_AUTOSTART.equals(key)) return false; // 只能人工确认
        } catch (Throwable t) {
            return false;
        }
        return false;
    }

    public static boolean nlsOn(Context c) {
        try {
            String flat = Settings.Secure.getString(c.getContentResolver(),
                    "enabled_notification_listeners");
            return flat != null && flat.contains(c.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean notifOn(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 33
                    && c.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            return nm != null && nm.areNotificationsEnabled();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean fullScreenOn(Context c) {
        try {
            if (Build.VERSION.SDK_INT < 34) return true;
            AppOpsManager ops = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            if (ops == null) return true;
            int mode = ops.unsafeCheckOpNoThrow("android:use_full_screen_intent",
                    Process.myUid(), c.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable t) {
            return true;
        }
    }

    public static boolean allRequiredOn(Context c) {
        for (int i = 0; i < ITEMS.size(); i++) {
            Item it = ITEMS.get(i);
            if (it.required && !on(c, it.key)) return false;
        }
        return true;
    }

    public static int missingRequired(Context c) {
        int n = 0;
        for (int i = 0; i < ITEMS.size(); i++) {
            Item it = ITEMS.get(i);
            if (it.required && !on(c, it.key)) n++;
        }
        return n;
    }

    public static String firstMissingTitle(Context c) {
        for (int i = 0; i < ITEMS.size(); i++) {
            Item it = ITEMS.get(i);
            if (it.required && !on(c, it.key)) return it.title;
        }
        return "";
    }

    /** 跳转到这项权限对应的系统页面；返回 null 表示没有可用跳转。 */
    public static Intent jump(Context c, String key) {
        try {
            if (K_NLS.equals(key)) {
                return new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
            }
            if (K_OVERLAY.equals(key)) {
                return new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + c.getPackageName()));
            }
            if (K_BATTERY.equals(key)) {
                return new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + c.getPackageName()));
            }
            if (K_NOTIF.equals(key)) {
                Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                i.putExtra(Settings.EXTRA_APP_PACKAGE, c.getPackageName());
                return i;
            }
            if (K_FULLSCREEN.equals(key)) {
                if (Build.VERSION.SDK_INT >= 34) {
                    Intent i = new Intent("android.settings.MANAGE_APP_USE_FULL_SCREEN_INTENT");
                    i.setData(Uri.parse("package:" + c.getPackageName()));
                    return i;
                }
                return appDetails(c);
            }
            if (K_EXACT.equals(key)) {
                if (Build.VERSION.SDK_INT >= 31) {
                    return new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:" + c.getPackageName()));
                }
                return appDetails(c);
            }
            if (K_AUTOSTART.equals(key)) {
                return vendorAutoStart(c);
            }
        } catch (Throwable t) {
            // 落到下面的回退
        }
        return appDetails(c);
    }

    private static Intent appDetails(Context c) {
        return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + c.getPackageName()));
    }

    /** 已知厂商自启动页；找不到就回退应用详情。 */
    private static Intent vendorAutoStart(Context c) {
        String[][] vendors = new String[][]{
                {"com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppManagerActivity"},
                {"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
                {"com.oplus.safecenter", "com.oplus.safecenter.startupapp.StartupAppListActivity"},
                {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
                {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
        };
        for (int i = 0; i < vendors.length; i++) {
            Intent it = new Intent();
            it.setClassName(vendors[i][0], vendors[i][1]);
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                if (c.getPackageManager().resolveActivity(it, 0) != null) return it;
            } catch (Throwable ignored) {
            }
        }
        return appDetails(c);
    }
}
