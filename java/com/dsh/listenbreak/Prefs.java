package com.dsh.listenbreak;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 设置项、每日历史、会话状态。全部本机 SharedPreferences。
 *
 * 性能要点：
 *  - SharedPreferences 实例只取一次并缓存；
 *  - 每日历史 JSON 常驻内存，只在真正变化时序列化写回，避免每次刷新/落盘都重新解析；
 *  - 历史对象的修改统一走 {@link #updateHistory}，读取用同步的 {@link #dayStats}/{@link #dayDose}，
 *    保证计时线程与界面线程并发访问时不会读到半截数据；
 *  - 日期格式化用 ThreadLocal 复用，避免每秒/每次刷新都新建 SimpleDateFormat。
 */
public final class Prefs {
    private static final String FILE = "listenbreak";

    // 规则
    public static final String K_TRIGGER = "trigger_min";
    public static final String K_LONG = "long_min";
    public static final String K_COOLDOWN = "cooldown_sec";
    public static final String K_PAUSE_RESET = "pause_reset_min";
    public static final String K_HP_DAILY = "hp_daily_min";
    public static final String K_SP_DAILY = "sp_daily_min";
    public static final String K_LONG_WEAK = "long_weak";
    public static final String K_STRONG = "strong_on";
    public static final String K_GRACE_SEC = "grace_pause_sec";
    public static final String K_DEBOUNCE_SEC = "debounce_track_sec";
    public static final String K_DND_FORCE = "dnd_force_sound";
    public static final String K_SNOOZE_ENABLED = "snooze_enabled";

    // 剂量
    public static final String K_MAX_DB = "max_db";
    public static final String K_PROFILE = "profile";           // adult / child
    public static final String K_DOSE_LIMIT_PCT = "dose_limit_pct";
    public static final String K_VOL_NAG = "vol_nag";
    public static final String K_VOL_NAG_PCT = "vol_nag_pct";
    public static final String K_VOL_NAG_MIN = "vol_nag_min";

    // 设备与蓝牙
    public static final String K_BT_AS_HEADPHONE = "bt_as_headphone";

    // 交互
    public static final String K_SNOOZE_UNTIL = "snooze_until";
    public static final String K_PAUSE_UNTIL = "pause_until";
    public static final String K_DEBUG = "debug_thresholds";
    public static final String K_ONBOARDED = "onboarded";
    public static final String K_WELCOME_DONE = "welcome_done";
    public static final String K_THEME = "theme";  // dark / light / system
    public static final String K_SCHEMA = "schema";

    // 内部
    public static final String K_HIST = "hist";
    public static final String K_SESS_MS = "sess_ms";
    public static final String K_SESS_AT = "sess_at";
    public static final String K_SESS_ARMED = "sess_armed";
    public static final String K_SESS_LAST_STRONG = "sess_last_strong";
    public static final String K_SESS_LAST_WEAK = "sess_last_weak";
    public static final String K_SESS_KEY = "sess_key";
    public static final String K_SESS_LONG_WARNED = "sess_long_warned";
    public static final String K_SESS_STRONG_WALL = "sess_last_strong_wall";
    public static final String K_SESS_WEAK_WALL = "sess_last_weak_wall";
    public static final String K_HP_WARN = "hp_warn_day";
    public static final String K_SP_WARN_DAY = "sp_warn_day";
    public static final String K_DOSE_WARN_WEEK = "dose_warn_week";
    public static final String K_VOL_NAG_DAY = "vol_nag_day";
    public static final String K_VOL_NAG_COUNT = "vol_nag_count";
    public static final String K_REST_END = "rest_end";
    public static final String K_DIGEST_WEEK = "digest_week";

    public static final int DEF_TRIGGER = 40;
    public static final int DEF_LONG = 10;
    public static final int DEF_COOLDOWN = 60;
    public static final int DEF_PAUSE_RESET = 10;
    public static final int DEF_HP_DAILY = 120;
    public static final int DEF_SP_DAILY = 240;
    public static final int DEF_GRACE = 30;
    public static final int DEF_DEBOUNCE = 20;
    public static final int DEF_MAX_DB = 95;
    public static final int DEF_DOSE_LIMIT = 100;
    public static final int DEF_VOL_NAG_PCT = 85;
    public static final int DEF_VOL_NAG_MIN = 5;

    /** 历史 JSON 的就地修改回调，只在 {@link #updateHistory} 的锁内执行。 */
    public interface HistoryEdit {
        void apply(JSONObject hist) throws Exception;
    }

    private static volatile SharedPreferences sSp;
    private static JSONObject sHist;
    private static boolean sHistLoaded;

    private static final ThreadLocal<SimpleDateFormat> DAY_FMT =
            new ThreadLocal<SimpleDateFormat>() {
                @Override
                protected SimpleDateFormat initialValue() {
                    return new SimpleDateFormat("yyyy-MM-dd", Locale.US);
                }
            };

    private Prefs() {}

    public static SharedPreferences sp(Context c) {
        SharedPreferences p = sSp;
        if (p == null) {
            synchronized (Prefs.class) {
                p = sSp;
                if (p == null) {
                    p = c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
                    sSp = p;
                }
            }
        }
        return p;
    }

    public static int getInt(Context c, String k, int def) {
        try { return sp(c).getInt(k, def); } catch (Throwable t) { return def; }
    }

    public static void putInt(Context c, String k, int v) { sp(c).edit().putInt(k, v).apply(); }

    public static long getLong(Context c, String k, long def) {
        try { return sp(c).getLong(k, def); } catch (Throwable t) { return def; }
    }

    public static void putLong(Context c, String k, long v) { sp(c).edit().putLong(k, v).apply(); }

    public static String getString(Context c, String k, String def) {
        try { return sp(c).getString(k, def); } catch (Throwable t) { return def; }
    }

    public static void putString(Context c, String k, String v) { sp(c).edit().putString(k, v).apply(); }

    public static boolean getBool(Context c, String k, boolean def) {
        try { return sp(c).getBoolean(k, def); } catch (Throwable t) { return def; }
    }

    public static void putBool(Context c, String k, boolean v) { sp(c).edit().putBoolean(k, v).apply(); }

    public static double getDouble(Context c, String k, double def) {
        try { return sp(c).getFloat(k, (float) def); } catch (Throwable t) { return def; }
    }

    public static void putDouble(Context c, String k, double v) {
        sp(c).edit().putFloat(k, (float) v).apply();
    }

    public static boolean isChild(Context c) {
        return "child".equals(sp(c).getString(K_PROFILE, "adult"));
    }

    public static String dayKey(long t) {
        return DAY_FMT.get().format(new Date(t));
    }

    public static String todayKey() {
        return dayKey(System.currentTimeMillis());
    }

    /**
     * 取每日历史的内存缓存。不要直接修改返回对象；改历史请用 {@link #updateHistory}。
     * 需要遍历所有日期时请先 synchronized (Prefs.class)，避免与计时线程写入并发。
     */
    public static synchronized JSONObject history(Context c) {
        if (!sHistLoaded) {
            sHistLoaded = true;
            try {
                String s = sp(c).getString(K_HIST, "");
                sHist = (s == null || s.length() == 0) ? new JSONObject() : new JSONObject(s);
            } catch (Throwable t) {
                sHist = new JSONObject();
            }
        }
        return sHist;
    }

    /** 原子地读-改-写每日历史，只序列化一次。返回是否成功。 */
    public static synchronized boolean updateHistory(Context c, HistoryEdit edit) {
        try {
            JSONObject h = history(c);
            if (edit != null) edit.apply(h);
            saveHistory(c, h);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static synchronized void saveHistory(Context c, JSONObject h) {
        if (h != null) {
            sHist = h;
            sHistLoaded = true;
        }
        sp(c).edit().putString(K_HIST, h == null ? "" : h.toString()).apply();
    }

    /** {耳机ms, 外放ms, 提醒次数} */
    public static synchronized long[] dayStats(JSONObject h, String key) {
        long[] r = new long[]{0L, 0L, 0L};
        try {
            JSONObject o = h == null ? null : h.optJSONObject(key);
            if (o != null) {
                r[0] = o.optLong("hp", 0L);
                r[1] = o.optLong("sp", 0L);
                r[2] = o.optLong("rem", 0L);
            }
        } catch (Throwable ignored) {
        }
        return r;
    }

    public static synchronized double dayDose(JSONObject h, String key) {
        try {
            JSONObject o = h == null ? null : h.optJSONObject(key);
            return o == null ? 0.0 : o.optDouble("dose", 0.0);
        } catch (Throwable t) {
            return 0.0;
        }
    }
}
