package com.dsh.listenbreak;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.animation.ValueAnimator;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.view.Window;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;

/** 主界面：三个胶囊页签——概览 / 记录 / 设置。 */
public class MainActivity extends Activity {

    private static final String EXPORT_DIR = "Download/听歇/导出";

    private Ui ui;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean resumed;
    private int tab = 0;
    private int titleTaps;
    private int shownPct = -1;
    private boolean entranceShown;
    private boolean pauseShown;
    private FrameLayout mount;
    private FrameLayout content;
    /** 记录页最近 7 天列表的数据签名：只有显示内容变了才重建行视图。 */
    private String historySig = "";

    private String[] tabTitles = {"概览", "记录", "设置"};
    private String[] tabSubs = {"听到哪了，离休息还有多远", "这一周听得多不多", "规则、权限与排查"};

    private View[] pages = new View[3];
    private LinearLayout[] navItems = new LinearLayout[3];
    private ImageView[] navIcons = new ImageView[3];
    private TextView[] navLabels = new TextView[3];

    // 概览
    private LinearLayout bannerRow;
    private TextView tvBannerText, tvNowChip, tvTrack, tvRound, tvVol, btnPause;
    private TextView tvDosePct, tvLeft, tvLeftCap, tvDoseRef, tvTileHp, tvTileSp, tvTileRem;
    private TextView tvLegendUsed, tvLegendRemain;
    private TextView tvWeekTitle;
    private Ui.Bar weekBar;
    private Ui.Ring ringDose;
    private Ui.Wave wave;
    private Ui.Pulse welcomePulse;
    private LinearLayout welcomeCard;
    private boolean welcomeEntered;
    private boolean welcomeAutoHide;

    // 记录
    private TextView tvWeek, tvWeekSp, tvWeekRem, tvChartPeak;
    private BarsView bars;
    private View chartEmptyView;
    private LinearLayout histBox;

    // 设置
    private TextView tvPermStatus, tvDebugHint;
    private TextView tvRulesTiming, tvRulesStyle, tvRulesDose;

    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            try {
                refresh();
            } catch (Throwable t) {
                Diagnostics.add("刷新失败：" + t);
            }
            if (resumed) handler.postDelayed(this, 2000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ui = Ui.of(this);
        Ui.applyWindow(this, ui.dark, ui.bg);
        if (Prefs.getInt(this, Prefs.K_SCHEMA, 0) != 2) Prefs.putInt(this, Prefs.K_SCHEMA, 2);
        if (savedInstanceState != null) tab = savedInstanceState.getInt("tab", 0);
        mount = new FrameLayout(this);
        mount.setBackground(ui.background());
        setContentView(mount);
        mount.addView(buildUi(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        askNotificationPermission();
        if (!Prefs.getBool(this, Prefs.K_ONBOARDED, false)) {
            startActivity(new Intent(this, OnboardingActivity.class));
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        boot();
        refresh();
        if (!entranceShown) {
            entranceShown = true;
            final View page = pages[tab];
            page.post(new Runnable() {
                @Override
                public void run() {
                    page.setAlpha(0f);
                    page.setTranslationY(dp(12));
                    page.animate().alpha(1f).translationY(0f).setDuration(260L)
                            .setInterpolator(new DecelerateInterpolator()).start();
                }
            });
        }
        if (welcomeCard != null && Prefs.getBool(this, Prefs.K_ONBOARDED, false)
                && !welcomeEntered) {
            welcomeEntered = true;
            welcomeCard.setAlpha(0f);
            welcomeCard.setTranslationY(dp(10));
            welcomeCard.setScaleX(0.97f);
            welcomeCard.setScaleY(0.97f);
            welcomeCard.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                    .setDuration(460L).setInterpolator(Ui.emphasized()).start();
            if (ringDose != null) {
                ringDose.setAlpha(0f);
                ringDose.setScaleX(0.9f);
                ringDose.setScaleY(0.9f);
                ringDose.animate().alpha(1f).scaleX(1f).scaleY(1f)
                        .setStartDelay(140L).setDuration(520L)
                        .setInterpolator(Ui.emphasized()).start();
            }
            // 展示过一次就算完成首次引导，下次进来不再重复占位。
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    Prefs.putBool(MainActivity.this, Prefs.K_WELCOME_DONE, true);
                }
            }, 900L);
        }
        syncWelcomePulse();
        handler.postDelayed(refresher, 2000L);
    }

    @Override
    protected void onPause() {
        resumed = false;
        if (wave != null) wave.setActive(false);
        if (welcomePulse != null) welcomePulse.setActive(false);
        handler.removeCallbacks(refresher);
        super.onPause();
    }

    private void syncWelcomePulse() {
        if (welcomePulse == null) return;
        welcomePulse.setActive(resumed && tab == 0 && welcomeCard != null
                && Prefs.getBool(this, Prefs.K_ONBOARDED, false));
    }

    @Override
    public void onBackPressed() {
        if (tab != 0) switchTab(0);
        else super.onBackPressed();
    }

    private void boot() {
        try {
            if (Perms.allRequiredOn(this)) {
                if (!WatchService.isRunning()) WatchService.start(this);
                Engine.get(this).start();
                WeeklyDigest.schedule(this);
                WeeklyDigest.maybeRun(this);
            } else {
                Diagnostics.add("权限不全，暂不启动常驻监听");
            }
        } catch (Throwable t) {
            Diagnostics.add("启动失败：" + t);
        }
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        refresh();
    }

    // ================================================================ 框架

