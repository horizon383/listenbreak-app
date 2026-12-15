package com.dsh.listenbreak;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import org.json.JSONObject;

import java.util.List;

/** 每周一 09:00 的复盘：上一周耳机时长、剂量占用、提醒次数。 */
public final class WeeklyDigest {
    private static final int REQ = 31;

    private WeeklyDigest() {}

    public static void schedule(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            Intent i = new Intent(c, DigestReceiver.class);
            i.setAction("com.dsh.listenbreak.DIGEST");
            PendingIntent pi = PendingIntent.getBroadcast(c, REQ, i,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            long at = Weeks.nextMonday9am();
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else if (Build.VERSION.SDK_INT >= 23) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, at, pi);
            }
            Diagnostics.add("周报闹钟已排到 " + new java.text.SimpleDateFormat("MM-dd HH:mm",
                    java.util.Locale.US).format(new java.util.Date(at)));
        } catch (Throwable t) {
            Diagnostics.add("周报闹钟失败：" + t);
        }
    }

    /** 兜底：闹钟没触发时，周一 09:00 之后的第一次打开也会补发上一周的复盘。 */
    public static void maybeRun(Context c) {
        try {
            if (!Weeks.pastMonday9()) return;
            runPreviousWeek(c);
        } catch (Throwable t) {
            Diagnostics.add("周报兜底失败：" + t);
        }
    }

    /** 界面上「生成本周复盘」按钮：本周一到今天。 */
    public static void runCurrent(Context c) {
        try {
            long now = System.currentTimeMillis();
            send(c, Weeks.days(now), "本周听歌复盘");
            schedule(c);
        } catch (Throwable t) {
            Diagnostics.add("本周复盘生成失败：" + t);
        }
    }

    /** 周一 09:00 的周报：上一整周（周一到周日）。 */
    public static void runPreviousWeek(Context c) {
        try {
            long now = System.currentTimeMillis();
            String wk = Weeks.currentKey();
            if (wk.equals(Prefs.getString(c, Prefs.K_DIGEST_WEEK, ""))) return;
            List<String> days = Weeks.weekDays(Weeks.previousMondayStart(now));
            send(c, days, "上周听歌复盘");
            Prefs.putString(c, Prefs.K_DIGEST_WEEK, wk);
            schedule(c);
        } catch (Throwable t) {
            Diagnostics.add("上周复盘生成失败：" + t);
        }
    }

    private static void send(Context c, List<String> days, String title) {
        try {
            JSONObject hist = Prefs.history(c);
            long hp = 0L, sp = 0L, rem = 0L;
            double dose = 0.0;
            String bestDay = "";
            long bestHp = 0L;

            Engine e = Engine.peek();
            boolean live = e != null && e.isStarted();
            String today = Prefs.todayKey();
            for (int i = 0; i < days.size(); i++) {
                String k = days.get(i);
                boolean isToday = live && k.equals(today);
                long[] d = isToday ? e.snapshot() : Prefs.dayStats(hist, k);
                double dayDose = isToday ? e.todayDose() : Prefs.dayDose(hist, k);
                hp += d[0];
                sp += d[1];
                rem += d[2];
                dose += dayDose;
                if (d[0] > bestHp) {
                    bestHp = d[0];
                    bestDay = k;
                }
            }

            boolean child = Prefs.isChild(c);
            double pct = DoseModel.dosePct(dose, child);
            StringBuilder sb = new StringBuilder();
            sb.append("耳机 ").append(Util.fmtShort(hp))
                    .append("，外放 ").append(Util.fmtShort(sp)).append("。\n");
            sb.append("声剂量约占额度 ").append(Math.round(pct)).append("%");
            sb.append("（").append(child ? "儿童 75 dB" : "成人 80 dB").append(" 参照）。\n");
            sb.append("强提醒 ").append(rem).append(" 次");
            if (bestHp > 0 && bestDay.length() >= 5) {
                sb.append("；听得最多的是 ").append(bestDay.substring(5))
                        .append("，耳机 ").append(Util.fmtShort(bestHp));
            }
            sb.append("。\n\n");
            if (pct >= 100) {
                sb.append("这一周的额度已用完。接下来把音量降一档、每 ")
                        .append(Prefs.getInt(c, Prefs.K_TRIGGER, Prefs.DEF_TRIGGER))
                        .append(" 分钟左右歇 5–10 分钟。");
            } else if (pct >= 70) {
                sb.append("接近额度上限，接下来尽量换外放或少听。");
            } else {
                sb.append("保持得不错。音量能再低一点会更稳。");
            }
            Reminders.digest(c, title, sb.toString());
            Diagnostics.add("周报已发送（" + title + "，剂量 " + Math.round(pct) + "%）");
        } catch (Throwable t) {
            Diagnostics.add("周报生成失败：" + t);
        }
    }
}
