package com.dsh.listenbreak;

/**
 * 纯计算：音量 → 估计声级、声剂量（参照 WHO-ITU H.870）。
 * 不依赖任何 Android 类，方便在 JVM 上单测。
 *
 * H.870 的额度是「周剂量」，用 Pa²h 表示：
 *   成人 80 dB × 40 h = 1.6 Pa²h；儿童 75 dB × 40 h = 0.51 Pa²h。
 * 参考声压 20 µPa。
 */
public final class DoseModel {
    public static final double ADULT_ALLOWANCE_PA2H = 1.6;
    public static final double CHILD_ALLOWANCE_PA2H = 0.51;
    public static final int ADULT_REF_DB = 80;
    public static final int CHILD_REF_DB = 75;
    /** 展示用的日额度：把周额度按周一至周日平分。 */
    public static final int DAYS_PER_WEEK = 7;

    private DoseModel() {}

    /** 媒体音量条位置 → 估计声级（假设满音量时是 maxDbAtFull，音量按振幅线性）。 */
    public static double dbFromVolume(int vol, int volMax, int maxDbAtFull) {
        // 拿不到音量条信息时应视为未知（0 dB），不能按满音量估算。
        if (volMax <= 0) return 0.0;
        if (vol <= 0) return 0;
        double ratio = Math.min(1.0, (double) vol / (double) volMax);
        // 振幅减半 = -6 dB，所以 dB = 满音量 dB + 20*log10(比例)
        return maxDbAtFull + 20.0 * Math.log10(ratio);
    }

    /** 一段暴露折算的声剂量。 */
    public static double dosePa2h(double db, long ms) {
        if (ms <= 0L || db <= 0) return 0.0;
        double p = 2e-5 * Math.pow(10.0, db / 20.0);
        return p * p * (ms / 3600000.0);
    }

    public static double allowancePa2h(boolean child) {
        return child ? CHILD_ALLOWANCE_PA2H : ADULT_ALLOWANCE_PA2H;
    }

    public static double dailyAllowancePa2h(boolean child) {
        return allowancePa2h(child) / DAYS_PER_WEEK;
    }

    public static int refDb(boolean child) {
        return child ? CHILD_REF_DB : ADULT_REF_DB;
    }

    /** 已用剂量占额度的百分比。 */
    public static double dosePct(double dose, boolean child) {
        double a = allowancePa2h(child);
        return a <= 0.0 ? 0.0 : dose / a * 100.0;
    }

    /** 今天已用剂量占「日额度」的百分比。 */
    public static double dailyDosePct(double todayDose, boolean child) {
        double a = dailyAllowancePa2h(child);
        return a <= 0.0 ? 0.0 : todayDose / a * 100.0;
    }

    /** 今天还能用的剂量：日额度剩余与周总额度剩余取更少的那个。 */
    public static double dailyRemaining(double todayDose, double weekDose, boolean child) {
        double dayRemain = Math.max(0.0, dailyAllowancePa2h(child) - todayDose);
        double weekRemain = Math.max(0.0, allowancePa2h(child) - weekDose);
        return Math.min(dayRemain, weekRemain);
    }

    /** 当前声级下，把剩余额度用完还能听多少分钟。 */
    public static long minutesLeft(double db, double doseUsed, boolean child) {
        double remain = Math.max(0.0, allowancePa2h(child) - doseUsed);
        if (db <= 0.0 || remain <= 0.0) return 0L;
        double p = 2e-5 * Math.pow(10.0, db / 20.0);
        double hours = remain / (p * p);
        return Math.round(hours * 60.0);
    }

    /** 当前声级下，今天还能听多少分钟（同时受日额度和周总额度限制）。 */
    public static long minutesLeftToday(double db, double todayDose, double weekDose, boolean child) {
        double remain = dailyRemaining(todayDose, weekDose, child);
        if (db <= 0.0 || remain <= 0.0) return 0L;
        double p = 2e-5 * Math.pow(10.0, db / 20.0);
        double hours = remain / (p * p);
        return Math.round(hours * 60.0);
    }
}
