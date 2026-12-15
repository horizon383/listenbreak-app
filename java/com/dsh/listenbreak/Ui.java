package com.dsh.listenbreak;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/**
 * 统一的设计系统：颜色、圆角、字号、按钮、图标、开关、输入框。
 * 例子里归纳出来的语言：近黑底 + 略亮卡片 + 大圆角 + 胶囊控件 + 薄荷绿强调色。
 */
public final class Ui {
    public final Context c;
    public final Activity activity;
    public final boolean dark;

    public final int bg, bgTop, surface, surfaceTop, surface2, surface3, text, sub, faint;
    public final int accent, accentHi, accentInk, accentSoft, good, warn, danger, line, border;
    public final int heroTop, heroBottom, heroLine, warnSoft, dangerSoft, info;

    private Ui(Activity a, Context ctx, boolean dark) {
        this.c = ctx;
        this.activity = a;
        this.dark = dark;
        if (dark) {
            bg = 0xFF05080A;
            bgTop = 0xFF0A1411;
            surface = 0xFF11181C;
            surfaceTop = 0xFF161F23;
            surface2 = 0xFF1B262B;
            surface3 = 0xFF26343B;
            text = 0xFFF4F8F6;
            sub = 0xFFA4B2B9;
            faint = 0xFF77868D;
            accent = 0xFF9BF2C4;
            accentHi = 0xFFC8FFE2;
            accentInk = 0xFF04150C;
            accentSoft = 0xFF15382A;
            good = 0xFF8CE6B0;
            warn = 0xFFF5C56B;
            danger = 0xFFFF9087;
            line = 0xFF1E2A30;
            border = 0xFF243239;
            heroTop = 0xFF122B21;
            heroBottom = 0xFF0C1518;
            heroLine = 0xFF27483B;
            warnSoft = 0xFF33280F;
            dangerSoft = 0xFF351B1A;
            info = 0xFF87C9FF;
        } else {
            bg = 0xFFEEF5F0;
            bgTop = 0xFFF8FCF9;
            surface = 0xFFFFFFFF;
            surfaceTop = 0xFFFFFEFF;
            surface2 = 0xFFE8F1EB;
            surface3 = 0xFFD7E5DC;
            text = 0xFF0B1A12;
            sub = 0xFF556A5E;
            faint = 0xFF7F9187;
            accent = 0xFF12875A;
            accentHi = 0xFF2AA675;
            accentInk = 0xFFFFFFFF;
            accentSoft = 0xFFD8EFE2;
            good = 0xFF1C9D62;
            warn = 0xFFA66A00;
            danger = 0xFFC93B30;
            line = 0xFFE0EBE3;
            border = 0xFFD6E5DB;
            heroTop = 0xFFE3F5EB;
            heroBottom = 0xFFFFFFFF;
            heroLine = 0xFFC2E1D0;
            warnSoft = 0xFFFBF0D6;
            dangerSoft = 0xFFFBE4E1;
            info = 0xFF1B6FA8;
        }
    }

