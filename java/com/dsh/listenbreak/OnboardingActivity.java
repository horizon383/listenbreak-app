package com.dsh.listenbreak;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/** 权限引导：一项一屏，跳系统页，回来自动检测打勾。 */
public class OnboardingActivity extends Activity {
    private final Handler h = new Handler(Looper.getMainLooper());
    private final List<Perms.Item> items = Perms.items();
    private int index = 0;

    private Ui ui;
    private TextView tvProgress, tvTitle, tvWhy, tvLack, tvState;
    private Button btnMain;
    private View[] segs;
    private LinearLayout card;
    private LinearLayout navRow;
    private boolean doneMode;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ui = Ui.of(this);
        Ui.applyWindow(this, ui.dark, ui.bg);
        setContentView(buildUi());
        index = firstUnfinished();
        if (index >= items.size()) doneMode = true;
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
        h.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (doneMode || index >= items.size()) return;
                Perms.Item it = items.get(index);
                if (!it.manual && Perms.on(OnboardingActivity.this, it.key)) advanceQuiet();
            }
        }, 600L);
    }

    @Override
    protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private int firstUnfinished() {
        for (int i = 0; i < items.size(); i++) {
            Perms.Item it = items.get(i);
            if (it.required && !Perms.on(this, it.key)) return i;
        }
        return items.size();
    }

    private View buildUi() {
        LinearLayout root = ui.column();
        root.setBackground(ui.background());

        LinearLayout header = ui.column();
        header.setPadding(dp(22), dp(24), dp(22), dp(6));
        header.addView(ui.title("先开这几项"));
        TextView sub = ui.body("每开一项会自动打勾，全部开完就能用。");
        header.addView(sub, m(0, 8, 0, 0));

        LinearLayout progRow = ui.row();
        progRow.setPadding(dp(22), dp(14), dp(22), dp(10));
        LinearLayout segRow = ui.row();
        segs = new View[items.size()];
        for (int i = 0; i < items.size(); i++) {
            View seg = new View(this);
            seg.setBackground(ui.round(ui.surface2, 99));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(6), 1f);
            if (i > 0) slp.leftMargin = dp(5);
            segs[i] = seg;
            segRow.addView(seg, slp);
        }
        progRow.addView(segRow, wm(1, 0, 0, 10, 0));
        tvProgress = ui.t("1 / 7", 12f, ui.sub, true);
        progRow.addView(tvProgress);
        header.addView(progRow);
        root.addView(header);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        card = ui.card();
        card.setPadding(dp(20), dp(20), dp(20), dp(18));
        sv.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        tvTitle = ui.t("", 23f, ui.text, true);
        card.addView(tvTitle, m(0, 16, 0, 0));

        tvWhy = ui.t("", 14f, ui.sub, false);
        tvWhy.setLineSpacing(dp(4), 1f);
        card.addView(tvWhy, m(0, 10, 0, 0));

        tvLack = ui.t("", 13f, ui.warn, false);
        tvLack.setLineSpacing(dp(3), 1f);
        card.addView(tvLack, m(0, 10, 0, 0));

        tvState = ui.t("", 14f, ui.text, true);
        card.addView(tvState, m(0, 14, 0, 0));

        btnMain = new Button(this);
        btnMain.setAllCaps(false);
        btnMain.setTextColor(ui.accentInk);
        btnMain.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16);
        btnMain.setTypeface(Typeface.DEFAULT_BOLD);
        btnMain.setBackground(ui.round(ui.accent, 26));
        btnMain.setStateListAnimator(null);
        btnMain.setMinWidth(0);
        btnMain.setMinHeight(0);
        btnMain.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onMainButton();
            }
        });
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        bp.topMargin = dp(18);
        card.addView(btnMain, bp);

        // 底部两个文字按钮
        LinearLayout nav = ui.row();
        navRow = nav;
        nav.setPadding(dp(22), dp(8), dp(22), dp(18));
        nav.setGravity(Gravity.CENTER);
        TextView skip = ui.t("跳过这项", 14f, ui.sub, true);
        skip.setPadding(dp(12), dp(8), dp(12), dp(8));
        skip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                advance();
            }
        });
        nav.addView(skip);
        TextView later = ui.t("稍后再说", 14f, ui.faint, true);
        later.setPadding(dp(12), dp(8), dp(12), dp(8));
        later.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finishOnboarding();
            }
        });
        nav.addView(later, m(10, 0, 0, 0));
        root.addView(nav);
        return root;
    }

    private int iconFor(String key) {
        if (Perms.K_NLS.equals(key)) return R.drawable.ic_shield;
        if (Perms.K_OVERLAY.equals(key)) return R.drawable.ic_gear;
        if (Perms.K_BATTERY.equals(key)) return R.drawable.ic_clock;
        if (Perms.K_NOTIF.equals(key)) return R.drawable.ic_warning;
        if (Perms.K_FULLSCREEN.equals(key)) return R.drawable.ic_doc;
        if (Perms.K_EXACT.equals(key)) return R.drawable.ic_clock;
        return R.drawable.ic_gear;
    }

    private void render() {
        if (doneMode) {
            renderDone();
            return;
        }
        if (index < 0) index = 0;
        if (index >= items.size()) {
            doneMode = true;
            renderDone();
            return;
        }
        if (navRow != null) navRow.setVisibility(View.VISIBLE);
        Perms.Item it = items.get(index);
        boolean on = Perms.on(this, it.key);

        tvProgress.setText((index + 1) + " / " + items.size());
        updateSegments(index, false);

        // 重建卡片顶部图标
        card.removeAllViews();
        LinearLayout top = ui.row();
        top.addView(ui.iconTile(iconFor(it.key), ui.accentSoft, ui.accent, 52f));
        TextView step = ui.t(it.required ? "必需" : "建议", 12f, it.required ? ui.accent : ui.sub, true);
        step.setPadding(dp(10), dp(5), dp(10), dp(5));
        step.setBackground(ui.round(ui.surface2, 99));
        top.addView(step, m(12, 0, 0, 0));
        card.addView(top);

        tvTitle.setText(it.title);
        tvWhy.setText(it.why);
        tvLack.setText(it.lack);

        if (it.manual) {
            tvState.setText("状态：需要手动确认");
            tvState.setTextColor(ui.warn);
            btnMain.setText("去设置");
        } else if (on) {
            tvState.setText("已开启 ✓");
            tvState.setTextColor(ui.good);
            btnMain.setText(index == items.size() - 1 ? "开始使用" : "下一步");
        } else {
            tvState.setText("未开启");
            tvState.setTextColor(ui.danger);
            btnMain.setText("去开启");
        }
        card.addView(tvTitle, m(0, 16, 0, 0));
        card.addView(tvWhy, m(0, 10, 0, 0));
        card.addView(tvLack, m(0, 10, 0, 0));
        card.addView(tvState, m(0, 14, 0, 0));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        bp.topMargin = dp(18);
        card.addView(btnMain, bp);

        card.setAlpha(0f);
        card.setTranslationY(dp(16));
        card.animate().alpha(1f).translationY(0f).setDuration(240L)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    /** 必需项都开好时显示完成页，而不是从第一项开始让人再点一遍。 */
    private void renderDone() {
        tvProgress.setText(items.size() + " / " + items.size());
        updateSegments(items.size(), true);
        if (navRow != null) navRow.setVisibility(View.GONE);
        card.removeAllViews();
        card.addView(ui.iconTile(R.drawable.ic_check, ui.accentSoft, ui.accent, 52f));
        tvTitle = ui.t("都开好了", 22f, ui.text, true);
        card.addView(tvTitle, m(0, 16, 0, 0));
        tvWhy = ui.t("必需权限都已开启，提醒可以正常工作。", 14f, ui.sub, false);
        tvWhy.setLineSpacing(dp(4), 1f);
        card.addView(tvWhy, m(0, 10, 0, 0));
        btnMain.setText("完成");
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        bp.topMargin = dp(18);
        card.addView(btnMain, bp);
        TextView review = ui.t("逐项再看一遍", 13f, ui.sub, true);
        review.setGravity(Gravity.CENTER);
        review.setPadding(dp(8), dp(12), dp(8), 0);
        review.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                doneMode = false;
                index = 0;
                render();
            }
        });
        card.addView(review);
        card.setAlpha(0f);
        card.setTranslationY(dp(16));
        card.animate().alpha(1f).translationY(0f).setDuration(240L)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    private void updateSegments(int current, boolean complete) {
        if (segs == null) return;
        for (int i = 0; i < segs.length; i++) {
            boolean on = complete || i <= current;
            segs[i].setBackground(ui.round(on ? ui.accent : ui.surface2, 99));
        }
    }

    private void onMainButton() {
        if (doneMode) {
            finishOnboarding();
            return;
        }
        Perms.Item it = items.get(index);
        if (!it.manual && Perms.on(this, it.key)) {
            advance();
            return;
        }
        if (Perms.K_NOTIF.equals(it.key) && Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7);
            return;
        }
        Intent jump = Perms.jump(this, it.key);
        if (jump == null) {
            Toast.makeText(this, "打不开系统设置，请手动到设置里找「听歇」", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            startActivity(jump);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:" + getPackageName())));
            } catch (Throwable t2) {
                Toast.makeText(this, "请手动到设置 → 应用 → 听歇 里开启", Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        render();
        if (Perms.on(this, Perms.K_NOTIF)) advance();
    }

    private void advance() {
        index++;
        if (index >= items.size()) {
            doneMode = true;
            render();
        } else {
            render();
        }
    }

    private void advanceQuiet() {
        Perms.Item it = items.get(index);
        if (Perms.on(this, it.key)) {
            index++;
            if (index >= items.size()) doneMode = true;
            render();
        }
    }

    private void finishOnboarding() {
        Prefs.putBool(this, Prefs.K_ONBOARDED, true);
        // 主界面一直在下面；直接返回它，保留当前页签和滚动位置。
        finish();
    }

    @Override
    public void onBackPressed() {
        finishOnboarding();
    }

    private int dp(int v) {
        return ui.dp(v);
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
}
