package com.dsh.listenbreak;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/** 以周一为一周起点的日期工具。 */
public final class Weeks {
    private Weeks() {}

    /** 本周一 00:00 的毫秒时间。 */
    public static long mondayStart(long nowMs) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(nowMs);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        int dow = cal.get(Calendar.DAY_OF_WEEK); // Sun=1 .. Sat=7
        int offset = (dow + 5) % 7;              // Mon=2 -> 0, Sun=1 -> 6
        cal.add(Calendar.DAY_OF_YEAR, -offset);
        return cal.getTimeInMillis();
    }

    /** 本周一日期字符串，作为「本周」的键。 */
    public static String key(long nowMs) {
        return Prefs.dayKey(mondayStart(nowMs));
    }

    public static String currentKey() {
        return key(System.currentTimeMillis());
    }

    /** 本周一到今天（含）的日期键列表。 */
    public static List<String> days(long nowMs) {
        List<String> out = new ArrayList<>();
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(mondayStart(nowMs));
        for (int i = 0; i < 7; i++) {
            String k = Prefs.dayKey(cal.getTimeInMillis());
            out.add(k);
            if (k.equals(Prefs.dayKey(nowMs))) break;
            cal.add(Calendar.DAY_OF_YEAR, 1);
        }
        return out;
    }

    /** 任意日期所在那一周的周一到周日（固定 7 天）。 */
    public static List<String> weekDays(long anyMs) {
        List<String> out = new ArrayList<>();
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(mondayStart(anyMs));
        for (int i = 0; i < 7; i++) {
            out.add(Prefs.dayKey(cal.getTimeInMillis()));
            cal.add(Calendar.DAY_OF_YEAR, 1);
        }
        return out;
    }

    /** 上一个完整周的周一 00:00。 */
    public static long previousMondayStart(long nowMs) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(mondayStart(nowMs));
        cal.add(Calendar.DAY_OF_YEAR, -7);
        return cal.getTimeInMillis();
    }

    /** 下一个周一 09:00 的时间戳；周一 09:00 之前返回今天 09:00。 */
    public static long nextMonday9am() {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(mondayStart(System.currentTimeMillis()));
        cal.set(Calendar.HOUR_OF_DAY, 9);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= System.currentTimeMillis()) {
            cal.add(Calendar.DAY_OF_YEAR, 7);
        }
        return cal.getTimeInMillis();
    }

    /** 本周是否已经过了周一 09:00（用于周报兜底触发）。 */
    public static boolean pastMonday9() {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(mondayStart(System.currentTimeMillis()));
        cal.set(Calendar.HOUR_OF_DAY, 9);
        return System.currentTimeMillis() >= cal.getTimeInMillis();
    }
}
