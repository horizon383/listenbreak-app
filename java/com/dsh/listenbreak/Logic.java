package com.dsh.listenbreak;

/** 纯规则判断，便于 JVM 单测。所有时间单位：毫秒（除非参数名带 Sec/Min）。 */
public final class Logic {
    private Logic() {}

    public static boolean shouldArm(long sessionMs, int triggerMin) {
        return triggerMin > 0 && sessionMs >= triggerMin * 60000L;
    }

    /** 距上次强提醒够冷却时间了吗（lastStrongAt <= 0 表示还没提醒过）。 */
    public static boolean cooldownOk(long nowElapsed, long lastStrongAt, int coolSec) {
        if (lastStrongAt <= 0L) return true;
        return nowElapsed - lastStrongAt >= Math.max(0, coolSec) * 1000L;
    }

    /** 暂停宽限到期了没有。 */
    public static boolean graceOver(long nowElapsed, long pendingEndAt) {
        return pendingEndAt > 0L && nowElapsed >= pendingEndAt;
    }

    /** 这首曲子播得够不够久，太短（切歌/碎片）不算「一首听完」。 */
    public static boolean trackLongEnough(long trackMs, int debounceSec) {
        return trackMs >= Math.max(0, debounceSec) * 1000L;
    }

    public static boolean shouldResetAfterPause(long nowElapsed, long pausedSince, int pauseResetMin) {
        if (pausedSince <= 0L) return false;
        return nowElapsed - pausedSince >= Math.max(1, pauseResetMin) * 60000L;
    }

    public static long capDt(long dt, long maxMs) {
        if (dt < 0L) return 0L;
        return Math.min(dt, Math.max(0L, maxMs));
    }

    public static boolean doseOver(double weekDose, boolean child, int limitPct) {
        int limit = limitPct <= 0 ? 100 : limitPct;
        return DoseModel.dosePct(weekDose, child) >= limit;
    }
}