    /** 读外观设置：dark / light / system；默认深色（参考图的主色调）。 */
    public static Ui of(Activity a) {
        String t = Prefs.getString(a, Prefs.K_THEME, "dark");
        boolean d;
        if ("dark".equals(t)) {
            d = true;
        } else if ("light".equals(t)) {
            d = false;
        } else {
            d = (a.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                    == Configuration.UI_MODE_NIGHT_YES;
        }
        return new Ui(a, a, d);
    }

    /** 服务/悬浮窗里用：固定深色。 */
    public static Ui dark(Context c) {
        return new Ui(null, c, true);
    }

    /** 把状态栏/导航栏也染成背景色，并切换深浅图标。 */
    public static void applyWindow(Activity a, boolean dark, int bg) {
        try {
            Window w = a.getWindow();
            w.setStatusBarColor(bg);
            w.setNavigationBarColor(bg);
            View dv = w.getDecorView();
            int f = dv.getSystemUiVisibility();
            if (Build.VERSION.SDK_INT >= 23) {
                if (dark) f &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                else f |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            }
            if (Build.VERSION.SDK_INT >= 26) {
                if (dark) f &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                else f |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            dv.setSystemUiVisibility(f);
        } catch (Throwable ignored) {
        }
    }

    public int dp(float v) {
        return Util.dp(c, v);
    }

    public GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private GradientDrawable grad(int top, int bottom, int stroke, float radiusDp) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
        g.setCornerRadius(dp(radiusDp));
        g.setDither(true);
        if (stroke != 0) g.setStroke(Math.max(1, dp(1)), stroke);
        return g;
    }

    /** 页面背景：从顶部带一点绿意的深色渐变到近黑。 */
    public GradientDrawable background() {
        return grad(bgTop, bg, 0, 0);
    }

    /** 普通卡片：上下有轻微明暗差，1dp 描边勾出边缘。 */
    public GradientDrawable cardDrawable() {
        return grad(surfaceTop, surface, border, 28f);
    }

    /** 重点卡片：带一点薄荷绿雾面的深色卡片。 */
    public GradientDrawable heroDrawable() {
        return grad(heroTop, heroBottom, heroLine, 30f);
    }

    /** 底部胶囊导航的底色。 */
    public GradientDrawable navDrawable() {
        return grad(surfaceTop, surface, border, 32f);
    }

    /** 带水波纹的圆角背景。 */
    public android.graphics.drawable.Drawable ripple(int color, float radiusDp) {
        GradientDrawable base = round(color, radiusDp);
        try {
            int ripple = isLightColor(color) ? 0x33000000 : 0x44FFFFFF;
            return new RippleDrawable(ColorStateList.valueOf(ripple), base, null);
        } catch (Throwable t) {
            return base;
        }
    }

    /** 只有按压水波纹、没有底色；用于列表行/导航项这种自己管背景的地方。 */
    public Drawable rippleMask(float radiusDp) {
        GradientDrawable mask = round(0xFFFFFFFF, radiusDp);
        try {
            return new RippleDrawable(ColorStateList.valueOf(
                    dark ? 0x33FFFFFF : 0x22000000), null, mask);
        } catch (Throwable t) {
            return mask;
        }
    }

    public GradientDrawable stroke(int color, int strokeColor, float radiusDp) {
        GradientDrawable g = round(color, radiusDp);
        g.setStroke(dp(1.2f), strokeColor);
        return g;
    }

    public static android.view.animation.Interpolator emphasized() {
        return new PathInterpolator(0.2f, 0f, 0f, 1f);
    }

    // ------------------------------------------------------------ 文本

    public TextView t(String s, float sp, int color, boolean bold) {
        TextView v = new TextView(c);
        v.setText(s);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setIncludeFontPadding(false);
        return v;
    }

    public TextView title(String s) {
        return t(s, 32f, text, true);
    }

    public TextView section(String s) {
        TextView v = t(s, 12f, sub, true);
        v.setLetterSpacing(0.08f);
        return v;
    }

    public TextView body(String s) {
        TextView v = t(s, 14f, sub, false);
        v.setLineSpacing(dp(4), 1f);
        return v;
    }

    // ------------------------------------------------------------ 布局

    public LinearLayout column() {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public LinearLayout row() {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public LinearLayout card() {
        LinearLayout l = column();
        l.setPadding(dp(20), dp(20), dp(20), dp(20));
        l.setBackground(cardDrawable());
        return l;
    }

    public View divider() {
        View v = new View(c);
        v.setBackgroundColor(line);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        p.topMargin = dp(12);
        p.bottomMargin = dp(12);
        v.setLayoutParams(p);
        return v;
    }

    // ------------------------------------------------------------ 图标

    public ImageView icon(int resId, int color, float sizeDp) {
        ImageView v = new ImageView(c);
        v.setImageResource(resId);
        v.setColorFilter(color);
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        v.setLayoutParams(p);
        return v;
    }

    public LinearLayout iconTile(int resId, int bgColor, int fgColor, float sizeDp) {
        LinearLayout tile = new LinearLayout(c);
        tile.setGravity(Gravity.CENTER);
        float radius = sizeDp * 0.34f;
        if (bgColor == accentSoft) {
            tile.setBackground(stroke(bgColor, heroLine, radius));
        } else if (bgColor == surface2 || bgColor == surface3 || bgColor == warnSoft) {
            tile.setBackground(stroke(bgColor, line, radius));
        } else {
            tile.setBackground(round(bgColor, radius));
        }
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        ImageView ic = icon(resId, fgColor, sizeDp * 0.52f);
        tile.addView(ic);
        tile.setLayoutParams(p);
        return tile;
    }

    // ------------------------------------------------------------ 按钮

    public Button primary(String text, View.OnClickListener l) {
        return button(text, accent, accentInk, l);
    }

    public Button ghost(String text, View.OnClickListener l) {
        return button(text, surface2, this.text, l);
    }

    /** 主按钮底：由上到下从亮薄荷过渡到主色。 */
    public Drawable primaryBg() {
        GradientDrawable base = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{accentHi, accent});
        base.setCornerRadius(dp(26));
        base.setDither(true);
        return rippleWrap(base, accent);
    }

    /** 次按钮底：比卡片略亮，带细描边。 */
    public Drawable ghostBg() {
        return rippleWrap(stroke(surface2, border, 26), surface2);
    }

    private Drawable rippleWrap(GradientDrawable base, int bgColor) {
        try {
            int ripple = isLightColor(bgColor) ? 0x33000000 : 0x44FFFFFF;
            return new RippleDrawable(ColorStateList.valueOf(ripple), base, null);
        } catch (Throwable t) {
            return base;
        }
    }

    public Button button(String text, int bgColor, int fgColor, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(fgColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(bgColor == accent ? primaryBg() : ghostBg());
        b.setStateListAnimator(null);
        b.setMinWidth(0);
        b.setMinHeight(0);
        b.setPadding(dp(14), 0, dp(14), 0);
        b.setMinHeight(dp(46));
        b.setGravity(Gravity.CENTER);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        b.setLayoutParams(p);
        return b;
    }

    /** 胶囊选择片（选中强调色）。 */
    public TextView chip(String text, boolean selected) {
        TextView v = t(text, 13f, selected ? accentInk : sub, true);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(14), dp(8), dp(14), dp(8));
        v.setBackground(round(selected ? accent : surface2, 99));
        return v;
    }

    // ------------------------------------------------------------ 表单

    public void styleSwitch(Switch s) {
        int[][] states = new int[][]{{android.R.attr.state_checked}, {}};
        try {
            s.setThumbTintList(new ColorStateList(states,
                    new int[]{dark ? 0xFF0B1E14 : 0xFFFFFFFF, 0xFFB9C4CA}));
            s.setTrackTintList(new ColorStateList(states,
                    new int[]{accent, surface3}));
        } catch (Throwable ignored) {
        }
    }

    public EditText numberInput(int value, int widthDp) {
        EditText e = new EditText(c);
        e.setText(String.valueOf(value));
        e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        e.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        e.setSingleLine(true);
        e.setTextColor(text);
        e.setBackground(stroke(surface2, border, 14));
        e.setPadding(dp(10), dp(6), dp(10), dp(6));
        e.setMinWidth(0);
        e.setMinHeight(0);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(widthDp),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        e.setLayoutParams(p);
        return e;
    }

    public boolean isLightColor(int color) {
        int r = (color >> 16) & 0xFF;
        int g = (color >> 8) & 0xFF;
        int b = color & 0xFF;
        return (r * 299 + g * 587 + b * 114) / 1000 > 150;
    }

    /** 淡入 + 上移。 */
    public void fadeUp(View v, long delayMs, long durationMs) {
        v.setAlpha(0f);
        v.setTranslationY(dp(14));
        v.animate().alpha(1f).translationY(0f)
                .setStartDelay(delayMs).setDuration(durationMs)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    /** 图标弹一下。 */
    public void pulse(View v) {
        v.setScaleX(0.82f);
        v.setScaleY(0.82f);
        v.animate().scaleX(1f).scaleY(1f).setDuration(280)
                .setInterpolator(new OvershootInterpolator(2.2f)).start();
    }

    /** 大数字滚动（从 from 到 to）。 */
    public static void countTo(final TextView tv, int from, int to) {
        ValueAnimator a = ValueAnimator.ofInt(from, to);
        a.setDuration(450);
        a.setInterpolator(new DecelerateInterpolator());
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator anim) {
                tv.setText(String.valueOf(anim.getAnimatedValue()));
            }
        });
        a.start();
    }