    private View buildUi() {
        LinearLayout root = ui.column();
        root.setBackground(ui.background());

        content = new FrameLayout(this);
        pages = new View[3];
        // 首屏只构建当前页签；记录页 / 设置页第一次切到时再建，降低冷启动和换主题的开销。
        ensurePage(tab);
        root.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout navWrap = ui.column();
        navWrap.setPadding(dp(16), dp(4), dp(16), dp(14));
        LinearLayout nav = ui.row();
        nav.setBackground(ui.navDrawable());
        nav.setPadding(dp(6), dp(6), dp(6), dp(6));
        String[] labels = {"概览", "记录", "设置"};
        int[] icons = {R.drawable.ic_home, R.drawable.ic_chart, R.drawable.ic_gear};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout item = ui.column();
            item.setGravity(Gravity.CENTER);
            item.setPadding(dp(8), dp(8), dp(8), dp(8));
            navIcons[i] = ui.icon(icons[i], ui.sub, 22f);
            item.addView(navIcons[i]);
            navLabels[i] = ui.t(labels[i], 11f, ui.sub, true);
            item.addView(navLabels[i], m(0, 4, 0, 0));
            item.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchTab(idx);
                }
            });
            navItems[i] = item;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            nav.addView(item, lp);
        }
        navWrap.addView(nav);
        root.addView(navWrap);
        updateNav();
        return root;
    }

    /** 按需构建某一页签的视图；已构建过则直接返回。 */
    private void ensurePage(int i) {
        if (pages[i] != null) return;
        View page;
        if (i == 0) {
            page = pageShell(buildOverview(), tabTitles[0], tabSubs[0]);
        } else if (i == 1) {
            page = pageShell(buildHistory(), tabTitles[1], tabSubs[1]);
        } else {
            page = pageShell(buildSettings(), tabTitles[2], tabSubs[2]);
        }
        pages[i] = page;
        page.setVisibility(i == tab ? View.VISIBLE : View.GONE);
        content.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void switchTab(int i) {
        if (i == tab) {
            updateNav();
            return;
        }
        final int oldIdx = tab;
        ensurePage(i);
        tab = i;
        final View next = pages[i];
        final View prev = pages[oldIdx];
        next.setVisibility(View.VISIBLE);
        next.setAlpha(0f);
        next.setTranslationY(dp(14));
        next.animate().alpha(1f).translationY(0f).setDuration(240L)
                .setInterpolator(new DecelerateInterpolator()).start();
        prev.animate().alpha(0f).setDuration(140L)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (tab != oldIdx) {
                            prev.setVisibility(View.GONE);
                            prev.setAlpha(1f);
                            prev.setTranslationY(0f);
                        }
                    }
                }).start();
        updateNav();
        ui.pulse(navIcons[i]);
        refresh();
        syncWelcomePulse();
    }

    /** 每一页自带标题：标题和页面内容在同一个视图里，一起淡入、一起上移。 */
    private View pageShell(LinearLayout body, String title, String sub) {
        LinearLayout page = ui.column();
        page.setBackground(ui.background());

        LinearLayout header = ui.column();
        header.setPadding(dp(18), dp(22), dp(18), dp(6));
        TextView t = ui.title(title);
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                titleTaps++;
                if (titleTaps >= 7) {
                    titleTaps = 0;
                    boolean on = !Prefs.getBool(MainActivity.this, Prefs.K_DEBUG, false);
                    Prefs.putBool(MainActivity.this, Prefs.K_DEBUG, on);
                    toast(on ? "调试模式：阈值按秒计" : "调试模式已关闭");
                    refresh();
                }
            }
        });
        header.addView(t);
        header.addView(ui.t(sub, 13f, ui.sub, false), m(0, 6, 0, 0));
        page.addView(header);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.addView(body);
        page.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return page;
    }

    private void updateNav() {
        for (int i = 0; i < 3; i++) {
            boolean on = i == tab;
            navItems[i].setBackground(on ? ui.ripple(ui.accentSoft, 24) : ui.rippleMask(24));
            navIcons[i].setColorFilter(on ? ui.accent : ui.sub);
            navLabels[i].setTextColor(on ? ui.accent : ui.sub);
        }
    }

    // ================================================================ 概览页

    private LinearLayout buildOverview() {
        LinearLayout p = pageColumn();
        shownPct = -1;
        welcomeCard = null;
        welcomePulse = null;

        bannerRow = ui.row();
        bannerRow.setBackground(ui.ripple(ui.warnSoft, 22));
        bannerRow.setPadding(dp(14), dp(12), dp(12), dp(12));
        bannerRow.addView(ui.icon(R.drawable.ic_warning, ui.warn, 19f));
        tvBannerText = ui.t("", 13f, ui.text, false);
        tvBannerText.setLineSpacing(dp(2), 1f);
        bannerRow.addView(tvBannerText, wm(1, 10, 0, 6, 0));
        bannerRow.addView(ui.icon(R.drawable.ic_chevron, ui.sub, 20f));
        bannerRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, OnboardingActivity.class));
            }
        });
        p.addView(bannerRow, m(0, 0, 0, 12));

        // 第一次用：一张带呼吸光圈的引导卡，避免空页面。
        boolean hasUsage = hasAnyUsage();
        if (!Prefs.getBool(this, Prefs.K_WELCOME_DONE, false)) {
            addWelcomeCard(p, hasUsage);
        }

        // 现在：雾面绿黑主卡
        LinearLayout now = ui.column();
        now.setBackground(ui.heroDrawable());
        now.setPadding(dp(20), dp(20), dp(20), dp(18));
        LinearLayout r1 = ui.row();
        r1.addView(ui.section("现在"), wm(1, 0, 0, 0, 0));
        tvNowChip = ui.t("监听中", 12f, ui.accent, true);
        tvNowChip.setPadding(dp(10), dp(5), dp(10), dp(5));
        tvNowChip.setBackground(ui.round(ui.accentSoft, 99));
        r1.addView(tvNowChip);
        now.addView(r1);

        tvTrack = ui.t("没有在放音乐", 27f, ui.text, true);
        tvTrack.setLineSpacing(dp(2), 1f);
        now.addView(tvTrack, m(0, 14, 0, 0));

        LinearLayout liveRow = ui.row();
        wave = ui.wave();
        liveRow.addView(wave);
        tvRound = ui.t("", 13f, ui.sub, false);
        liveRow.addView(tvRound, wm(1, 10, 0, 0, 0));
        now.addView(liveRow, m(0, 12, 0, 0));

        LinearLayout volRow = ui.row();
        volRow.addView(ui.icon(R.drawable.ic_volume, ui.faint, 15f));
        tvVol = ui.t("", 12f, ui.faint, false);
        volRow.addView(tvVol, m(6, 0, 0, 0));
        now.addView(volRow, m(0, 8, 0, 0));

        LinearLayout act = ui.row();
        btnPause = ui.primary("暂停提醒 1 小时", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                togglePause();
            }
        });
        act.addView(btnPause, wt(1));
        Button exp = ui.ghost("记一次暴露", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickScene();
            }
        });
        act.addView(exp, wtLeft(1, 10));
        now.addView(act, m(0, 16, 0, 0));
        p.addView(now, m(0, 0, 0, 12));

        // 今天的额度：主数字是今天还能听；本周总额度收在卡片里
        LinearLayout dose = ui.card();
        dose.setPadding(dp(20), dp(18), dp(20), dp(18));
        LinearLayout dRow = ui.row();
        FrameLayout ringWrap = new FrameLayout(this);
        ringDose = ui.ring();
        ringWrap.addView(ringDose, new FrameLayout.LayoutParams(dp(128), dp(128)));
        LinearLayout center = ui.column();
        center.setGravity(Gravity.CENTER);
        tvDosePct = ui.t("—", 33f, ui.text, true);
        tvDosePct.setGravity(Gravity.CENTER);
        center.addView(tvDosePct, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams capLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        capLp.topMargin = dp(3);
        center.addView(ui.t("今日可用", 11f, ui.sub, false), capLp);
        ringWrap.addView(center, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        dRow.addView(ringWrap);

        LinearLayout right = ui.column();
        right.addView(ui.section("今天的额度"));
        tvLeftCap = ui.t("按当前音量还能听", 12f, ui.sub, false);
        right.addView(tvLeftCap, m(0, 9, 0, 0));
        tvLeft = ui.t("", 20f, ui.text, true);
        tvLeft.setLineSpacing(dp(2), 1f);
        right.addView(tvLeft, m(0, 4, 0, 0));
        tvDoseRef = ui.t("", 12f, ui.accent, false);
        right.addView(tvDoseRef, m(0, 10, 0, 0));
        dRow.addView(right, wm(1, 16, 0, 0, 0));
        dose.addView(dRow);

        LinearLayout legend = ui.row();
        tvLegendUsed = ui.t("", 12f, ui.warn, true);
        legend.addView(tvLegendUsed);
        tvLegendRemain = ui.t("", 12f, ui.accent, true);
        legend.addView(tvLegendRemain, m(12, 0, 0, 0));
        dose.addView(legend, m(0, 14, 0, 0));

        LinearLayout weekBox = ui.column();
        weekBox.setBackground(ui.stroke(ui.surface2, ui.line, 18f));
        weekBox.setPadding(dp(14), dp(12), dp(14), dp(13));
        tvWeekTitle = ui.t("本周总额度", 12f, ui.sub, true);
        weekBox.addView(tvWeekTitle);
        weekBar = ui.bar();
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(8));
        wlp.topMargin = dp(10);
        weekBox.addView(weekBar, wlp);
        dose.addView(weekBox, m(0, 14, 0, 0));

        TextView foot = ui.t("日额度 = 周总额度 ÷ 7；提醒与累计上限仍按周总额度。"
                + "音量按媒体音量条估算，不是声级计。", 12f, ui.sub, false);
        foot.setLineSpacing(dp(2), 1f);
        dose.addView(foot, m(0, 10, 0, 0));
        p.addView(dose, m(0, 0, 0, 12));

        // 今日三格：一张卡里三列
        LinearLayout today = ui.card();
        today.setPadding(dp(20), dp(17), dp(20), dp(17));
        today.addView(ui.section("今天"));
        LinearLayout cols = ui.row();
        cols.addView(statColumn(R.drawable.ic_headset, "耳机", 0), wm(1, 0, 0, 0, 0));
        cols.addView(vDivider());
        cols.addView(statColumn(R.drawable.ic_volume, "外放", 1), wm(1, 0, 0, 0, 0));
        cols.addView(vDivider());
        cols.addView(statColumn(R.drawable.ic_clock, "提醒", 2), wm(1, 0, 0, 0, 0));
        today.addView(cols, m(0, 14, 0, 0));
        p.addView(today, m(0, 0, 0, 12));

        return p;
    }

    private boolean hasAnyUsage() {
        try {
            synchronized (Prefs.class) {
                org.json.JSONObject hist = Prefs.history(this);
                java.util.Iterator<String> it = hist.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    long[] d = Prefs.dayStats(hist, k);
                    if (d[0] > 0 || d[1] > 0 || d[2] > 0 || Prefs.dayDose(hist, k) > 0) return true;
                }
            }
        } catch (Throwable ignored) {
        }
        Engine e = Engine.peek();
        if (e != null) {
            long[] s = e.snapshot();
            if (s[0] > 0 || s[1] > 0 || s[2] > 0 || s[3] > 0) return true;
        }
        return false;
    }

    private void addWelcomeCard(LinearLayout p, boolean hasUsage) {
        welcomeAutoHide = !hasUsage;
        int trigger = Prefs.getInt(this, Prefs.K_TRIGGER, Prefs.DEF_TRIGGER);
        LinearLayout card = ui.card();
        card.setPadding(dp(18), dp(18), dp(18), dp(14));
        LinearLayout row = ui.row();
        welcomePulse = ui.pulse(R.drawable.ic_headset);
        welcomePulse.setActive(Prefs.getBool(this, Prefs.K_ONBOARDED, false));
        row.addView(welcomePulse);
        LinearLayout col = ui.column();
        col.addView(ui.section(hasUsage ? "护耳小提示" : "欢迎使用听歇"));
        col.addView(ui.t(hasUsage ? "听满 " + trigger + " 分钟，记得歇一会儿" : "播一首歌，开始第一轮",
                18f, ui.text, true), m(0, 6, 0, 0));
        row.addView(col, wm(1, 12, 0, 0, 0));
        card.addView(row);

        TextView body = ui.t("戴上耳机播放音乐，听满 " + trigger
                + " 分钟我会提醒你歇一会儿。", 13f, ui.sub, false);
        body.setLineSpacing(dp(3), 1f);
        card.addView(body, m(0, 12, 0, 0));

        LinearLayout foot = ui.row();
        foot.addView(ui.t("不录音 · 只看播放状态和音量", 12f, ui.sub, false),
                wm(1, 0, 0, 0, 0));
        TextView ok = ui.t("知道了", 13f, ui.accent, true);
        ok.setPadding(dp(12), dp(6), dp(6), dp(6));
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideWelcome();
            }
        });
        foot.addView(ok);
        card.addView(foot, m(0, 10, 0, 0));

        welcomeCard = card;
        p.addView(welcomeCard, m(0, 0, 0, 12));
    }

    /** 第一次引导：点了知道了或开始有记录后收起。 */
    private void hideWelcome() {
        Prefs.putBool(this, Prefs.K_WELCOME_DONE, true);
        final LinearLayout card = welcomeCard;
        welcomeCard = null;
        if (welcomePulse != null) {
            welcomePulse.setActive(false);
            welcomePulse = null;
        }
        if (card == null) return;
        card.animate().alpha(0f).translationY(-dp(6)).setDuration(180L)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (card.getParent() instanceof ViewGroup) {
                            ((ViewGroup) card.getParent()).removeView(card);
                        }
                    }
                }).start();
    }

    private LinearLayout statColumn(int iconRes, String label, int which) {
        LinearLayout t = ui.column();
        LinearLayout head = ui.row();
        head.addView(ui.icon(iconRes, ui.sub, 14f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(6);
        head.addView(ui.t(label, 11f, ui.sub, false), lp);
        t.addView(head);
        TextView v = ui.t("0", 21f, ui.text, true);
        t.addView(v, m(0, 8, 0, 0));
        if (which == 0) tvTileHp = v;
        else if (which == 1) tvTileSp = v;
        else tvTileRem = v;
        return t;
    }

    private View vDivider() {
        View v = new View(this);
        v.setBackgroundColor(ui.line);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                Math.max(1, dp(1)), dp(36));
        lp.leftMargin = dp(10);
        lp.rightMargin = dp(10);
        v.setLayoutParams(lp);
        return v;
    }

    // ================================================================ 记录页

    private LinearLayout buildHistory() {
        LinearLayout p = pageColumn();
        historySig = "";

        LinearLayout recap = ui.card();
        LinearLayout recapHead = ui.row();
        recapHead.addView(ui.section("本周复盘"), wm(1, 0, 0, 0, 0));
        recapHead.addView(ui.t("周一至今", 11f, ui.faint, false));
        recap.addView(recapHead);
        LinearLayout r = ui.row();
        LinearLayout c1 = ui.column();
        c1.addView(ui.t("耳机", 11f, ui.sub, false));
        tvWeek = ui.t("0 分", 19f, ui.text, true);
        c1.addView(tvWeek, m(0, 7, 0, 0));
        r.addView(c1, wm(1, 0, 0, 0, 0));
        r.addView(vDivider());
        LinearLayout c2 = ui.column();
        c2.addView(ui.t("外放", 11f, ui.sub, false));
        tvWeekSp = ui.t("0 分", 19f, ui.text, true);
        c2.addView(tvWeekSp, m(0, 7, 0, 0));
        r.addView(c2, wm(1, 0, 0, 0, 0));
        r.addView(vDivider());
        LinearLayout c3 = ui.column();
        c3.addView(ui.t("提醒", 11f, ui.sub, false));
        tvWeekRem = ui.t("0 次", 19f, ui.text, true);
        c3.addView(tvWeekRem, m(0, 7, 0, 0));
        r.addView(c3, wm(1, 0, 0, 0, 0));
        recap.addView(r, m(0, 15, 0, 0));
        p.addView(recap, m(0, 0, 0, 12));

        LinearLayout chart = ui.card();
        LinearLayout ch = ui.row();
        ch.addView(ui.section("近 30 天"), wm(1, 0, 0, 0, 0));
        tvChartPeak = ui.t("", 12f, ui.accent, true);
        ch.addView(tvChartPeak);
        chart.addView(ch);
        FrameLayout chartBox = new FrameLayout(this);
        bars = new BarsView(this);
        chartBox.addView(bars, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        chartEmptyView = emptyHint(R.drawable.ic_chart, "还没有剂量曲线",
                "播一首歌，这里会出现最近 30 天的柱状记录");
        chartEmptyView.setVisibility(View.GONE);
        FrameLayout.LayoutParams elp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        chartBox.addView(chartEmptyView, elp);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(104));
        blp.topMargin = dp(18);
        blp.bottomMargin = dp(12);
        chart.addView(chartBox, blp);
        chart.addView(ui.t("柱高 = 当天剂量占周额度的百分比", 12f, ui.sub, false));
        p.addView(chart, m(0, 0, 0, 12));

        LinearLayout list = ui.card();
        list.addView(ui.section("最近 7 天"));
        histBox = ui.column();
        list.addView(histBox, m(0, 8, 0, 0));
        p.addView(list, m(0, 0, 0, 12));

        LinearLayout act = ui.row();
        act.addView(ui.ghost("导出 CSV", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exportCsv();
            }
        }), wt(1));
        act.addView(ui.ghost("生成本周复盘", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                WeeklyDigest.runCurrent(MainActivity.this);
                toast("已生成周报通知");
            }
        }), wt(1));
        p.addView(act, m(0, 0, 0, 12));

        LinearLayout ex = ui.card();
        LinearLayout exHead = ui.row();
        exHead.addView(ui.iconTile(R.drawable.ic_volume, ui.accentSoft, ui.accent, 36f));
        LinearLayout exTitle = ui.column();
        exTitle.addView(ui.t("手机之外的暴露", 16f, ui.text, true));
        exTitle.addView(ui.t("演唱会、夜店、KTV、摩托风噪", 12f, ui.sub, false), m(0, 3, 0, 0));
        exHead.addView(exTitle, wm(1, 12, 0, 0, 0));
        ex.addView(exHead);
        ex.addView(ui.t("一次可能顶好几天的额度。这里手动记一笔，会算进本周剂量。",
                13f, ui.sub, false), m(0, 12, 0, 0));
        ex.addView(ui.primary("记一次暴露", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickScene();
            }
        }), m(0, 14, 0, 0));
        p.addView(ex, m(0, 0, 0, 12));

        return p;
    }

    // ================================================================ 设置页

    private LinearLayout buildSettings() {
        LinearLayout p = pageColumn();

        LinearLayout perm = ui.card();
        perm.addView(ui.section("权限与排查"));
        tvPermStatus = ui.t("", 12f, ui.sub, false);
        perm.addView(settingRow(ui.iconTile(R.drawable.ic_shield, ui.accentSoft, ui.accent, 42f),
                "权限引导", tvPermStatus, new Runnable() {
                    @Override
                    public void run() {
                        startActivity(new Intent(MainActivity.this, OnboardingActivity.class));
                    }
                }), m(0, 14, 0, 0));
        perm.addView(ui.divider());
        perm.addView(settingRow(ui.iconTile(R.drawable.ic_gear, ui.surface2, ui.sub, 42f),
                "自检页", ui.t("运行状态、心跳、剂量、最近事件", 12f, ui.sub, false),
                new Runnable() {
                    @Override
                    public void run() {
                        startActivity(new Intent(MainActivity.this, SelfCheckActivity.class));
                    }
                }));
        p.addView(perm, m(0, 0, 0, 12));

        // 外观
        sectionTitle(p, "外观");
        LinearLayout themes = ui.row();
        themes.setBackground(ui.stroke(ui.surface2, ui.border, 22));
        themes.setPadding(dp(4), dp(4), dp(4), dp(4));
        String[] names = {"深色", "跟随系统", "浅色"};
        String[] vals = {"dark", "system", "light"};
        String cur = Prefs.getString(this, Prefs.K_THEME, "dark");
        for (int i = 0; i < 3; i++) {
            final String v = vals[i];
            boolean on = v.equals(cur);
            TextView chip = ui.t(names[i], 13f, on ? ui.accentInk : ui.sub, true);
            chip.setGravity(Gravity.CENTER);
            chip.setBackground(ui.round(on ? ui.accent : 0x00000000, 18));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    switchTheme(v);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
            if (i > 0) lp.leftMargin = dp(4);
            themes.addView(chip, lp);
        }
        p.addView(themes, m(0, 0, 0, 14));

        // 提醒与剂量：主页只留三条摘要，详细项收进弹层。
        sectionTitle(p, "提醒与剂量");
        LinearLayout rules = ui.card();
        tvRulesTiming = ui.t("", 12f, ui.sub, false);
        rules.addView(settingRow(ui.iconTile(R.drawable.ic_clock, ui.accentSoft, ui.accent, 42f),
                "提醒时机", tvRulesTiming, new Runnable() {
                    @Override
                    public void run() {
                        openTimingSheet();
                    }
                }));
        rules.addView(ui.divider());
        tvRulesStyle = ui.t("", 12f, ui.sub, false);
        rules.addView(settingRow(ui.iconTile(R.drawable.ic_shield, ui.surface2, ui.sub, 42f),
                "提醒方式", tvRulesStyle, new Runnable() {
                    @Override
                    public void run() {
                        openStyleSheet();
                    }
                }));
        rules.addView(ui.divider());
        tvRulesDose = ui.t("", 12f, ui.sub, false);
        rules.addView(settingRow(ui.iconTile(R.drawable.ic_volume, ui.surface2, ui.sub, 42f),
                "剂量与音量", tvRulesDose, new Runnable() {
                    @Override
                    public void run() {
                        openDoseSheet();
                    }
                }));
        p.addView(rules, m(0, 0, 0, 8));
        tvDebugHint = ui.t("调试模式开着：提醒阈值里的分钟会按秒计时。", 12f, ui.warn, false);
        p.addView(tvDebugHint, m(4, 2, 0, 10));

        sectionTitle(p, "工具");
        LinearLayout tools = ui.card();
        tools.addView(settingRow(ui.iconTile(R.drawable.ic_warning, ui.warnSoft, ui.warn, 42f),
                "测试强提醒", ui.t("立即弹一张强提醒卡片", 12f, ui.sub, false),
                new Runnable() {
                    @Override
                    public void run() {
                        startActivity(new Intent(MainActivity.this, ReminderActivity.class));
                    }
                }));
        tools.addView(ui.divider());
        tools.addView(settingRow(ui.iconTile(R.drawable.ic_volume, ui.surface2, ui.sub, 42f),
                "测试弱提醒", ui.t("发一条弱提醒通知", 12f, ui.sub, false),
                new Runnable() {
                    @Override
                    public void run() {
                        Reminders.weakTrack(MainActivity.this, Engine.get(MainActivity.this));
                    }
                }));
        tools.addView(ui.divider());
        tools.addView(settingRow(ui.iconTile(R.drawable.ic_clock, ui.surface2, ui.sub, 42f),
                "重置今日统计", ui.t("只清今天，历史保留", 12f, ui.sub, false),
                new Runnable() {
                    @Override
                    public void run() {
                        Engine e = Engine.peek();
                        if (e != null && e.isStarted()) e.resetTodayNow();
                        else resetTodayPrefs();
                        toast("今日统计已清零");
                        refresh();
                    }
                }));
        p.addView(tools, m(0, 0, 0, 14));

        // 就医提醒
        LinearLayout red = ui.card();
        LinearLayout redHead = ui.row();
        redHead.addView(ui.iconTile(R.drawable.ic_warning, ui.warnSoft, ui.warn, 38f));
        LinearLayout redTitleBox = ui.column();
        redTitleBox.addView(ui.t("出现这些，先去看医生", 16f, ui.warn, true));
        redTitleBox.addView(ui.t("突发性耳聋是耳科急症", 12f, ui.sub, false), m(0, 3, 0, 0));
        redHead.addView(redTitleBox, wm(1, 12, 0, 0, 0));
        red.addView(redHead);
        red.addView(ui.body("① 突然听不清（尤其单侧）　② 耳鸣持续不消　③ 耳闷、耳胀、堵塞感　④ 眩晕或走路不稳\n\n"
                + "越早治疗预后越好，别「观察几天」。毛细胞不会再生。"), m(0, 12, 0, 0));
        p.addView(red, m(0, 0, 0, 12));

        // 依据
        LinearLayout sci = ui.card();
        sci.addView(ui.section("依据"));
        sci.addView(ui.body("WHO–ITU H.870：成人 80 dB × 每周 40 小时 = 100% 额度，儿童 75 dB × 40 小时。"
                + "单次连续不超过 60 分钟，每 45–60 分钟休息 5–10 分钟。\n"
                + "NIOSH：85 dBA 每天 8 小时，每 +3 dB 安全时长减半。"), m(0, 8, 0, 0));
        p.addView(sci, m(0, 0, 0, 12));

        TextView ver = ui.t("听歇 0.4.1 · 本地构建，不联网", 12f, ui.faint, false);
        ver.setGravity(Gravity.CENTER_HORIZONTAL);
        p.addView(ver, m(0, 8, 0, 0));

        return p;
    }

    private void sectionTitle(LinearLayout p, String s) {
        p.addView(ui.section(s), m(4, 2, 0, 8));
    }

    private LinearLayout settingRow(LinearLayout tile, String title, TextView subtitle, final Runnable onClick) {
        LinearLayout row = ui.row();
        row.setBackground(ui.rippleMask(18));
        row.setPadding(dp(4), dp(4), dp(4), dp(4));
        row.addView(tile);
        LinearLayout col = ui.column();
        col.addView(ui.t(title, 16f, ui.text, true));
        col.addView(subtitle, m(0, 3, 0, 0));
        row.addView(col, wm(1, 12, 0, 8, 0));
        row.addView(ui.icon(R.drawable.ic_chevron, ui.faint, 20f));
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onClick.run();
            }
        });
        return row;
    }

    private EditText numRow(LinearLayout card, String label, int value, String unit) {
        LinearLayout row = ui.row();
        row.addView(ui.t(label, 15f, ui.text, false), wm(1, 0, 0, 0, 0));
        EditText e = ui.numberInput(value, 60);
        row.addView(e);
        row.addView(ui.t(unit, 12f, ui.sub, false), m(6, 0, 0, 0));
        card.addView(row, m(0, 10, 0, 10));
        card.addView(ui.divider());
        return e;
    }

    private Switch switchRow(LinearLayout card, String label, String hint, boolean checked) {
        LinearLayout row = ui.row();
        LinearLayout col = ui.column();
        col.addView(ui.t(label, 15f, ui.text, false));
        if (hint != null) col.addView(ui.t(hint, 12f, ui.sub, false), m(0, 3, 0, 0));
        row.addView(col, wm(1, 0, 8, 0, 0));
        Switch s = new Switch(this);
        s.setChecked(checked);
        ui.styleSwitch(s);
        row.addView(s);
        card.addView(row, m(0, 10, 0, 10));
        card.addView(ui.divider());
        return s;
    }

    // ================================================================ 刷新

    /** 只刷新当前可见页签；隐藏页不白算、不重建视图，切页时再刷新。 */
    private void refresh() {
        if (tab == 0 && pages[0] != null) {
            refreshOverview();
        } else if (tab == 1 && pages[1] != null) {
            refreshHistoryPage();
        } else if (tab == 2 && pages[2] != null) {
            refreshSettingsPage();
        }
    }

    /** 文本没变就不调用 setText，省掉重复的 measure/layout/draw。 */
    private static void setText(TextView tv, CharSequence s) {
        if (tv == null) return;
        CharSequence cur = tv.getText();
        if (cur != null && cur.length() == s.length() && cur.toString().equals(s.toString())) return;
        tv.setText(s);
    }

    private void refreshSettingsPage() {
        int missing = Perms.missingRequired(this);
        if (missing == 0) {
            setText(tvPermStatus, "全部就绪");
            tvPermStatus.setTextColor(ui.sub);
        } else {
            setText(tvPermStatus, "缺 " + missing + " 项必需权限");
            tvPermStatus.setTextColor(ui.warn);
        }
        if (tvDebugHint != null) {
            tvDebugHint.setVisibility(Prefs.getBool(this, Prefs.K_DEBUG, false)
                    ? View.VISIBLE : View.GONE);
        }
        refreshRuleSummaries();
    }

    private void refreshOverview() {
        // 权限横幅
        int missing = Perms.missingRequired(this);
        if (missing == 0) {
            if (bannerRow.getVisibility() != View.GONE) bannerRow.setVisibility(View.GONE);
        } else {
            if (bannerRow.getVisibility() != View.VISIBLE) bannerRow.setVisibility(View.VISIBLE);
            setText(tvBannerText, "还有 " + missing + " 项必需权限没开（"
                    + Perms.firstMissingTitle(this) + " 等），点这里去开。没开的话提醒会失效。");
        }

        Engine e = Engine.peek();
        boolean started = e != null && e.isStarted();
        long[] s = e != null ? e.snapshot() : prefsToday();

        // 现在
        boolean live = MusicListenerService.isLive();
        boolean ok = started && live;
        setText(tvNowChip, ok ? "监听中" : "未连接");
        tvNowChip.setTextColor(ok ? ui.accent : ui.warn);
        tvNowChip.setBackground(ui.round(ok ? ui.accentSoft : ui.surface2, 99));

        boolean playing = started && e.isPlayingNow() && e.currentTrack().length() > 0;
        if (wave != null) wave.setActive(playing);
        if (playing) {
            setText(tvTrack, e.currentTrack());
            tvTrack.setTextColor(ui.text);
        } else if (started) {
            setText(tvTrack, "没有在放音乐");
            tvTrack.setTextColor(ui.sub);
        } else {
            setText(tvTrack, "监听未连接");
            tvTrack.setTextColor(ui.sub);
        }

        if (started) {
            setText(tvRound, "本轮已听 " + Util.fmtShort(s[3])
                    + (e.isArmedNow() ? " · 已到待提醒，等这首结束" : " · 未到提醒点"));
            setText(tvVol, "音量 " + e.volumePct() + "% · 估计 " + e.currentDb() + " dB · "
                    + (Prefs.isChild(this) ? "儿童" : "成人") + "参照");
        } else {
            setText(tvRound, "打开「权限引导」把必需项开齐");
            setText(tvVol, "音量 —");
        }

        long pauseUntil = Prefs.getLong(this, Prefs.K_PAUSE_UNTIL, 0L);
        boolean paused = pauseUntil > System.currentTimeMillis();
        if (paused != pauseShown) {
            pauseShown = paused;
            btnPause.setText(paused ? "已暂停提醒 · 点此恢复" : "暂停提醒 1 小时");
            btnPause.setBackground(paused ? ui.ghostBg() : ui.primaryBg());
            btnPause.setTextColor(paused ? ui.text : ui.accentInk);
        }

        // 剂量：主显示是「今天的额度」，周总额度收在卡片内
        boolean child = Prefs.isChild(this);
        setText(tvDoseRef, (child ? "儿童" : "成人") + " · " + (child ? "75" : "80") + " dB 参照");
        double weekDose = started ? e.weekDose() : weekDoseFromPrefs();
        double todayDose = started ? e.todayDose() : todayDoseFromPrefs();
        double allowance = DoseModel.allowancePa2h(child);
        double dailyAllowance = DoseModel.dailyAllowancePa2h(child);
        double dayRemain = Math.max(0.0, dailyAllowance - todayDose);
        double weekRemainDose = Math.max(0.0, allowance - weekDose);
        double available = Math.min(dayRemain, weekRemainDose);
        int todayUsedPct = (int) Math.round(DoseModel.dailyDosePct(todayDose, child));
        int weekUsedPct = (int) Math.round(DoseModel.dosePct(weekDose, child));
        int weekRemainPct = Math.max(0, 100 - weekUsedPct);
        boolean weekOver = weekUsedPct >= 100;
        int remainPct;
        if (weekRemainDose + 1e-9 < dayRemain) {
            remainPct = (int) Math.floor(available / dailyAllowance * 100.0 + 1e-9);
        } else {
            remainPct = 100 - todayUsedPct;
        }
        remainPct = Math.max(0, Math.min(100, remainPct));
        if (shownPct < 0) {
            shownPct = remainPct;
            tvDosePct.setText(Ui.percentText(remainPct, ui.accent));
        } else if (remainPct != shownPct) {
            Ui.countToPercent(tvDosePct, shownPct, remainPct, ui.accent);
            shownPct = remainPct;
        }
        boolean over = available <= 0.0;
        tvDosePct.setTextColor(remainPct <= 0 ? ui.danger : ui.text);
        tvLeft.setTextColor(over ? ui.danger : ui.text);
        ringDose.setColor(over ? ui.danger : ui.warn);
        ringDose.setRatio(1f - remainPct / 100f);
        setText(tvLegendUsed, "今日已用 " + todayUsedPct + "%");
        tvLegendUsed.setTextColor(todayUsedPct >= 100 ? ui.danger : ui.warn);
        setText(tvLegendRemain, "本周剩 " + weekRemainPct + "%");
        tvLegendRemain.setTextColor(weekOver ? ui.danger : ui.accent);
        if (tvWeekTitle != null) tvWeekTitle.setTextColor(weekOver ? ui.danger : ui.sub);
        if (weekBar != null) {
            weekBar.setColor(weekOver ? ui.danger : ui.accent);
            weekBar.setRatio((float) Math.max(0.0, Math.min(1.0, weekDose / allowance)));
        }
        if (started) {
            if (weekRemainDose <= 0.0) {
                setText(tvLeftCap, "本周总额度已用完");
                setText(tvLeft, "已用完");
            } else if (dayRemain <= 0.0) {
                setText(tvLeftCap, "今天的额度已用完");
                setText(tvLeft, "本周还剩 " + weekRemainPct + "%");
            } else if (e.currentDb() <= 0 || e.volumePct() <= 0) {
                setText(tvLeftCap, "按当前音量还能听");
                setText(tvLeft, "播放后估算");
            } else {
                boolean weekBinds = weekRemainDose < dayRemain;
                setText(tvLeftCap, weekBinds ? "本周额度先到 · 还能听" : "按当前音量还能听");
                long left = e.minutesLeftTodayAtCurrentVolume();
                String text;
                if (left <= 0L) text = "不足 1 分钟";
                else if (left >= 24L * 60L) text = "今天够听";
                else text = Util.fmtShort(left * 60000L);
                setText(tvLeft, text);
            }
        } else {
            setText(tvLeftCap, "开始监听后显示");
            setText(tvLeft, "—");
        }

        // 今日小方块
        setText(tvTileHp, Util.fmtShort(s[0]));
        setText(tvTileSp, Util.fmtShort(s[1]));
        setText(tvTileRem, s[2] + " 次");

        if (welcomeCard != null && welcomeAutoHide
                && (s[0] > 0 || s[1] > 0 || s[2] > 0 || s[3] > 0)) {
            hideWelcome();
        }
    }

    /** 设置页三条摘要：所有细项都在弹层里改，这里只报当前值。 */
    private void refreshRuleSummaries() {
        if (tvRulesTiming == null) return;
        String unit = Prefs.getBool(this, Prefs.K_DEBUG, false) ? " 秒" : " 分钟";
        tvRulesTiming.setText("听满 " + Prefs.getInt(this, Prefs.K_TRIGGER, Prefs.DEF_TRIGGER) + unit
                + " · 长曲 " + Prefs.getInt(this, Prefs.K_LONG, Prefs.DEF_LONG) + unit);
        StringBuilder sb = new StringBuilder();
        String[] names = {"长曲弱提醒", "曲末强提醒", "音量提醒", "再听 10 分钟", "勿扰也响铃", "蓝牙当耳机"};
        String[] keys = {Prefs.K_LONG_WEAK, Prefs.K_STRONG, Prefs.K_VOL_NAG,
                Prefs.K_SNOOZE_ENABLED, Prefs.K_DND_FORCE, Prefs.K_BT_AS_HEADPHONE};
        boolean[] defs = {true, true, true, false, false, false};
        for (int i = 0; i < keys.length; i++) {
            if (!Prefs.getBool(this, keys[i], defs[i])) continue;
            if (sb.length() > 0) sb.append(" · ");
            sb.append(names[i]);
        }
        tvRulesStyle.setText(sb.length() == 0 ? "只按提醒时机提醒" : sb.toString());
        tvRulesDose.setText((Prefs.isChild(this) ? "儿童" : "成人")
                + " · 上限 " + Prefs.getInt(this, Prefs.K_DOSE_LIMIT_PCT, Prefs.DEF_DOSE_LIMIT) + "%"
                + " · 音量 " + Prefs.getInt(this, Prefs.K_VOL_NAG_PCT, Prefs.DEF_VOL_NAG_PCT) + "% 提醒");
    }

    private void refreshHistoryPage() {
        if (bars == null) return;
        org.json.JSONObject hist = Prefs.history(this);
        Engine e = Engine.peek();
        boolean live = e != null && e.isStarted();
        long[] todayStats = live ? e.snapshot() : null;
        double todayDose = live ? e.todayDose() : 0.0;
        java.time.LocalDate todayDate = java.time.LocalDate.now();
        String todayKey = todayDate.toString();
        boolean child = Prefs.isChild(this);

        // 本周复盘：周一到今天（和本周剂量同一口径）
        List<String> weekDays = Weeks.days(System.currentTimeMillis());
        long wHp = 0L, wSp = 0L, wRem = 0L;
        for (int i = 0; i < weekDays.size(); i++) {
            String k = weekDays.get(i);
            long[] d = (k.equals(todayKey) && todayStats != null)
                    ? todayStats : Prefs.dayStats(hist, k);
            wHp += d[0];
            wSp += d[1];
            wRem += d[2];
        }
        setText(tvWeek, Util.fmtShort(wHp));
        setText(tvWeekSp, Util.fmtShort(wSp));
        setText(tvWeekRem, wRem + " 次");

        // 最近 7 天：一次算好日期键；只有显示出来的数字变了才重建列表
        String[] week7 = new String[7];
        for (int i = 0; i < 7; i++) week7[i] = todayDate.minusDays(6 - i).toString();
        boolean recentAny = false;
        StringBuilder sig = new StringBuilder(96);
        for (int i = 0; i < 7; i++) {
            String k = week7[i];
            boolean today = k.equals(todayKey) && todayStats != null;
            long[] d = today ? todayStats : Prefs.dayStats(hist, k);
            double dd = today ? todayDose : Prefs.dayDose(hist, k);
            if (d[0] > 0 || d[1] > 0 || d[2] > 0 || dd > 0) recentAny = true;
            sig.append(Util.fmtShort(d[0])).append('|')
                    .append(Util.fmtShort(d[1])).append('|')
                    .append(d[2]).append('|')
                    .append(fmtPct(DoseModel.dosePct(dd, child))).append(';');
        }
        sig.append(recentAny ? '1' : '0');

        // 近 30 天柱状图
        double peak = 0;
        boolean anyDose = false;
        double[] all = new double[30];
        for (int i = 0; i < all.length; i++) {
            String k = todayDate.minusDays(all.length - 1 - i).toString();
            boolean today = k.equals(todayKey) && todayStats != null;
            double d = today ? todayDose : Prefs.dayDose(hist, k);
            double pct = DoseModel.dosePct(d, child);
            all[i] = pct;
            if (d > 0) anyDose = true;
            if (pct > peak) peak = pct;
        }
        bars.setData(all);
        setText(tvChartPeak, anyDose ? "最高 " + fmtPct(peak) : "还没有记录");
        tvChartPeak.setTextColor(anyDose ? ui.accent : ui.faint);
        int barVis = anyDose ? View.VISIBLE : View.GONE;
        if (bars.getVisibility() != barVis) bars.setVisibility(barVis);
        int emptyVis = anyDose ? View.GONE : View.VISIBLE;
        if (chartEmptyView.getVisibility() != emptyVis) chartEmptyView.setVisibility(emptyVis);

        if (sig.toString().equals(historySig)) return;
        historySig = sig.toString();

        histBox.removeAllViews();
        if (!recentAny) {
            histBox.addView(emptyHint(R.drawable.ic_headset, "最近 7 天还没有记录",
                    "戴上耳机听一首歌，这里就会出现每天的时长和剂量。"), m(0, 4, 0, 4));
        } else for (int i = 6; i >= 0; i--) {
            String key = week7[i];
            boolean today = key.equals(todayKey) && todayStats != null;
            long[] d = today ? todayStats : Prefs.dayStats(hist, key);
            double dd = today ? todayDose : Prefs.dayDose(hist, key);
            double rawPct = DoseModel.dosePct(dd, child);
            int pct = (int) Math.round(rawPct);
            java.time.LocalDate date = todayDate.minusDays(6 - i);
            String wd = "周" + "一二三四五六日".charAt(date.getDayOfWeek().getValue() - 1);
            String dayLabel = i == 6 ? "今天" : (i == 5 ? "昨天" : wd);
            int pillFg = pct >= 100 ? ui.danger : (pct >= 60 ? ui.warn : ui.accent);
            int pillBg = pct >= 100 ? ui.dangerSoft : (pct >= 60 ? ui.warnSoft : ui.accentSoft);

            LinearLayout row = ui.row();
            row.setPadding(0, dp(11), 0, dp(11));
            LinearLayout dateCol = ui.column();
            dateCol.addView(ui.t(dayLabel, 14f, ui.text, true));
            dateCol.addView(ui.t(key.substring(5), 11f, ui.faint, false), m(0, 3, 0, 0));
            row.addView(dateCol, new LinearLayout.LayoutParams(dp(52),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout mid = ui.column();
            mid.addView(ui.t("耳机 " + Util.fmtShort(d[0]), 14f, ui.text, false));
            mid.addView(ui.t("外放 " + Util.fmtShort(d[1]) + " · 提醒 " + d[2] + " 次",
                    12f, ui.sub, false), m(0, 3, 0, 0));
            row.addView(mid, wm(1, 10, 0, 8, 0));
            TextView pill = ui.t(fmtPct(rawPct), 12f, pillFg, true);
            pill.setPadding(dp(9), dp(5), dp(9), dp(5));
            pill.setBackground(ui.round(pillBg, 99));
            row.addView(pill);
            histBox.addView(row);
            if (i > 0) histBox.addView(rowDivider());
        }
    }

    private View rowDivider() {
        View v = new View(this);
        v.setBackgroundColor(ui.line);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        return v;
    }

    /** 空状态：一点图标 + 一句说明，别让页面只剩一排零。 */
    private LinearLayout emptyHint(int iconRes, String title, String sub) {
        LinearLayout box = ui.column();
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(0, dp(4), 0, dp(4));
        box.addView(ui.icon(iconRes, ui.faint, 22f));
        TextView t = ui.t(title, 13f, ui.text, true);
        t.setGravity(Gravity.CENTER);
        box.addView(t, m(0, 8, 0, 0));
        TextView s = ui.t(sub, 11f, ui.sub, false);
        s.setGravity(Gravity.CENTER);
        s.setLineSpacing(dp(2), 1f);
        box.addView(s, m(0, 4, 0, 0));
        return box;
    }

    private String fmtPct(double pct) {
        if (pct > 0.0 && pct < 0.5) return "<1%";
        return Math.round(pct) + "%";
    }

    // ================================================================ 动作

    private void togglePause() {
        long until = Prefs.getLong(this, Prefs.K_PAUSE_UNTIL, 0L);
        if (until > System.currentTimeMillis()) {
            Prefs.putLong(this, Prefs.K_PAUSE_UNTIL, 0L);
            toast("已恢复提醒");
        } else {
            Prefs.putLong(this, Prefs.K_PAUSE_UNTIL, System.currentTimeMillis() + 60L * 60000L);
            toast("未来 1 小时不弹提醒，计时照常");
        }
        refresh();
    }

    private void sheetHeader(LinearLayout card, String title, String desc) {
        card.addView(ui.t(title, 20f, ui.text, true));
        if (desc != null) card.addView(ui.body(desc), m(0, 6, 0, 4));
    }

    /** 设置弹层保存后统一收尾。 */
    private void saved(Dialog d) {
        d.dismiss();
        refresh();
        toast("已保存，下一轮计时起生效");
    }

    private void openTimingSheet() {
        final Dialog d = newSheet();
        LinearLayout card = ui.card();
        card.setPadding(dp(18), dp(18), dp(18), dp(16));
        sheetHeader(card, "提醒时机", "听多久提醒，中途暂停、切歌怎么算。");
        final EditText eTrigger = numRow(card, "听满多久提醒",
                Prefs.getInt(this, Prefs.K_TRIGGER, Prefs.DEF_TRIGGER), "分钟");
        final EditText eLong = numRow(card, "长曲阈值",
                Prefs.getInt(this, Prefs.K_LONG, Prefs.DEF_LONG), "分钟");
        final EditText ePause = numRow(card, "暂停多久算结束",
                Prefs.getInt(this, Prefs.K_PAUSE_RESET, Prefs.DEF_PAUSE_RESET), "分钟");
        final EditText eGrace = numRow(card, "暂停宽限",
                Prefs.getInt(this, Prefs.K_GRACE_SEC, Prefs.DEF_GRACE), "秒");
        final EditText eCool = numRow(card, "提醒后冷却",
                Prefs.getInt(this, Prefs.K_COOLDOWN, Prefs.DEF_COOLDOWN), "秒");
        final EditText eDebounce = numRow(card, "短曲防抖",
                Prefs.getInt(this, Prefs.K_DEBOUNCE_SEC, Prefs.DEF_DEBOUNCE), "秒");
        card.addView(ui.t("暂停短于宽限不打断计时；短于防抖的曲子不算听完一首。",
                12f, ui.sub, false));
        Button save = ui.primary("保存", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.putInt(MainActivity.this, Prefs.K_TRIGGER,
                        parse(eTrigger, Prefs.DEF_TRIGGER, 5, 120));
                Prefs.putInt(MainActivity.this, Prefs.K_LONG,
                        parse(eLong, Prefs.DEF_LONG, 1, 120));
                Prefs.putInt(MainActivity.this, Prefs.K_PAUSE_RESET,
                        parse(ePause, Prefs.DEF_PAUSE_RESET, 1, 180));
                Prefs.putInt(MainActivity.this, Prefs.K_GRACE_SEC,
                        parse(eGrace, Prefs.DEF_GRACE, 0, 300));
                Prefs.putInt(MainActivity.this, Prefs.K_COOLDOWN,
                        parse(eCool, Prefs.DEF_COOLDOWN, 10, 600));
                Prefs.putInt(MainActivity.this, Prefs.K_DEBOUNCE_SEC,
                        parse(eDebounce, Prefs.DEF_DEBOUNCE, 0, 300));
                saved(d);
            }
        });
        card.addView(save, m(0, 14, 0, 0));
        showSheet(d, card);
    }

    private void openStyleSheet() {
        final Dialog d = newSheet();
        LinearLayout card = ui.card();
        card.setPadding(dp(18), dp(18), dp(18), dp(16));
        sheetHeader(card, "提醒方式", "提醒什么时候弹、怎么弹。");
        final Switch swLong = switchRow(card, "长曲先发弱提醒", "长曲到阈值先轻提醒一次",
                Prefs.getBool(this, Prefs.K_LONG_WEAK, true));
        final Switch swStrong = switchRow(card, "曲末发强提醒", "等这首播完再强提醒",
                Prefs.getBool(this, Prefs.K_STRONG, true));
        final Switch swVolNag = switchRow(card, "音量过高提醒", "音量过高并持续一段时间时轻提醒",
                Prefs.getBool(this, Prefs.K_VOL_NAG, true));
        final Switch swSnooze = switchRow(card, "给「再听 10 分钟」", null,
                Prefs.getBool(this, Prefs.K_SNOOZE_ENABLED, false));
        final Switch swDnd = switchRow(card, "勿扰时也强制响铃", "默认只振动并说明原因",
                Prefs.getBool(this, Prefs.K_DND_FORCE, false));
        final Switch swBt = switchRow(card, "蓝牙一律当耳机", "关闭时按设备名区分音箱",
                Prefs.getBool(this, Prefs.K_BT_AS_HEADPHONE, false));
        Button save = ui.primary("保存", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.putBool(MainActivity.this, Prefs.K_LONG_WEAK, swLong.isChecked());
                Prefs.putBool(MainActivity.this, Prefs.K_STRONG, swStrong.isChecked());
                Prefs.putBool(MainActivity.this, Prefs.K_VOL_NAG, swVolNag.isChecked());
                Prefs.putBool(MainActivity.this, Prefs.K_SNOOZE_ENABLED, swSnooze.isChecked());
                Prefs.putBool(MainActivity.this, Prefs.K_DND_FORCE, swDnd.isChecked());
                Prefs.putBool(MainActivity.this, Prefs.K_BT_AS_HEADPHONE, swBt.isChecked());
                saved(d);
            }
        });
        card.addView(save, m(0, 14, 0, 0));
        showSheet(d, card);
    }

    private void openDoseSheet() {
        final Dialog d = newSheet();
        LinearLayout card = ui.card();
        card.setPadding(dp(18), dp(18), dp(18), dp(16));
        sheetHeader(card, "剂量与音量", "按音量估算听力剂量，数值不用太精确。");
        final Switch swChild = switchRow(card, "儿童模式", "按 75 dB 上限，额度更严",
                Prefs.isChild(this));
        final EditText eMaxDb = numRow(card, "耳机满音量约",
                Prefs.getInt(this, Prefs.K_MAX_DB, Prefs.DEF_MAX_DB), "dB");
        final EditText eLimit = numRow(card, "周剂量上限",
                Prefs.getInt(this, Prefs.K_DOSE_LIMIT_PCT, Prefs.DEF_DOSE_LIMIT), "%");
        final EditText eVolPct = numRow(card, "音量提醒阈值",
                Prefs.getInt(this, Prefs.K_VOL_NAG_PCT, Prefs.DEF_VOL_NAG_PCT), "%");
        final EditText eVolMin = numRow(card, "持续多久提醒",
                Prefs.getInt(this, Prefs.K_VOL_NAG_MIN, Prefs.DEF_VOL_NAG_MIN), "分钟");
        final EditText eHp = numRow(card, "每日耳机参考",
                Prefs.getInt(this, Prefs.K_HP_DAILY, Prefs.DEF_HP_DAILY), "分钟");
        final EditText eSp = numRow(card, "每日外放参考",
                Prefs.getInt(this, Prefs.K_SP_DAILY, Prefs.DEF_SP_DAILY), "分钟");
        Button save = ui.primary("保存", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.putString(MainActivity.this, Prefs.K_PROFILE,
                        swChild.isChecked() ? "child" : "adult");
                Prefs.putInt(MainActivity.this, Prefs.K_MAX_DB,
                        parse(eMaxDb, Prefs.DEF_MAX_DB, 80, 115));
                Prefs.putInt(MainActivity.this, Prefs.K_DOSE_LIMIT_PCT,
                        parse(eLimit, Prefs.DEF_DOSE_LIMIT, 20, 300));
                Prefs.putInt(MainActivity.this, Prefs.K_VOL_NAG_PCT,
                        parse(eVolPct, Prefs.DEF_VOL_NAG_PCT, 50, 100));
                Prefs.putInt(MainActivity.this, Prefs.K_VOL_NAG_MIN,
                        parse(eVolMin, Prefs.DEF_VOL_NAG_MIN, 1, 60));
                Prefs.putInt(MainActivity.this, Prefs.K_HP_DAILY,
                        parse(eHp, Prefs.DEF_HP_DAILY, 10, 960));
                Prefs.putInt(MainActivity.this, Prefs.K_SP_DAILY,
                        parse(eSp, Prefs.DEF_SP_DAILY, 10, 1440));
                saved(d);
            }
        });
        card.addView(save, m(0, 14, 0, 0));
        showSheet(d, card);
    }

    private int parse(EditText e, int def, int min, int max) {
        try {
            int v = Integer.parseInt(e.getText().toString().trim());
            if (v < min) v = min;
            if (v > max) v = max;
            return v;
        } catch (Throwable t) {
            return def;
        }
    }

    private void resetTodayPrefs() {
        try {
            final String day = Prefs.todayKey();
            Prefs.updateHistory(this, new Prefs.HistoryEdit() {
                @Override
                public void apply(org.json.JSONObject h) throws Exception {
                    org.json.JSONObject o = h.optJSONObject(day);
                    if (o == null) o = new org.json.JSONObject();
                    o.put("hp", 0);
                    o.put("sp", 0);
                    o.put("rem", 0);
                    o.put("dose", 0);
                    h.put(day, o);
                }
            });
            Prefs.sp(this).edit()
                    .remove(Prefs.K_HP_WARN)
                    .remove(Prefs.K_SP_WARN_DAY)
                    .remove(Prefs.K_VOL_NAG_DAY)
                    .remove(Prefs.K_VOL_NAG_COUNT)
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    /** 切外观：不重建 Activity，保留当前页签；旧页淡出，新页缩放淡入。 */
    private void switchTheme(final String v) {
        if (v.equals(Prefs.getString(this, Prefs.K_THEME, "dark"))) return;
        Prefs.putString(this, Prefs.K_THEME, v);
        final View old = mount.getChildAt(0);
        ui = Ui.of(this);
        Ui.applyWindow(this, ui.dark, ui.bg);
        mount.setBackground(ui.background());
        final View fresh = buildUi();
        fresh.setAlpha(0f);
        fresh.setScaleX(0.985f);
        fresh.setScaleY(0.985f);
        mount.addView(fresh, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        refresh();
        fresh.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(260L)
                .setInterpolator(new DecelerateInterpolator()).start();
        if (old != null) {
            old.animate().alpha(0f).setDuration(170L).withEndAction(new Runnable() {
                @Override
                public void run() {
                    mount.removeView(old);
                }
            }).start();
        }
    }

    private Dialog newSheet() {
        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setCanceledOnTouchOutside(true);
        return d;
    }

    private void showSheet(Dialog d, LinearLayout card) {
        // 底部弹层把手
        View handle = new View(this);
        handle.setBackground(ui.round(ui.line, 99));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(36), dp(4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(12);
        card.setPadding(card.getPaddingLeft(), dp(12), card.getPaddingRight(),
                Math.max(card.getPaddingBottom(), dp(14)));
        card.addView(handle, 0, hlp);

        LinearLayout root = ui.column();
        root.setPadding(dp(10), dp(0), dp(10), dp(14));
        MaxScroll sv = new MaxScroll(this,
                (int) (getResources().getDisplayMetrics().heightPixels * 0.80f));
        sv.setFillViewport(false);
        sv.setClipToPadding(false);
        sv.addView(card);
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        d.setContentView(root);
        d.show();
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
            w.setDimAmount(0.62f);
            w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        }
        root.setAlpha(0f);
        root.setTranslationY(dp(48));
        root.animate().alpha(1f).translationY(0f).setDuration(280L)
                .setInterpolator(Ui.emphasized()).start();
    }

    /** 弹层滚动容器：内容短就收缩，最多占屏幕的大部分，超出的可滚动。 */
    private static class MaxScroll extends ScrollView {
        private final int maxH;

        MaxScroll(android.content.Context c, int maxH) {
            super(c);
            this.maxH = maxH;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int mode = MeasureSpec.getMode(heightMeasureSpec);
            int limit = mode == MeasureSpec.UNSPECIFIED
                    ? maxH : Math.min(maxH, MeasureSpec.getSize(heightMeasureSpec));
            super.onMeasure(widthMeasureSpec,
                    MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
        }
    }

    private void pickScene() {
        final ExposureLog.Scene[] scenes = ExposureLog.SCENES;
        final Dialog d = newSheet();
        LinearLayout card = ui.card();
        card.setPadding(dp(18), dp(18), dp(18), dp(12));
        card.addView(ui.t("记一次暴露", 20f, ui.text, true));
        card.addView(ui.body("选一个场景，记下这次待了多久，会算进本周剂量。"), m(0, 6, 0, 12));
        for (int i = 0; i < scenes.length; i++) {
            final ExposureLog.Scene sc = scenes[i];
            LinearLayout row = ui.row();
            row.setBackground(ui.ripple(ui.surface2, 18));
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            row.addView(ui.iconTile(R.drawable.ic_volume, ui.accentSoft, ui.accent, 36f));
            LinearLayout col = ui.column();
            col.addView(ui.t(sc.name, 15f, ui.text, true));
            if (sc.note != null && sc.note.length() > 0) {
                col.addView(ui.t(sc.note, 11f, ui.sub, false), m(0, 2, 0, 0));
            }
            row.addView(col, wm(1, 12, 0, 8, 0));
            TextView pill = ui.t("≈" + sc.db + " dB", 11f, ui.accent, true);
            pill.setPadding(dp(8), dp(4), dp(8), dp(4));
            pill.setBackground(ui.round(ui.accentSoft, 99));
            row.addView(pill);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    d.dismiss();
                    askMinutes(sc);
                }
            });
            card.addView(row, m(0, 0, 0, 7));
        }
        TextView cancel = ui.t("取消", 14f, ui.sub, true);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(dp(10), dp(12), dp(10), dp(8));
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });
        card.addView(cancel);
        showSheet(d, card);
    }

    private void askMinutes(final ExposureLog.Scene scene) {
        final Dialog d = newSheet();
        LinearLayout card = ui.card();
        card.addView(ui.t(scene.name, 20f, ui.text, true));
        String sub = "≈" + scene.db + " dB" + (scene.note != null && scene.note.length() > 0 ? " · " + scene.note : "");
        card.addView(ui.t(sub, 12f, ui.sub, false), m(0, 6, 0, 0));
        card.addView(ui.t("这次待了多久？", 14f, ui.text, false), m(0, 16, 0, 8));

        final EditText et = new EditText(this);
        et.setText("60");
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 32f);
        et.setTypeface(Typeface.DEFAULT_BOLD);
        et.setTextColor(ui.text);
        et.setGravity(Gravity.CENTER);
        et.setBackground(ui.round(ui.surface2, 18));
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        et.setSingleLine(true);
        card.addView(et, m(0, 0, 0, 10));

        final int[] presets = {15, 30, 60, 120};
        final TextView[] chips = new TextView[presets.length];
        LinearLayout chipRow = ui.row();
        for (int i = 0; i < presets.length; i++) {
            final int val = presets[i];
            TextView c = ui.chip(val + " 分钟", val == 60);
            c.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    et.setText(String.valueOf(val));
                    for (int k = 0; k < presets.length; k++) {
                        boolean sel = presets[k] == val;
                        chips[k].setBackground(ui.round(sel ? ui.accent : ui.surface2, 99));
                        chips[k].setTextColor(sel ? ui.accentInk : ui.sub);
                    }
                }
            });
            chips[i] = c;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(6);
            chipRow.addView(c, lp);
        }
        card.addView(chipRow);

        LinearLayout btns = ui.row();
        Button cancelB = ui.ghost("取消", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        btns.addView(cancelB, blp);
        Button okB = ui.primary("记下", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int min;
                try {
                    min = Integer.parseInt(et.getText().toString().trim());
                } catch (Throwable t) {
                    min = 60;
                }
                ExposureLog.add(MainActivity.this, scene, Math.max(1, min));
                toast("已计入本周剂量");
                d.dismiss();
                refresh();
            }
        });
        LinearLayout.LayoutParams blp2 = new LinearLayout.LayoutParams(0, dp(46), 1f);
        blp2.leftMargin = dp(8);
        btns.addView(okB, blp2);
        card.addView(btns, m(0, 16, 0, 0));
        showSheet(d, card);
    }

    private void exportCsv() {
        try {
            Engine en = Engine.peek();
            if (en != null && en.isStarted()) en.flushNow();
            org.json.JSONObject hist = Prefs.history(this);
            List<String> keys = new ArrayList<>();
            synchronized (Prefs.class) {
                java.util.Iterator<String> it = hist.keys();
                while (it.hasNext()) keys.add(it.next());
                Collections.sort(keys);
            }
            StringBuilder sb = new StringBuilder();
            sb.append("日期,耳机分钟,外放分钟,剂量Pa2h,剂量百分比,提醒次数\n");
            boolean child = Prefs.isChild(this);
            for (int i = 0; i < keys.size(); i++) {
                String k = keys.get(i);
                long[] d = Prefs.dayStats(hist, k);
                double dose = Prefs.dayDose(hist, k);
                sb.append(k).append(',')
                        .append(d[0] / 60000L).append(',')
                        .append(d[1] / 60000L).append(',')
                        .append(String.format(java.util.Locale.US, "%.4f", dose)).append(',')
                        .append(Math.round(DoseModel.dosePct(dose, child))).append(',')
                        .append(d[2]).append('\n');
            }
            String name = "listenbreak-" + Prefs.todayKey() + ".csv";
            String where = writeExport(name, sb.toString().getBytes("UTF-8"));
            toast(where.length() > 0 ? "已导出：" + where : "导出失败");
            Diagnostics.add("导出 CSV：" + where);
        } catch (Throwable t) {
            toast("导出失败：" + t);
            Diagnostics.add("导出失败：" + t);
        }
    }

    private String writeExport(String name, byte[] data) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                android.content.ContentResolver cr = getContentResolver();
                android.content.ContentValues cv = new android.content.ContentValues();
                cv.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name);
                cv.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/csv");
                cv.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, EXPORT_DIR);
                android.net.Uri uri = cr.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    java.io.OutputStream os = cr.openOutputStream(uri);
                    if (os != null) {
                        os.write(data);
                        os.close();
                        return EXPORT_DIR + "/" + name;
                    }
                }
            }
            java.io.File dir = new java.io.File(getExternalFilesDir(null), "导出");
            if (!dir.exists()) dir.mkdirs();
            java.io.File f = new java.io.File(dir, name);
            java.io.FileOutputStream fos = new java.io.FileOutputStream(f);
            fos.write(data);
            fos.close();
            return f.getAbsolutePath();
        } catch (Throwable t) {
            Diagnostics.add("写导出文件失败：" + t);
            return "";
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    // ================================================================ 小工具

    private int dp(int v) {
        return Util.dp(this, v);
    }

    private LinearLayout pageColumn() {
        LinearLayout p = ui.column();
        p.setPadding(dp(18), dp(6), dp(18), dp(16));
        return p;
    }

    private LinearLayout.LayoutParams m(int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.leftMargin = dp(l);
        p.topMargin = dp(t);
        p.rightMargin = dp(r);
        p.bottomMargin = dp(b);
        return p;
    }

    private LinearLayout.LayoutParams wm(int weight, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        p.leftMargin = dp(l);
        p.topMargin = dp(t);
        p.rightMargin = dp(r);
        p.bottomMargin = dp(b);
        return p;
    }

    private LinearLayout.LayoutParams wt(int weight) {
        return wm(weight, 4, 0, 4, 0);
    }

    private LinearLayout.LayoutParams wtLeft(int weight, int left) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        p.leftMargin = dp(left);
        p.rightMargin = dp(4);
        return p;
    }

    private List<String> lastDays(int n) {
        List<String> out = new ArrayList<>();
        Calendar cal = Calendar.getInstance();
        for (int i = 0; i < n; i++) {
            out.add(Prefs.dayKey(cal.getTimeInMillis()));
            cal.add(Calendar.DAY_OF_YEAR, -1);
        }
        Collections.reverse(out);
        return out;
    }

    private long[] prefsToday() {
        return Prefs.dayStats(Prefs.history(this), Prefs.todayKey());
    }

    /** 引擎没启动时，用落盘历史估算本周剂量，至少不要把已有记录显示成空。 */
    private double weekDoseFromPrefs() {
        org.json.JSONObject hist = Prefs.history(this);
        List<String> days = Weeks.days(System.currentTimeMillis());
        double sum = 0.0;
        for (int i = 0; i < days.size(); i++) {
            sum += Prefs.dayDose(hist, days.get(i));
        }
        return sum;
    }

    private double todayDoseFromPrefs() {
        try {
            return Prefs.dayDose(Prefs.history(this), Prefs.todayKey());
        } catch (Throwable ignored) {
            return 0.0;
        }
    }

    /** 近 30 天柱状图。 */
    private class BarsView extends View {
        private double[] data = new double[30];
        private double[] lastData;
        private float grow = 1f;
        private ValueAnimator animator;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint solid = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Shader barShader;
        private int shaderH = -1;

        BarsView(android.content.Context c) {
            super(c);
            paint.setColor(ui.accent);
        }

        void setData(double[] d) {
            if (d == null) return;
            boolean first = lastData == null;
            boolean pastSame = lastData != null && lastData.length == d.length;
            if (pastSame) {
                for (int i = 0; i < d.length - 1; i++) {
                    if (lastData[i] != d[i]) {
                        pastSame = false;
                        break;
                    }
                }
            }
            lastData = d.clone();
            data = d;
            if (first) {
                animateIn();
            } else if (pastSame) {
                // 只有「今天」这一根在变：直接重绘，不重新播放生长动画
                if (animator != null) {
                    animator.cancel();
                    animator = null;
                }
                grow = 1f;
                invalidate();
            } else {
                animateIn();
            }
        }

        private void animateIn() {
            if (animator != null) animator.cancel();
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(520L);
            animator.setInterpolator(new DecelerateInterpolator());
            animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override
                public void onAnimationUpdate(ValueAnimator a) {
                    grow = (Float) a.getAnimatedValue();
                    invalidate();
                }
            });
            animator.start();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (data == null || data.length == 0) return;
            float gap = dp(3);
            float w = (getWidth() - gap * (data.length - 1)) / data.length;
            double max = 1;
            for (double v : data) max = Math.max(max, v);
            float h = getHeight() - dp(2);

            // 三条很淡的参考线
            grid.setColor(ui.line);
            grid.setStrokeWidth(Math.max(1, dp(1)));
            for (int g = 1; g <= 3; g++) {
                float y = getHeight() - h * g / 3f;
                canvas.drawLine(0, y, getWidth(), y, grid);
            }

            if (barShader == null || shaderH != getHeight()) {
                shaderH = getHeight();
                barShader = new LinearGradient(0, getHeight() - h, 0, getHeight(),
                        ui.accent, (ui.accent & 0x00FFFFFF) | 0x55000000, Shader.TileMode.CLAMP);
                paint.setShader(barShader);
            }
            solid.setColor(ui.line);
            float radius = Math.min(w / 2f, dp(4));
            for (int i = 0; i < data.length; i++) {
                float x = i * (w + gap);
                if (data[i] <= 0) {
                    canvas.drawRoundRect(x, getHeight() - dp(2), x + w, getHeight(),
                            radius, radius, solid);
                    continue;
                }
                float bh = Math.max(dp(3), (float) (h * data[i] / max)) * grow;
                canvas.drawRoundRect(x, getHeight() - bh, x + w, getHeight(),
                        radius, radius, paint);
            }
            // 今天的柱子用不透明强调色压一层
            if (data[data.length - 1] > 0) {
                solid.setColor(ui.accent);
                float bh = Math.max(dp(3), (float) (h * data[data.length - 1] / max)) * grow;
                float x = (data.length - 1) * (w + gap);
                canvas.drawRoundRect(x, getHeight() - bh, x + w, getHeight(),
                        radius, radius, solid);
            }
        }
    }
}
