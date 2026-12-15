package com.dsh.listenbreak;

/** 纯逻辑单测（不依赖 Android）。运行：./build.sh --test */
public final class CoreTest {
    private static int pass;
    private static int fail;

    public static void main(String[] args) {
        // 1. 触发阈值
        ok(!Logic.shouldArm(39L * 60000L, 40), "39 分钟不进入待提醒");
        ok(Logic.shouldArm(40L * 60000L, 40), "40 分钟进入待提醒");
        ok(Logic.shouldArm(41L * 60000L, 40), "超过阈值也进入");

        // 2. 冷却
        ok(Logic.cooldownOk(100_000L, 0L, 60), "没提醒过可直接提醒");
        ok(!Logic.cooldownOk(100_000L, 95_000L, 60), "冷却内不重复提醒");
        ok(Logic.cooldownOk(200_000L, 95_000L, 60), "冷却结束可再提醒");

        // 3. 暂停宽限
        ok(!Logic.graceOver(1_000L, 2_000L), "宽限内不结束");
        ok(Logic.graceOver(2_000L, 2_000L), "宽限到点结束");
        ok(!Logic.graceOver(9_999L, 0L), "没有挂起时不结束");

        // 4. 短曲防抖
        ok(!Logic.trackLongEnough(15_000L, 20), "15 秒短曲不算一首");
        ok(Logic.trackLongEnough(20_000L, 20), "20 秒算一首");

        // 5. 中断清零
        ok(!Logic.shouldResetAfterPause(2L * 60000L, 1L * 60000L, 10), "暂停 1 分钟不清零");
        ok(Logic.shouldResetAfterPause(11L * 60000L, 0L + 1L, 10), "暂停 10 分钟以上清零");
        ok(!Logic.shouldResetAfterPause(11L * 60000L, 0L, 10), "没暂停过不清零");

        // 6. dt 上限
        ok(Logic.capDt(-5L, 60_000L) == 0L, "负 dt 归零");
        ok(Logic.capDt(70_000L, 60_000L) == 60_000L, "dt 上限 60s");
        ok(Logic.capDt(1_000L, 60_000L) == 1_000L, "正常 dt");

        // 7. 剂量公式（H.870）
        near(DoseModel.dosePct(DoseModel.dosePa2h(80, 40L * 3600_000L), false), 100.0, 0.5,
                "80 dB × 40 h = 100%");
        near(DoseModel.dosePct(DoseModel.dosePa2h(100, 24L * 60_000L), false), 100.0, 1.0,
                "100 dB × 24 min = 100%");
        near(DoseModel.dosePct(DoseModel.dosePa2h(95, 76L * 60_000L), false), 100.0, 1.0,
                "95 dB × 76 min ≈ 100%");
        near(DoseModel.dosePct(DoseModel.dosePa2h(75, 40L * 3600_000L), true), 99.2, 1.0,
                "儿童 75 dB × 40 h ≈ 100%（额度取 0.51 Pa²h）");
        near(DoseModel.dosePct(DoseModel.dosePa2h(80, 40L * 3600_000L), true), 313.7, 2.0,
                "同样 80 dB 在儿童模式下更严格");

        // 8. 报告里的 100 dB 16 min（核对：应为 24 min）
        double pct16 = DoseModel.dosePct(DoseModel.dosePa2h(100, 16L * 60_000L), false);
        ok(pct16 > 60 && pct16 < 75, "100 dB 16 min ≈ 67%，不是 100%");

        // 9. 音量 → dB
        near(DoseModel.dbFromVolume(100, 100, 95), 95.0, 0.01, "满音量 = 设定 dB");
        near(DoseModel.dbFromVolume(50, 100, 95), 89.0, 0.2, "半音量约 -6 dB");
        near(DoseModel.dbFromVolume(0, 100, 95), 0.0, 0.01, "静音记为 0 dB");
        near(DoseModel.dbFromVolume(50, 0, 95), 0.0, 0.01,
                "拿不到最大音量时按未知 0 dB，不能按满音量估算");

        // 10. 剩余时长
        near(DoseModel.minutesLeft(80, 0.8, false), 1200.0, 1.0,
                "剩 0.8 Pa²h 80 dB 还能听 20 小时");
        ok(DoseModel.minutesLeft(80, 1.6, false) == 0L, "额度用满没有剩余");

        // 11. 超额判断
        ok(Logic.doseOver(DoseModel.dosePa2h(85, 13L * 3600_000L), false, 100),
                "85 dB × 13 h 超过成人周额度");
        ok(!Logic.doseOver(DoseModel.dosePa2h(80, 10L * 3600_000L), false, 100),
                "80 dB × 10 h 未超额度");

        // 12. 日额度（周额度按一周七天平分，日可用同时受周剩余限制）
        near(DoseModel.dailyAllowancePa2h(false), 1.6 / 7.0, 1e-9,
                "成人日额度 = 周额度 / 7");
        near(DoseModel.dailyAllowancePa2h(true), 0.51 / 7.0, 1e-9,
                "儿童日额度 = 周额度 / 7");
        near(DoseModel.dailyDosePct(DoseModel.dailyAllowancePa2h(false), false), 100.0, 0.01,
                "用满日额度 = 100%");
        near(DoseModel.minutesLeftToday(80, 0.0, 0.0, false), 40.0 * 60.0 / 7.0, 1.0,
                "80 dB 一天的额度约 5 小时 43 分");
        ok(DoseModel.minutesLeftToday(80, 0.8, 0.8, false) == 0L,
                "今天用超日额度后当日剩余为 0，不按周剩余多算");
        near(DoseModel.minutesLeftToday(80, 0.0, 1.5, false), 150.0, 1.0,
                "周总额度不足时只按周剩余算（剩 0.1 Pa²h 约 150 分）");
        near(DoseModel.minutesLeftToday(95, 0.0, 0.0, false), 76.0 / 7.0, 0.5,
                "95 dB 一天的额度约 11 分钟");

        System.out.println();
        System.out.println("结果：通过 " + pass + " 条，失败 " + fail + " 条");
        if (fail > 0) System.exit(1);
    }

    private static void ok(boolean cond, String name) {
        if (cond) {
            pass++;
        } else {
            fail++;
            System.out.println("FAIL  " + name);
        }
    }

    private static void near(double actual, double expect, double tol, String name) {
        ok(Math.abs(actual - expect) <= tol,
                name + "（实际 " + String.format(java.util.Locale.US, "%.2f", actual)
                        + "，期望 " + String.format(java.util.Locale.US, "%.2f", expect) + "）");
    }
}
