package com.dsh.listenbreak;

import android.app.Activity;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

/** 屏幕关着、又没有悬浮窗权限时的强提醒兜底：全屏页。 */
public class ReminderActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        Ui ui = Ui.dark(this);
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        w.setBackgroundDrawable(ui.background());
        Ui.applyWindow(this, true, ui.bg);

        String title = getIntent() == null ? null : getIntent().getStringExtra("title");
        String lead = getIntent() == null ? null : getIntent().getStringExtra("lead");
        String body = getIntent() == null ? null : getIntent().getStringExtra("body");

        Engine e = Engine.get(this);
        FrameLayout root = new FrameLayout(this);
        root.setBackground(ui.background());
        LinearLayout card = Reminders.buildCard(this, e, title, lead, body, new Runnable() {
            @Override
            public void run() {
                Reminders.stopAlerts(getApplicationContext());
                Reminders.cancelStrong(getApplicationContext());
                finish();
            }
        });
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.CENTER;
        lp.leftMargin = Ui.dark(this).dp(18);
        lp.rightMargin = Ui.dark(this).dp(18);
        root.addView(card, lp);
        setContentView(root);
        root.setAlpha(0f);
        root.animate().alpha(1f).setDuration(160L).start();
        card.setScaleX(0.92f);
        card.setScaleY(0.92f);
        card.setAlpha(0f);
        card.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(240L)
                .setInterpolator(new DecelerateInterpolator()).start();
        Reminders.soundVibrate(this, true);
    }

    @Override
    protected void onDestroy() {
        Reminders.stopAlerts(getApplicationContext());
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        // 必须点「知道了」，返回键不消失
    }
}