    /** 百分比文本：数字正常大小，% 号小一号并着色，作为一个整体居中。 */
    public static CharSequence percentText(int value, int suffixColor) {
        SpannableString s = new SpannableString(value + "%");
        int start = s.length() - 1;
        if (start >= 0) {
            s.setSpan(new RelativeSizeSpan(0.45f), start, s.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            s.setSpan(new ForegroundColorSpan(suffixColor), start, s.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return s;
    }

    /** 百分比的滚动数字动画，保留小一号的 %。 */
    public static void countToPercent(final TextView tv, int from, int to, final int suffixColor) {
        ValueAnimator a = ValueAnimator.ofInt(from, to);
        a.setDuration(450);
        a.setInterpolator(new DecelerateInterpolator());
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator anim) {
                tv.setText(percentText((Integer) anim.getAnimatedValue(), suffixColor));
            }
        });
        a.start();
    }

    public AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(c, dark
                ? android.R.style.Theme_Material_Dialog_Alert
                : android.R.style.Theme_Material_Light_Dialog_Alert);
    }

    // ------------------------------------------------------------ 进度条

    /** 圆角进度条：轨道 surface2，填充 accent；数值变化带缓动。 */
    public final class Bar extends View {
        private float ratio;
        private float target = -1f;
        private ValueAnimator animator;
        private int color = accent;
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        public Bar() {
            super(c);
        }

        public void setColor(int col) {
            if (color == col) return;
            color = col;
            invalidate();
        }

        public void setRatio(float r) {
            setRatio(r, true);
        }

        public void setRatio(float r, boolean animate) {
            r = Math.max(0f, Math.min(1f, r));
            if (Math.abs(r - target) < 0.004f) return;
            target = r;
            if (animator != null) animator.cancel();
            if (!animate || getWidth() == 0) {
                ratio = r;
                invalidate();
                return;
            }
            animator = ValueAnimator.ofFloat(ratio, r);
            animator.setDuration(450L);
            animator.setInterpolator(new DecelerateInterpolator());
            animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override
                public void onAnimationUpdate(ValueAnimator a) {
                    ratio = (Float) a.getAnimatedValue();
                    invalidate();
                }
            });
            animator.start();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int wm = MeasureSpec.getMode(widthMeasureSpec);
            int width;
            if (wm == MeasureSpec.EXACTLY) {
                width = MeasureSpec.getSize(widthMeasureSpec);
            } else if (wm == MeasureSpec.AT_MOST) {
                width = Math.min(MeasureSpec.getSize(widthMeasureSpec), dp(220));
            } else {
                width = dp(220);
            }
            int hm = MeasureSpec.getMode(heightMeasureSpec);
            int height = hm == MeasureSpec.EXACTLY ? MeasureSpec.getSize(heightMeasureSpec) : dp(10);
            setMeasuredDimension(width, height);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float h = getHeight();
            float r = h / 2f;
            trackPaint.setColor(surface2);
            canvas.drawRoundRect(0, 0, getWidth(), h, r, r, trackPaint);
            if (ratio > 0f) {
                fillPaint.setColor(color);
                canvas.drawRoundRect(0, 0, Math.max(h, getWidth() * ratio), h, r, r, fillPaint);
            }
        }
    }

    public Bar bar() {
        Bar b = new Bar();
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(10));
        b.setLayoutParams(p);
        return b;
    }

    // ------------------------------------------------------------ 圆环剂量

    /** 圆环进度：轨道 + 圆头弧线，末端带一个小圆点。 */
    public final class Ring extends View {
        private float ratio;
        private float target = -1f;
        private int color;
        private ValueAnimator animator;
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        public Ring() {
            super(c);
            color = accent;
            trackPaint.setStyle(Paint.Style.STROKE);
            trackPaint.setStrokeCap(Paint.Cap.ROUND);
            arcPaint.setStyle(Paint.Style.STROKE);
            arcPaint.setStrokeCap(Paint.Cap.ROUND);
        }

        public void setColor(int col) {
            if (color == col) return;
            color = col;
            invalidate();
        }

        public void setRatio(float r) {
            setRatio(r, true);
        }

        public void setRatio(float r, boolean animate) {
            r = Math.max(0f, Math.min(1f, r));
            if (Math.abs(r - target) < 0.004f) return;
            target = r;
            if (animator != null) animator.cancel();
            if (!animate || getWidth() == 0) {
                ratio = r;
                invalidate();
                return;
            }
            animator = ValueAnimator.ofFloat(ratio, r);
            animator.setDuration(560L);
            animator.setInterpolator(emphasized());
            animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override
                public void onAnimationUpdate(ValueAnimator a) {
                    ratio = (Float) a.getAnimatedValue();
                    invalidate();
                }
            });
            animator.start();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int wm = MeasureSpec.getMode(widthMeasureSpec);
            int hm = MeasureSpec.getMode(heightMeasureSpec);
            int w = wm == MeasureSpec.EXACTLY ? MeasureSpec.getSize(widthMeasureSpec)
                    : Math.min(wm == MeasureSpec.AT_MOST ? MeasureSpec.getSize(widthMeasureSpec) : dp(132), dp(132));
            int h = hm == MeasureSpec.EXACTLY ? MeasureSpec.getSize(heightMeasureSpec)
                    : Math.min(hm == MeasureSpec.AT_MOST ? MeasureSpec.getSize(heightMeasureSpec) : dp(132), dp(132));
            setMeasuredDimension(w, h);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float stroke = dp(15);
            float pad = stroke / 2f + dp(2);
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float r = Math.min(getWidth(), getHeight()) / 2f - pad;
            if (r <= 0f) return;
            // 底环是剩余额度，已用部分从 12 点方向顺时针覆盖上去。
            trackPaint.setColor(accent);
            trackPaint.setStrokeWidth(stroke);
            arcPaint.setColor(color);
            arcPaint.setStrokeWidth(stroke);
            canvas.drawCircle(cx, cy, r, trackPaint);
            RectF oval = new RectF(cx - r, cy - r, cx + r, cy + r);
            if (ratio >= 0.999f) {
                Paint.Cap cap = arcPaint.getStrokeCap();
                arcPaint.setStrokeCap(Paint.Cap.BUTT);
                canvas.drawArc(oval, 0f, 360f, false, arcPaint);
                arcPaint.setStrokeCap(cap);
                return;
            }
            if (ratio <= 0.001f) return;
            float sweep = 360f * Math.min(1f, ratio);
            canvas.drawArc(oval, -90f, sweep, false, arcPaint);
        }
    }

    public Ring ring() {
        Ring r = new Ring();
        r.setLayoutParams(new LinearLayout.LayoutParams(dp(132), dp(132)));
        return r;
    }

    // ------------------------------------------------------------ 律动条

    /** 五根小律动条：播放时轻轻起伏，暂停时静止。 */
    public final class Wave extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean active;
        private float phase;
        private ValueAnimator animator;

        public Wave() {
            super(c);
        }

        public void setActive(boolean on) {
            if (active == on) {
                invalidate();
                return;
            }
            active = on;
            if (on) startAnim();
            else stopAnim();
            invalidate();
        }

        private void startAnim() {
            if (animator != null || getWindowVisibility() != VISIBLE) return;
            animator = ValueAnimator.ofFloat(0f, (float) (Math.PI * 2));
            animator.setDuration(1000L);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setInterpolator(new LinearInterpolator());
            animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override
                public void onAnimationUpdate(ValueAnimator a) {
                    phase = (Float) a.getAnimatedValue();
                    invalidate();
                }
            });
            animator.start();
        }

        private void stopAnim() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            stopAnim();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (visibility == VISIBLE) {
                if (active) startAnim();
            } else {
                stopAnim();
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int wm = MeasureSpec.getMode(widthMeasureSpec);
            int hm = MeasureSpec.getMode(heightMeasureSpec);
            int w = wm == MeasureSpec.EXACTLY ? MeasureSpec.getSize(widthMeasureSpec)
                    : Math.min(wm == MeasureSpec.AT_MOST ? MeasureSpec.getSize(widthMeasureSpec) : dp(44), dp(44));
            int h = hm == MeasureSpec.EXACTLY ? MeasureSpec.getSize(heightMeasureSpec)
                    : Math.min(hm == MeasureSpec.AT_MOST ? MeasureSpec.getSize(heightMeasureSpec) : dp(22), dp(22));
            setMeasuredDimension(w, h);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int n = 5;
            float gap = dp(2);
            float bw = (getWidth() - gap * (n - 1)) / n;
            float h = getHeight();
            paint.setColor(active ? accent : faint);
            for (int i = 0; i < n; i++) {
                float level;
                if (active) {
                    level = 0.28f + 0.72f * Math.abs((float) Math.sin(phase + i * 0.85f));
                } else {
                    level = 0.22f + (i % 2 == 0 ? 0.14f : 0f);
                }
                float bh = Math.max(dp(2), h * level);
                float x = i * (bw + gap);
                canvas.drawRoundRect(x, h - bh, x + bw, h, bw / 2f, bw / 2f, paint);
            }
        }
    }

    public Wave wave() {
        Wave w = new Wave();
        w.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(22)));
        return w;
    }

    // ------------------------------------------------------------ 呼吸光环

    /** 首次引导用：耳机图标外两圈扩散淡出的光环。 */
    public final class Pulse extends View {
        private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Drawable icon;
        private boolean active;
        private float t;
        private ValueAnimator animator;

        public Pulse(int iconRes) {
            super(c);
            halo.setStyle(Paint.Style.STROKE);
            halo.setStrokeWidth(dp(1.4f));
            disc.setColor(accentSoft);
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(dp(1f));
            rim.setColor(heroLine);
            Drawable d = null;
            try {
                d = c.getResources().getDrawable(iconRes, c.getTheme()).mutate();
                d.setColorFilter(accent, android.graphics.PorterDuff.Mode.SRC_IN);
            } catch (Throwable ignored) {
            }
            icon = d;
        }

        public void setActive(boolean on) {
            active = on;
            if (on) {
                if (animator == null) startAnim();
            } else {
                stopAnim();
            }
            invalidate();
        }

        private void startAnim() {
            if (animator != null || getWindowVisibility() != VISIBLE) return;
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(2400L);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setInterpolator(new LinearInterpolator());
            animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override
                public void onAnimationUpdate(ValueAnimator a) {
                    t = (Float) a.getAnimatedValue();
                    invalidate();
                }
            });
            animator.start();
        }

        private void stopAnim() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            stopAnim();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (visibility == VISIBLE) {
                if (active) startAnim();
            } else {
                stopAnim();
            }
        }

        @Override
        protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            if (visibility == VISIBLE) {
                if (active) startAnim();
            } else {
                stopAnim();
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int wm = MeasureSpec.getMode(widthMeasureSpec);
            int hm = MeasureSpec.getMode(heightMeasureSpec);
            int w = wm == MeasureSpec.EXACTLY ? MeasureSpec.getSize(widthMeasureSpec)
                    : Math.min(wm == MeasureSpec.AT_MOST ? MeasureSpec.getSize(widthMeasureSpec) : dp(58), dp(58));
            int h = hm == MeasureSpec.EXACTLY ? MeasureSpec.getSize(heightMeasureSpec)
                    : Math.min(hm == MeasureSpec.AT_MOST ? MeasureSpec.getSize(heightMeasureSpec) : dp(58), dp(58));
            setMeasuredDimension(w, h);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float size = Math.min(getWidth(), getHeight());
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float base = size * 0.30f;
            halo.setColor(accent);
            for (int i = 0; i < 2; i++) {
                float p = (t + i * 0.5f) % 1f;
                float r = base + (size * 0.48f - base) * p;
                halo.setAlpha((int) (120f * (1f - p)));
                if (r < size / 2f) canvas.drawCircle(cx, cy, r, halo);
            }
            canvas.drawCircle(cx, cy, base, disc);
            canvas.drawCircle(cx, cy, base, rim);
            if (icon != null) {
                float is = base * 1.65f;
                icon.setBounds((int) (cx - is / 2f), (int) (cy - is / 2f),
                        (int) (cx + is / 2f), (int) (cy + is / 2f));
                icon.draw(canvas);
            }
        }
    }

    public Pulse pulse(int iconRes) {
        Pulse p = new Pulse(iconRes);
        p.setLayoutParams(new LinearLayout.LayoutParams(dp(58), dp(58)));
        return p;
    }
}
