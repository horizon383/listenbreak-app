package com.dsh.listenbreak;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 所有提醒的呈现：弱通知、强卡片（悬浮窗 / 全屏页）、休息倒计时、周报、权限失效。 */
public final class Reminders {
    static final String CH_WATCH = "watch";
    static final String CH_WEAK = "weak";
    static final String CH_STRONG = "strong";
    static final String CH_REST = "rest";
    static final String CH_DIGEST = "digest";
    static final String CH_PERM = "perm";

    private static final int ID_WEAK = 1001;
    private static final int ID_STRONG = 1002;
    private static final int ID_BUDGET = 1003;
    private static final int ID_REST = 1004;
    private static final int ID_DIGEST = 1005;
    private static final int ID_PERM = 1006;
    private static final int ID_VOL = 1007;
    private static final int ID_WEEK = 1008;
    private static final int ID_SPBUDGET = 1009;

    private static WindowManager wm;
    private static View overlay;
    private static Ringtone ring;
    private static Vibrator vib;
    private static final Handler H = new Handler(Looper.getMainLooper());

    private Reminders() {}

    static NotificationManager nm(Context c) {
        return (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    static void ensureChannels(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager m = nm(c);
        if (m == null) return;
        m.createNotificationChannel(newLow(CH_WATCH, "监听状态", "常驻通知，表示听歇正在监听", false));
        NotificationChannel weak = new NotificationChannel(CH_WEAK, "轻提醒", NotificationManager.IMPORTANCE_DEFAULT);
        weak.setDescription("长曲、音量过高、每日时长等轻量提醒");
        weak.enableVibration(true);
        weak.setVibrationPattern(new long[]{0, 120});
        m.createNotificationChannel(weak);

        NotificationChannel strong = new NotificationChannel(CH_STRONG, "强提醒（该休息了）",
                NotificationManager.IMPORTANCE_HIGH);
        strong.setDescription("一轮听够之后的全屏提醒");
        strong.enableVibration(false);
        strong.setSound(null, null);
        strong.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        m.createNotificationChannel(strong);

        m.createNotificationChannel(newLow(CH_REST, "休息倒计时", "提醒后的安静休息计时", false));
        NotificationChannel digest = new NotificationChannel(CH_DIGEST, "每周复盘", NotificationManager.IMPORTANCE_DEFAULT);
        digest.setDescription("每周听歌与剂量总结");
        m.createNotificationChannel(digest);
        NotificationChannel perm = new NotificationChannel(CH_PERM, "权限失效提醒", NotificationManager.IMPORTANCE_DEFAULT);
        perm.setDescription("权限被关掉时提醒你恢复");
        m.createNotificationChannel(perm);
    }

    private static NotificationChannel newLow(String id, String name, String desc, boolean session) {
        NotificationChannel ch = new NotificationChannel(id, name, NotificationManager.IMPORTANCE_LOW);
        ch.setDescription(desc);
        ch.setShowBadge(false);
        return ch;
    }

    private static PendingIntent openApp(Context c) {
        Intent i = new Intent(c, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(c, 41, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void post(Context c, String ch, int id, String title, String text,
                             int priority, PendingIntent intent, boolean alert) {
        ensureChannels(c);
        Notification.Builder b = new Notification.Builder(c, ch)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setOnlyAlertOnce(!alert)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setPriority(priority)
                .setContentIntent(intent);
        if (alert) b.setDefaults(Notification.DEFAULT_ALL);
        try {
            NotificationManager m = nm(c);
            if (m != null) m.notify(id, b.build());
        } catch (Throwable t) {
            Diagnostics.add("通知失败：" + t);
        }
    }

    // ------------------------------------------------------------ 弱提醒
    // 这些入口可能从计时线程调用；统一转到主线程，再操作通知 / 悬浮窗 / 视图。

    private static void postUi(final Runnable r) {
        H.post(new Runnable() {
            @Override
            public void run() {
                try {
                    r.run();
                } catch (Throwable t) {
                    Diagnostics.add("提醒失败：" + t);
                }
            }
        });
    }

    static void weakTrack(final Context c, final Engine e) {
        postUi(new Runnable() {
            @Override
            public void run() {
                weakTrackNow(c.getApplicationContext(), e);
            }
        });
    }

    private static void weakTrackNow(Context c, Engine e) {
        String who = appName(e.curPkg);
        String title = "这首歌挺长的" + (who.length() > 0 ? "（" + who + "）" : "");
        int lng = Prefs.getInt(c, Prefs.K_LONG, Prefs.DEF_LONG);
        String dur = Prefs.getBool(c, Prefs.K_DEBUG, false)
                ? lng + " 秒" : lng + " 分钟";
        String body = "这一首已经唱了 " + dur + " 以上。长曲中间没有自然断点，最容易一口气听过头；"
                + "等它播完，我会提醒你歇一下。想现在就让耳朵安静一会儿也可以。";
        post(c, CH_WEAK, ID_WEAK, title, body, Notification.PRIORITY_DEFAULT, openApp(c), true);
    }

    static void volumeNag(final Context c, final int pct) {
        postUi(new Runnable() {
            @Override
            public void run() {
                volumeNagNow(c.getApplicationContext(), pct);
            }
        });
    }

    private static void volumeNagNow(Context c, int pct) {
        int hold = Prefs.getInt(c, Prefs.K_VOL_NAG_MIN, Prefs.DEF_VOL_NAG_MIN);
        String holdText = Prefs.getBool(c, Prefs.K_DEBUG, false)
                ? hold + " 秒" : hold + " 分钟";
        String body = "音量已经 " + pct + "%，持续了 " + holdText + "以上。降到 60% 以下"
                + "通常还听得清，但到达耳蜗的能量会小一个数量级。";
        post(c, CH_WEAK, ID_VOL, "音量有点高", body, Notification.PRIORITY_DEFAULT, openApp(c), true);
    }

    static void dailyBudget(final Context c, final Engine e) {
        postUi(new Runnable() {
            @Override
            public void run() {
                dailyBudgetNow(c.getApplicationContext(), e);
            }
        });
    }

    private static void dailyBudgetNow(Context c, Engine e) {
        int limit = Prefs.getInt(c, Prefs.K_HP_DAILY, Prefs.DEF_HP_DAILY);
        long[] s = e == null ? null : e.snapshot();
        int used = s == null ? 0 : (int) Math.round(s[0] / 60000.0);
        String body = "今天戴耳机已经 " + used + " 分钟，超过你设的参考上限 " + limit + " 分钟。"
                + "接下来可以换外放，或者让耳朵安静一会儿。";
        post(c, CH_WEAK, ID_BUDGET, "今天的耳机时间到参考上限了", body,
                Notification.PRIORITY_DEFAULT, openApp(c), true);
    }

    static void speakerBudget(final Context c, final Engine e) {
        postUi(new Runnable() {
            @Override
            public void run() {
                speakerBudgetNow(c.getApplicationContext(), e);
            }
        });
    }

    private static void speakerBudgetNow(Context c, Engine e) {
        int limit = Prefs.getInt(c, Prefs.K_SP_DAILY, Prefs.DEF_SP_DAILY);
        long[] s = e == null ? null : e.snapshot();
        int used = s == null ? 0 : (int) Math.round(s[1] / 60000.0);
        String body = "今天外放已经 " + used + " 分钟，超过你设的参考上限 " + limit + " 分钟。"
                + "外放也会让耳朵一直暴露在声音里，可以顺手把音量降一档。";
        post(c, CH_WEAK, ID_SPBUDGET, "今天的外放时间到参考上限了", body,
                Notification.PRIORITY_DEFAULT, openApp(c), true);
    }

    static void digest(final Context c, final String title, final String text) {
        postUi(new Runnable() {
            @Override
            public void run() {
                post(c.getApplicationContext(), CH_DIGEST, ID_DIGEST, title, text,
                        Notification.PRIORITY_DEFAULT, openApp(c.getApplicationContext()), true);
            }
        });
    }

    static void permLost(final Context c) {
        postUi(new Runnable() {
            @Override
            public void run() {
                Context app = c.getApplicationContext();
                Intent i = new Intent(app, OnboardingActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                PendingIntent pi = PendingIntent.getActivity(app, 42, i,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                post(app, CH_PERM, ID_PERM, "听歇失去通知使用权",
                        "没有它就读不到播放状态，所有提醒都会失效。点这里重新开启。",
                        Notification.PRIORITY_DEFAULT, pi, true);
            }
        });
    }

    // ------------------------------------------------------------ 强提醒

    static void strong(final Context c, final Engine e) {
        postUi(new Runnable() {
            @Override
            public void run() {
                showStrong(c.getApplicationContext(), e, "该让耳朵歇歇了", lead(e), body(e));
            }
        });
    }

    static void strongCustom(final Context c, final Engine e, final String title,
                             final String lead, final String body) {
        postUi(new Runnable() {
            @Override
            public void run() {
                showStrong(c.getApplicationContext(), e, title, lead, body);
            }
        });
    }

    static void weekLimit(final Context c, final Engine e) {
        postUi(new Runnable() {
            @Override
            public void run() {
                int pct = (int) Math.round(e == null ? 0 : e.weekDosePct());
                showStrong(c.getApplicationContext(), e, "本周额度用完了",
                        "本周声剂量已经到 " + pct + "%，按 WHO-ITU H.870 的参考额度算是用满了。",
                        "额度不是硬性红线，但再听就是超额暴露。\n\n"
                                + "接下来这周：能外放就外放；必须戴耳机时把音量降一档；"
                                + "每次听 40 分钟左右主动歇 5–10 分钟。\n\n"
                                + "顺带一提：耳鸣、耳闷、听不清高频，是比额度更该当回事的信号，别硬撑。");
            }
        });
    }

    private static void showStrong(Context c, Engine e, String title, String lead, String body) {
        ensureChannels(c);
        boolean screenOn = true;
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            screenOn = pm != null && pm.isInteractive();
        } catch (Throwable ignored) {
        }
        boolean overlayOk = false;
        try {
            overlayOk = Settings.canDrawOverlays(c);
        } catch (Throwable ignored) {
        }
        boolean silent = isSilentOrDnd(c);
        String finalBody = silent ? body + "\n\n（当前静音/勿扰：只振动，不响铃）" : body;
        if (overlayOk && screenOn) {
            showOverlay(c, e, title, lead, finalBody);
        } else {
            showStrongNotification(c, title, lead, finalBody);
        }
        soundVibrate(c, !silent || Prefs.getBool(c, Prefs.K_DND_FORCE, false));
    }

    private static void showStrongNotification(Context c, String title, String lead, String body) {
        Intent i = new Intent(c, ReminderActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        i.putExtra("title", title);
        i.putExtra("lead", lead);
        i.putExtra("body", body);
        PendingIntent pi = PendingIntent.getActivity(c, 43, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(c, CH_STRONG)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title)
                .setContentText(lead)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setPriority(Notification.PRIORITY_MAX)
                .setCategory(Notification.CATEGORY_ALARM)
                .setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setFullScreenIntent(pi, true)
                .setContentIntent(pi);
        try {
            NotificationManager m = nm(c);
            if (m != null) m.notify(ID_STRONG, b.build());
        } catch (Throwable t) {
            Diagnostics.add("强通知失败：" + t);
        }
    }

    private static void showOverlay(Context c, Engine e, String title, String lead, String body) {
        dismissOverlay();
        try {
            wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) {
                showStrongNotification(c, title, lead, body);
                return;
            }
            int type = Build.VERSION.SDK_INT >= 26
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    type,
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                            | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                            | WindowManager.LayoutParams.FLAG_DIM_BEHIND,
                    PixelFormat.TRANSLUCENT);
            lp.dimAmount = 0.65f;

            FrameLayout root = new FrameLayout(c);
            root.setBackgroundColor(0xE605080A);
            root.setClickable(true);
            LinearLayout card = buildCard(c, e, title, lead, body, new Runnable() {
                @Override
                public void run() {
                    dismissOverlay();
                }
            });
            FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.gravity = Gravity.CENTER;
            clp.leftMargin = Util.dp(c, 20);
            clp.rightMargin = Util.dp(c, 20);
            root.addView(card, clp);
            wm.addView(root, lp);
            overlay = root;
            root.setAlpha(0f);
            root.animate().alpha(1f).setDuration(140L).start();
            card.setScaleX(0.92f);
            card.setScaleY(0.92f);
            card.setAlpha(0f);
            card.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(240L)
                    .setInterpolator(new OvershootInterpolator(1.3f)).start();
            Diagnostics.add("强提醒：悬浮卡片");
        } catch (Throwable t) {
            Diagnostics.add("悬浮卡片失败：" + t);
            showStrongNotification(c, title, lead, body);
        }
    }

    static void dismissOverlay() {
        if (overlay != null && wm != null) {
            try {
                wm.removeView(overlay);
            } catch (Throwable ignored) {
            }
        }
        overlay = null;
        stopAlerts(null);
    }

    static void cancelStrong(Context c) {
        try {
            NotificationManager m = nm(c);
            if (m != null) m.cancel(ID_STRONG);
        } catch (Throwable ignored) {
        }
    }

    /** 强提醒卡片：悬浮层和 ReminderActivity 共用。 */
    static LinearLayout buildCard(Context c, Engine e, String title, String lead, String body,
                                  final Runnable onAck) {
        Ui u = Ui.dark(c);
        LinearLayout card = u.column();
        card.setPadding(u.dp(22), u.dp(24), u.dp(22), u.dp(18));
        card.setBackground(u.heroDrawable());

        LinearLayout head = u.row();
        head.addView(u.iconTile(R.drawable.ic_headset, u.accentSoft, u.accent, 38f));
        TextView tag = u.t("听歇 · 护耳提醒", 12f, u.accent, true);
        LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tagLp.leftMargin = u.dp(10);
        head.addView(tag, tagLp);
        card.addView(head);

        TextView t = u.t(title == null ? "该让耳朵歇歇了" : title, 26f, u.text, true);
        t.setLineSpacing(u.dp(2), 1f);
        card.addView(t, mAll(u, 0, 14, 0, 0));

        TextView l = u.t(lead == null ? lead(e) : lead, 15f, u.text, false);
        l.setLineSpacing(u.dp(4), 1f);
        card.addView(l, mAll(u, 0, 10, 0, 0));

        TextView b = u.t(body == null ? body(e) : body, 13f, u.sub, false);
        b.setLineSpacing(u.dp(4), 1f);
        card.addView(b, mAll(u, 0, 10, 0, 0));

        Button ok = u.primary("知道了，休息一下", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopAlerts(v.getContext());
                cancelStrong(v.getContext());
                if (onAck != null) onAck.run();
            }
        });
        card.addView(ok, mAll(u, 0, 18, 0, 0));

        if (Prefs.getBool(c, Prefs.K_SNOOZE_ENABLED, false)) {
            Button snooze = u.ghost("再听 10 分钟", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Prefs.putLong(v.getContext(), Prefs.K_SNOOZE_UNTIL,
                            System.currentTimeMillis() + 10L * 60000L);
                    Diagnostics.add("贪睡 10 分钟");
                    stopAlerts(v.getContext());
                    cancelStrong(v.getContext());
                    if (onAck != null) onAck.run();
                }
            });
            card.addView(snooze, mAll(u, 0, 8, 0, 0));
        }

        int cool = Prefs.getInt(c, Prefs.K_COOLDOWN, Prefs.DEF_COOLDOWN);
        TextView hint = u.t("安静休息 5–10 分钟，摘下耳机。" + cool + " 秒后重新计时。",
                12f, u.faint, false);
        hint.setGravity(Gravity.CENTER);
        card.addView(hint, mAll(u, 0, 14, 0, 0));
        return card;
    }

    private static LinearLayout.LayoutParams mAll(Ui u, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.leftMargin = u.dp(l);
        p.topMargin = u.dp(t);
        p.rightMargin = u.dp(r);
        p.bottomMargin = u.dp(b);
        return p;
    }

    private static String lead(Engine e) {
        if (e == null) return "到休息的时间了。";
        long[] s = e.snapshot();
        long min = Math.max(1L, s[3] / 60000L);
        return "这一轮已经听了 " + min + " 分钟。这首歌刚好唱完，现在放下耳机最省事。";
    }

    private static String body(Engine e) {
        StringBuilder sb = new StringBuilder();
        sb.append("WHO–ITU H.870 用「剂量」衡量风险：成人 80 dB × 每周 40 小时 = 100% 额度")
                .append("（儿童 75 dB × 40 小时）。单次连续别超过 60 分钟，每 45–60 分钟安静休息 5–10 分钟。")
                .append("\n\n毛细胞不会再生，噪声造成的损伤是累积的。");
        if (e != null) {
            int pct = (int) Math.round(e.weekDosePct());
            sb.append("\n\n本周已用额度约 ").append(pct).append("%");
            if (pct >= 100) sb.append("（已超额）");
            sb.append("。");
            long[] s = e.snapshot();
            long hp = s[0], sp = s[1];
            long today = (long) Math.round((hp + sp) / 60000.0);
            if (today > 0) {
                sb.append("今天已听 ").append(today).append(" 分钟");
                if (hp > 0) {
                    sb.append("，其中耳机约 ").append(Math.round(hp / 60000.0)).append(" 分钟");
                }
                sb.append("。");
            }
        }
        return sb.toString();
    }

    // ------------------------------------------------------------ 休息倒计时

    static void startRest(final Context c, final long durationMs) {
        postUi(new Runnable() {
            @Override
            public void run() {
                startRestNow(c.getApplicationContext(), durationMs);
            }
        });
    }

    private static void startRestNow(Context c, long durationMs) {
        ensureChannels(c);
        Notification.Builder b = new Notification.Builder(c, CH_REST)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("休息中")
                .setContentText("剩 " + fmt(durationMs) + "，让耳朵安静一会儿")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setContentIntent(openApp(c));
        try {
            NotificationManager m = nm(c);
            if (m != null) m.notify(ID_REST, b.build());
        } catch (Throwable t) {
            Diagnostics.add("休息通知失败：" + t);
        }
    }

    static void updateRest(final Context c, final long remainMs) {
        postUi(new Runnable() {
            @Override
            public void run() {
                updateRestNow(c.getApplicationContext(), remainMs);
            }
        });
    }

    private static void updateRestNow(Context c, long remainMs) {
        try {
            Notification.Builder b = new Notification.Builder(c, CH_REST)
                    .setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle("休息中")
                    .setContentText("剩 " + fmt(remainMs) + "，让耳朵安静一会儿")
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setShowWhen(false)
                    .setContentIntent(openApp(c));
            NotificationManager m = nm(c);
            if (m != null) m.notify(ID_REST, b.build());
        } catch (Throwable ignored) {
        }
    }

    static void cancelRest(final Context c) {
        postUi(new Runnable() {
            @Override
            public void run() {
                try {
                    NotificationManager m = nm(c.getApplicationContext());
                    if (m != null) m.cancel(ID_REST);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private static String fmt(long ms) {
        long s = Math.max(0L, ms / 1000L);
        return (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
    }

    // ------------------------------------------------------------ 声音与振动

    private static boolean isSilentOrDnd(Context c) {
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                if (am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) return true;
            }
            if (Build.VERSION.SDK_INT >= 23) {
                NotificationManager m = nm(c);
                if (m != null && m.getCurrentInterruptionFilter()
                        != NotificationManager.INTERRUPTION_FILTER_ALL) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    static void soundVibrate(Context c, boolean allowSound) {
        if (c == null) return;
        stopAlerts(null);
        if (allowSound) {
            try {
                Uri u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
                if (u == null) u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
                ring = RingtoneManager.getRingtone(c, u);
                if (ring != null) {
                    ring.setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build());
                    ring.play();
                    H.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (ring != null) {
                                try {
                                    ring.stop();
                                } catch (Throwable ignored) {
                                }
                                ring = null;
                            }
                        }
                    }, 12000L);
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            vib = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
            if (vib != null && vib.hasVibrator()) {
                long[] pattern = new long[]{0L, 500L, 250L, 500L, 250L, 700L};
                if (Build.VERSION.SDK_INT >= 26) {
                    vib.vibrate(VibrationEffect.createWaveform(pattern, -1));
                } else {
                    vib.vibrate(pattern, -1);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    static void stopAlerts(Context c) {
        if (ring != null) {
            try {
                ring.stop();
            } catch (Throwable ignored) {
            }
            ring = null;
        }
        if (vib != null) {
            try {
                vib.cancel();
            } catch (Throwable ignored) {
            }
        }
    }

    // ------------------------------------------------------------ 杂项

    static String appName(String pkg) {
        if (pkg == null) return "";
        if (pkg.contains("apple.android.music")) return "Apple Music";
        if (pkg.contains("netease") || pkg.contains("cloudmusic")) return "网易云音乐";
        if (pkg.contains("qqmusic") || pkg.contains("tencent.qqmusic")) return "QQ 音乐";
        if (pkg.contains("spotify")) return "Spotify";
        if (pkg.contains("auxio")) return "Auxio";
        if (pkg.contains("musicolet")) return "Musicolet";
        if (pkg.contains("vlc")) return "VLC";
        if (pkg.contains("retro")) return "Retro Music";
        if (pkg.contains("phonograph")) return "Phonograph";
        if (pkg.contains("gramophone")) return "Gramophone";
        if (pkg.contains("youtube")) return "YouTube Music";
        if (pkg.contains("poweramp")) return "Poweramp";
        if (pkg.contains("kugou")) return "酷狗音乐";
        if (pkg.contains("kuwo")) return "酷我音乐";
        if (pkg.contains("antennapod")) return "AntennaPod";
        return "";
    }

    private static LinearLayout.LayoutParams lp(int w, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.leftMargin = l;
        p.topMargin = t;
        p.rightMargin = r;
        p.bottomMargin = b;
        return p;
    }
}
