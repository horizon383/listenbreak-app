package com.dsh.listenbreak;

import android.content.Context;
import android.util.TypedValue;

/** 小工具：dp 换算与时长格式化。 */
public final class Util {
    private Util() {}

    public static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics());
    }

    /** "1 小时 12 分钟" / "45 分钟" / "0 分钟" */
    public static String fmtMin(long ms) {
        long m = Math.round(ms / 60000.0);
        if (m <= 0) return "0 分钟";
        if (m < 60) return m + " 分钟";
        return (m / 60) + " 小时 " + (m % 60) + " 分钟";
    }

    /** 列表用短格式："1 时 12 分" / "45 分" */
    public static String fmtShort(long ms) {
        long m = Math.round(ms / 60000.0);
        if (m <= 0) return "0 分";
        if (m < 60) return m + " 分";
        return (m / 60) + " 时 " + (m % 60) + " 分";
    }

    public static String nowHm() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        return String.format(java.util.Locale.US, "%02d:%02d",
                c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE));
    }
}
