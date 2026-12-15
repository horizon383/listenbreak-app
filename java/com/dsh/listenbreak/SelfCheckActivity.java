package com.dsh.listenbreak;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** 自检页：把「哪一环没工作」摊开。 */
public class SelfCheckActivity extends Activity {
    private Ui ui;
    private TextView tvPerms, tvEngine, tvLog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ui = Ui.of(this);
        Ui.applyWindow(this, ui.dark, ui.bg);
        setContentView(build());
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private View build() {
        LinearLayout root = ui.column();
        root.setBackground(ui.background());

        LinearLayout header = ui.column();
        header.setPadding(dp(22), dp(24), dp(22), dp(6));
        header.addView(ui.title("自检"));
        header.addView(ui.body("运行状态、心跳、剂量与最近事件。"), m(0, 6, 0, 0));
        root.addView(header);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout p = ui.column();
        p.setPadding(dp(18), dp(10), dp(18), dp(20));
        sv.addView(p);

        LinearLayout perm = ui.card();
        perm.addView(ui.section("权限"));
        tvPerms = ui.t("", 13f, ui.text, false);
        tvPerms.setLineSpacing(dp(4), 1f);
        perm.addView(tvPerms, m(0, 12, 0, 0));
        p.addView(perm, m(0, 0, 0, 12));

        LinearLayout eng = ui.card();
        eng.addView(ui.section("运行"));
        tvEngine = ui.t("", 13f, ui.text, false);
        tvEngine.setLineSpacing(dp(4), 1f);
        eng.addView(tvEngine, m(0, 12, 0, 0));
        p.addView(eng, m(0, 0, 0, 12));

        LinearLayout logCard = ui.card();
        logCard.addView(ui.section("最近事件"));
        ScrollView logScroll = new ScrollView(this);
        tvLog = ui.t("", 11.5f, ui.sub, false);
        tvLog.setTypeface(android.graphics.Typeface.MONOSPACE);
        tvLog.setLineSpacing(dp(3), 1f);
        logScroll.addView(tvLog);
        logScroll.setBackground(ui.round(ui.surface2, 16));
        logScroll.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(220));
        lp.topMargin = dp(12);
        logCard.addView(logScroll, lp);
        p.addView(logCard, m(0, 0, 0, 12));

        p.addView(ui.primary("重新检测", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                refresh();
            }
        }), m(0, 0, 0, 10));

        p.addView(ui.ghost("复制诊断信息", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    String all = tvPerms.getText() + "\n" + tvEngine.getText() + "\n" + tvLog.getText();
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("听歇自检", all));
                    Toast.makeText(SelfCheckActivity.this, "已复制", Toast.LENGTH_SHORT).show();
                } catch (Throwable t) {
                    Toast.makeText(SelfCheckActivity.this, "复制失败", Toast.LENGTH_SHORT).show();
                }
            }
        }));

        return root;
    }

    private void refresh() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Perms.items().size(); i++) {
            Perms.Item it = Perms.items().get(i);
            String state;
            if (it.manual) state = "需手动确认";
            else state = Perms.on(this, it.key) ? "✓ 正常" : "✗ 缺失";
            sb.append(state).append("　").append(it.title);
            if (it.required) sb.append("（必需）");
            sb.append('\n');
        }
        tvPerms.setText(sb.toString().trim());

        StringBuilder eb = new StringBuilder();
        eb.append("常驻服务　").append(WatchService.isRunning() ? "运行中" : "未运行").append('\n');
        Engine e = Engine.peek();
        if (e == null) {
            eb.append("计时引擎　未创建\n");
        } else {
            eb.append("计时引擎　").append(e.isStarted() ? "运行中" : "未启动").append('\n');
            eb.append("最后心跳　").append(e.lastTickAgeMs()).append(" ms 前\n");
            eb.append("媒体会话　").append(e.sessionsCount()).append(" 个\n");
            eb.append("当前曲目　").append(e.currentTrack().length() == 0
                    ? "（没有音乐）" : e.currentTrack()).append('\n');
            long[] s = e.snapshot();
            eb.append("本轮已听　").append(Util.fmtShort(s[3]))
                    .append(e.isArmedNow() ? "（已到待提醒）" : "（未到）").append('\n');
            eb.append("今日　　　耳机 ").append(Util.fmtShort(s[0]))
                    .append(" / 外放 ").append(Util.fmtShort(s[1]))
                    .append(" / 提醒 ").append(s[2]).append(" 次\n");
            eb.append("当前音量　").append(e.volumePct()).append("%（估计 ")
                    .append(e.currentDb()).append(" dB）\n");
            eb.append("今日剂量　").append(Math.round(DoseModel.dosePct(e.todayDose(), Prefs.isChild(this))))
                    .append("%\n");
            eb.append("本周剂量　").append(Math.round(DoseModel.dosePct(e.weekDose(), Prefs.isChild(this))))
                    .append("%");
        }
        tvEngine.setText(eb.toString());
        String dump = Diagnostics.dump();
        tvLog.setText(dump.length() == 0 ? "（无）" : dump);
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
}
