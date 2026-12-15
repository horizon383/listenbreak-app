# 听歇 · 界面设计文档

> 版本 0.2 · 2026-11-30
> 内容来源：对当前 App 首页截图 + `MainActivity.java` 的逐条评审、5 个参考 App 的优点提取、环形数据图选型。
> 用途：重做 UI 前先对齐"为什么改、改成什么样、怎么验收"。

> **说明：这是 0.2 时期的历史设计记录，不是当前版本的规范。**
> 其中的截图、控件数量和部分交互已经在 0.3–0.4 中重做；当前行为以 `README.md` 和源码为准。

---

## 目录

1. [结论](#1-结论)
2. [现状诊断（29 条）](#2-现状诊断)
3. [参考 App 优点提取](#3-参考-app-优点提取)
4. [10 条设计规则](#4-10-条设计规则)
5. [数据可视化：环形图](#5-数据可视化环形图)
6. [落地方案](#6-落地方案)
7. [设计 Token](#7-设计-token)
8. [改造清单（可勾选）](#8-改造清单)
9. [代码样板（RingView）](#9-代码样板ringview)

---

## 1. 结论

当前这版的问题在于**"把 Prefs 里每个 key 翻成一个控件，然后从标题往下摞"**，而不是"粗糙但能用"。

- 一个页面 5–6 屏、8 张同样的圆角卡片、19 个设置项、10 个按钮、0 个图标。
- 视觉全靠"卡片 + 边框"承载，没有字号层级、没有内容本身。
- 内容结构是**功能清单**，不是**用户的阅读顺序**。

改造方向一句话：**把"功能清单"改成"三件事"**——现在怎么样、这周怎么样、出问题时怎么办。

---

## 2. 现状诊断

### 2.1 一眼就想划走

| # | 问题 | 位置/证据 |
|---|---|---|
| 1 | **设置项没有标签，只有一列裸数字**（40 分钟、10 分钟、90 dB…） | 截图设置区；源码 `numRow()` 有 label，说明构建与源码不同步或标签渲染不可见 —— P0 |
| 2 | **每行设置占掉小半屏**，12 行吃掉 3 屏空白 | 源码 `margin(0,6,0,0)` 不应如此，需查多出来的高度来源 |
| 3 | **卡片全一样**：圆角 18dp / 内边距 16dp / 间距 12dp，共 8 张 | `card()` |
| 4 | **标题和正文一样大**：`h2()` 13sp、`p()` 13sp，全页字号挤在 12–16sp | `h2()` / `p()` |
| 5 | **0 图标、0 状态色块**，唯一可视化是 64dp 迷你柱状图 | `BarsView` |
| 6 | **空数据像坏了**：图表一片空白无空状态；7 行历史全是 0，重复 6 遍 | `refreshHistory()` |

### 2.2 会让人点错、改错

| # | 问题 | 位置/证据 |
|---|---|---|
| 7 | **颜色语义反了**：红给了"测试强提醒"；不可逆的"重置今日"是灰色且**无确认框** | `actionButton(...0xFFDC2626...)`、`resetTodayPrefs()` |
| 8 | **10 个按钮同一胶囊、同尺寸、同字重** | `actionButton()` |
| 9 | **按钮按下零反馈**：无 ripple、无按下态、`setStateListAnimator(null)` | `actionButton()` |
| 10 | **保存按钮在页面最底**，开关也是"改了不算数要滚到底再按保存"，无脏状态、无未保存提示 | `saveSettings()` |
| 11 | **"生成本周复盘"其实是发一条通知** | `WeeklyDigest.run()` + toast |
| 12 | **"导出 CSV"是开发者功能**，却和主操作并排 | `exportCsv()` |
| 13 | **权限引导入口出现两次**（顶部横幅 + "排查与权限"卡） | `tvBanner` / `tools` |
| 14 | **最大 CTA 是"暂停提醒 1 小时"**，时长写死不给选 | `btnPause` |
| 15 | **左右两列按钮语义混乱**，无主/次/危险三级 | `btns` / `btns2` |

### 2.3 文案与数据的硬伤

| # | 问题 | 位置/证据 |
|---|---|---|
| 16 | **同一份数据出现两遍**（剂量卡"今天：耳机 2 分…" vs 记录卡最后一行） | `tvToday` / `histBox` |
| 17 | **自相矛盾**：额度"还剩约 0 分"，而今天只听了 2 分 —— 计算或展示截断有 bug | `tvDoseLeft` |
| 18 | **硬编码文案会过期**：副标题"累计听满 40 分钟"、额度"80 dB 听 40 小时"写死，而设置可改 | `sub` / `tvDoseLeft` |
| 19 | **术语不解释**：剂量、暴露、本轮、待提醒点、宽限、防抖（`debounce` 直接漏到界面） | `numRow` 文案 |
| 20 | **单位两套**：设置"分钟" vs 表格"分"；dB 与 dBA 混用 | 全页 |
| 21 | **"（估算）""（参考 120 分钟）"撒满正文**，应收进一个 ⓘ 统一说明 | 全页 |
| 22 | **最重要的两段排最后**："出现这些先去看医生"和"这些数字的来路"在页尾、13sp 灰字、行距 1.0 | `red` / `sci` 卡 |
| 23 | **日期无今天/昨天/星期**，7 行都是 `11-24` 冷编号，且今天在最后一行，方向与柱状图相反 | `refreshHistory()` |

### 2.4 工艺细节

| # | 问题 | 位置/证据 |
|---|---|---|
| 24 | **两种时代控件拼在一起**：卡片是现代圆角浮层，输入框是 2015 年 Material 下划线（系统默认 EditText） | `numRow()` |
| 25 | **未定义主题**（`Theme.Material.Light.NoActionBar`，无 accent/控件样式），开关、进度条、Dialog、输入框全交给系统；页内出现两个青绿（`#0F766E` 与 `#009688`） | `AndroidManifest.xml` |
| 26 | **深色模式是坏的**：手写 `uiMode` 换卡片色，但 Manifest 固定 Light → 卡片变黑，控件仍是浅色 | `onCreate()` |
| 27 | **输入框位置在飘**：右对齐塞进固定 76dp 宽框，与左侧文字无共享基线 | `numRow()` |
| 28 | **进度条是装饰**：无刻度、无 100% 参照、超额不变色 | `pbDose` |
| 29 | **30 天柱状图用动态最大值归一化**：5% 也画满格；无固定 0–100% 轴、无警戒线、超额不变色 → 看不出"有没有超" | `BarsView.onDraw()` |
| 30 | **刷新时每 2 秒 `removeAllViews()` 重建历史列表**：会闪、掉帧、打断阅读 | `refresher` / `refreshHistory()` |
| 31 | **没处理 insets**：标题贴状态栏，底部版本号压导航栏 | `buildUi()` |
| 32 | **点标题 7 下切调试模式**，无提示；误触后"分钟"变"秒"，页面全乱 | `title.setOnClickListener` |

---

## 3. 参考 App 优点提取

### 3.1 AntennaPod（播客首页）—— 最实用，几乎可照抄

1. **大标题裸放**：40sp 粗体"首页"直接落在白底，右侧两个纯图标，无 AppBar、无阴影。
2. **分区标题必带"下一步"**：`继续收听` → `队列 →`；`最近更新` → `收件箱 →`。
3. **横向滑动代替纵向堆叠**，第三张卡右侧出血暗示可滑。
4. **列表行固定配方**（三行 + 右侧圆形描边动作按钮）：
   - 元信息 13sp 灰：`■ · 11月30日 · 198 MB`
   - 标题 17sp，两行省略
   - 时长 15sp 灰：`01:42:59`
5. **封面内叠信息**（角标 + 渐变兜底）。
6. **计数 badge 只在需要提醒时出现**（`最近更新 ⑦`、红色实心）。
7. **底栏选中态 = 药丸底 + 填充图标**。
8. **不用分割线**，靠留白分组。

### 3.2 Apple Music —— 层级教科书

1. **白底、零边框、零卡片**，层级只用字号 + 字重 + 灰度。
2. **Hero 图够大**（16:9，占小半屏），文字压图左下。
3. **圆角只两档**：大图 16–20dp，小图 8–12dp。
4. **横向容器右侧出血**。
5. **贴底悬浮 mini player**（圆角胶囊），常驻状态不占正文。
6. **加载态有文案**（`正在载入…` + 灰占位块）。
7. **底栏 3–5 项**，选中蓝填充 + 蓝字，全页只有一个强调色。

### 3.3 DroidDeck —— 氛围与主次

1. **整屏只有一个高饱和元素**（主按钮）。
2. **内容即背景**，四周渐隐到黑。
3. **实心主 CTA + 半透明幽灵次按钮**。
4. **纯图标底栏**，给内容让高度。
5. **品牌锁定**：logo + 大字放在左下，是"封面"不是"标题栏"。
6. **edge-to-edge**，深色是整体氛围而非"黑卡配白控件"。

### 3.4 DSH 新对话页 —— 空状态与亲和力

1. **问候 + 一个问题**（`下午好` / `今天想做点什么？`）。
2. **顶部胶囊分组**：独立圆角、浅灰底、互不抢视线。
3. **2×2 快捷卡**：彩色图标块（40dp）+ 黑字；**颜色只属于图标，不染整张卡**。
4. **大留白**，视线落在问候和四张卡。
5. **一条提示行收尾**（💡 + 13sp 灰字 + 右侧箭头）。
6. **吉祥物**：情绪锚点，不占功能位置。
7. **胶囊输入框**，左右圆形按钮。

---

## 4. 10 条设计规则

五个参考 App 的共同点，可直接当作验收标准。

| # | 规则 | 出处 |
|---|---|---|
| 1 | 一屏只讲一件事，分区不超过 3–4 个 | AntennaPod / Apple Music |
| 2 | 页面标题 40sp+ 裸放，不放 AppBar | 全部 |
| 3 | 分区标题必带一个"下一步"动作 | AntennaPod |
| 4 | 层级只用字号/字重/灰度，不用边框、不用底 | Apple Music |
| 5 | 横向滑动消化长内容，右侧出血暗示可滑 | AntennaPod / Apple Music |
| 6 | 列表行固定配方：图 + 元信息 + 标题 + 时长 + 右侧图标动作 | AntennaPod |
| 7 | 全页一个强调色；彩色只给图标/封面，不铺底 | 全部 |
| 8 | 重要内容配大图/大数字，不配大卡片 | Apple Music / DroidDeck |
| 9 | 常驻状态用贴底胶囊，不占正文 | Apple Music mini player |
| 10 | 所有空态/加载态都有文案，绝不空白 | Apple Music / DSH |

---

## 5. 数据可视化：环形图

"一个圆圈分割成几块、能快速看百分之几"——这组图表统称**环形图 / 甜甜圈图**。

### 5.1 四种变体

| 变体 | 说明 | 适用 | 代表场景 |
|---|---|---|---|
| **单值环形进度** | 一圈表达一个完成度，中间写大数字 | 单个 KPI | 本周剂量、步数完成度 |
| **多段环形图**（甜甜圈） | 一圈切若干段，**段间留 2–3dp 缝**，各一段色 | 组成占比 | 存储空间、电池耗电、身体成分 |
| **环形 KPI 组合** | 2×2 或 1×3 小环并排，中间小数字 | 一组相关指标 | 健身"活动/锻炼/站立" |
| **环形 + 刻度** | 外圈每 10% 一格刻度 | 需要精确定位 | 仪表盘类 |

### 5.2 关键参数

- 环宽（stroke）**12–16dp**；半径占容器 1/4 左右留内边距。
- 起点统一在 **12 点方向（-90°）**，顺时针增长。
- 单值中间数字 **≥40sp**；多段中间放合计值。
- 多段**超过 6 段不可读**；段与段之间必须有缝，否则分不清界限。
- 超额/危险态：环变红 + 出现 100% 参照标记。

### 5.3 用在哪

| 位置 | 形式 | 内容 |
|---|---|---|
| 主页 Hero | 单值环形 | 本周剂量 %，中间写"32%" + 一行"还剩 27 小时" |
| 副页/设置页顶部 | 多段环形 | 耳机 / 外放 / 手机外暴露 三段拼满一圈，中间合计 |
| 近 7 天 | 横向小卡，每卡一个迷你单值环 | 每天剂量，右侧出血 |

这就同时解决了第 28、29 条（进度条无参照、柱状图看不出超额）。

---

## 6. 落地方案

### 6.1 信息架构：首页只留三块

```
今天（40sp 页标题）
├─ Hero：单值环形剂量 + "今晚还能听 1 小时 20 分" + 状态点
├─ 本周：横向滑动小卡（近 7 天，右侧出血）+ 标题右侧"全部 →"
└─ 最近的记录：列表（AntennaPod 行配方），标题右侧"全部 →"
```

**设置整页搬走**，变成第二个 tab（或第二页），分三组：提醒时机 / 剂量参照 / 系统与权限。

### 6.2 逐条对应

| 规则 | 具体改法 |
|---|---|
| 2 + 8 | 「现在」「本周剂量」合并为 Hero；60–80sp 大数字 + 环形；删掉其余灰字 |
| 5 | 近 7 天改为横向小卡，不再用 7 行表格 |
| 6 | 历史行：左侧日期块 + "耳机 2 分 / 外放 0 分" + 右侧剂量百分比；**数字右对齐成列** |
| 7 | 全页只留一个青绿；红只给「重置今日」且移到设置页底部 + 确认框；测试按钮降为文字按钮 |
| 4 | 删除所有给文字/按钮加的彩色底块（"暂停提醒"全宽黑按钮最该删） |
| 9 | 「暂停提醒」改为贴底胶囊条或顶部 soft chip，不做 CTA |
| 1 + 3 | 主页三块，每块标题带"全部 →"；Settings 独立 |
| 10 | 空态文案："今天还没开始听，戴上耳机就会自动记录" |
| DSH 2×2 | 设置页入口用 2×2 彩色图标卡：提醒 / 音量 / 剂量 / 权限，点进去才看 19 项 |
| DroidDeck | 深色整体氛围：背景 `#0B0E14`，控件全部重新着色（顺带修第 26 条） |

### 6.3 可直接执行的动作

1. 设置项改为**行高 48–56dp 的分组列表**，控件换成 Stepper / Slider，去掉 12 个文本框与巨型卡片。
2. 保存改为**即改即存**（每次变更后自动写入，底部只保留"恢复默认"），消灭第 10 条。
3. 文案与数字**单一来源**：副标题、额度说明统一从 `Prefs` 读取（消灭第 18 条）。
4. 修「额度还剩 0 分」计算链路（第 17 条）—— 优先级高于任何美化。
5. 刷新循环改为**只更新文本字段**，不 `removeAllViews()`（第 30 条）。
6. 处理 window insets（第 31 条），去掉隐藏手势或改为长按版本号 + 提示（第 32 条）。

---

## 7. 设计 Token

```
字号    40 / 32 / 22 / 17 / 15 / 13 / 11
间距    4 / 8 / 12 / 16 / 24 / 32 / 48
内边距  页面左右 20–24；段间 28–32
圆角    12（小图）/ 16（大图）/ 20（卡）/ 999（胶囊）
颜色    1 强调 + 1 危险 + 3 灰阶 + 白底；不出现彩色卡片底
行高    列表行 72–88dp；设置行 48–56dp
环图    环宽 12–16dp，起点 -90°，单值数字 ≥40sp
```

### 配色（沿用现有变量名）

| 语义 | 浅色 | 深色 |
|---|---|---|
| 背景 cBg | `#F4F5F7` → 建议 `#FAFAFA` | `#0B1220` → 建议 `#0B0E14` |
| 卡面 cCard | `#FFFFFF` | `#111C2E` |
| 主文字 cText | `#0F172A` | `#E2E8F0` |
| 次文字 cSub | `#64748B` | `#94A3B8` |
| 强调 cAccent | `#0F766E` | `#14B8A6` |
| 危险 cDanger | `#DC2626` | `#F87171` |

> 强调色全页只出现一处主用途；进度条/开关等系统控件必须跟随 `cAccent`（通过主题定义，而不是默认 `#009688`）。

---

## 8. 改造清单

### P0（先修，影响数据可信度）

- [ ] 修「额度还剩约 0 分」计算/展示 bug（#17）
- [ ] 设置项标签必须可见，并修复构建与源码不同步（#1）
- [ ] 修设置区异常行高（#2）
- [ ] 「重置今日」加确认框并改为危险色（#7）
- [ ] 文案数字改为读 `Prefs`（#18）

### P1（结构与层级）

- [ ] 主页重排为 Hero / 本周 / 最近记录 三块（#3 #4 #5）
- [ ] 引入 `RingView` 替换 `ProgressBar` 与 `BarsView`（#28 #29）
- [ ] 设置页独立，分三组，行高 48–56dp（#8 #10 #24 #27）
- [ ] 按钮三级化：主 / 次 / 危险；删除装饰性彩色底（#8 #14）
- [ ] 空态与超额态各给一套明确视觉（#6）

### P2（工艺）

- [ ] 自定义主题，控件配色跟随 accent，修深色模式（#25 #26）
- [ ] 按钮加 ripple / 按下态（#9）
- [ ] 刷新改为字段更新（#30）
- [ ] 处理 insets（#31）
- [ ] 隐藏调试手势加提示或改长按（#32）

---

## 9. 代码样板：RingView

单文件、纯 Canvas、无依赖，同时支持单值与多段两种模式，可直接替换主页的 `ProgressBar`。

```java
package com.dsh.listenbreak;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** 环形图：单值进度 / 多段甜甜圈。 */
public class RingView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final float strokeDp = 14f;
    private final float gapDp = 2f;

    private float[] values = new float[0];   // 多段：各段占比（0–1 或实际值，自动归一）
    private int[] colors = new int[0];
    private float singlePct = 0f;            // 单值：0–1

    private int trackColor = 0xFFE2E8F0;
    private String bigText = "";
    private String subText = "";

    public RingView(Context c) {
        super(c);
        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        bgPaint.setStyle(Paint.Style.STROKE);
        textPaint.setTextAlign(Paint.Align.CENTER);
        subPaint.setTextAlign(Paint.Align.CENTER);
    }

    /** 单值模式 */
    public void setSingle(float pct, int color, String big, String sub) {
        singlePct = Math.max(0f, Math.min(1f, pct));
        values = null;
        colors = new int[]{color};
        bigText = big;
        subText = sub;
        invalidate();
    }

    /** 多段模式 */
    public void setSegments(float[] v, int[] c, String big, String sub) {
        values = v == null ? new float[0] : v.clone();
        colors = c == null ? new int[0] : c.clone();
        bigText = big;
        subText = sub;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int w = getWidth(), h = getHeight();
        final int size = Math.min(w, h);
        final float stroke = dp(strokeDp);
        final float pad = stroke / 2f + dp(2);
        float cx = w / 2f, cy = h / 2f;
        float r = size / 2f - pad;
        box.set(cx - r, cy - r, cx + r, cy + r);

        bgPaint.setStrokeWidth(stroke);
        bgPaint.setColor(trackColor);
        arcPaint.setStrokeWidth(stroke);

        if (values == null || values.length == 0) {
            // 单值：底环 + 进度弧
            canvas.drawArc(box, 0, 360f, false, bgPaint);
            arcPaint.setColor(colors.length > 0 ? colors[0] : trackColor);
            if (singlePct > 0f) {
                canvas.drawArc(box, -90f, 360f * singlePct, false, arcPaint);
            }
        } else {
            // 多段：按比例切，段间留 gap
            float total = 0f;
            for (float v : values) total += Math.max(0f, v);
            if (total <= 0f) {
                canvas.drawArc(box, 0, 360f, false, bgPaint);
            } else {
                float gapDeg = segments() > 1
                        ? (float) Math.toDegrees(dp(gapDp) * 2f / r) : 0f;
                float start = -90f;
                for (int i = 0; i < values.length; i++) {
                    float sweep = 360f * Math.max(0f, values[i]) / total;
                    if (sweep <= 0f) continue;
                    arcPaint.setColor(i < colors.length ? colors[i] : trackColor);
                    float drawSweep = Math.max(0f, sweep - gapDeg);
                    canvas.drawArc(box, start + gapDeg / 2f, drawSweep, false, arcPaint);
                    start += sweep;
                }
            }
        }

        // 中心文字
        textPaint.setColor(0xFF0F172A);
        textPaint.setTextSize(dp(36));
        textPaint.setFakeBoldText(true);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float textY = cy - (fm.ascent + fm.descent) / 2f;
        if (subText != null && subText.length() > 0) textY -= dp(9);
        if (bigText != null && bigText.length() > 0) {
            canvas.drawText(bigText, cx, textY, textPaint);
        }

        subPaint.setColor(0xFF64748B);
        subPaint.setTextSize(dp(12));
        Paint.FontMetrics sfm = subPaint.getFontMetrics();
        float subY = cy + (textY - cy) + dp(22) - (sfm.ascent + sfm.descent) / 2f + dp(6);
        if (subText != null && subText.length() > 0) {
            canvas.drawText(subText, cx, subY, subPaint);
        }
    }

    private int segments() {
        int n = 0;
        for (float v : values) if (v > 0f) n++;
        return n;
    }

    private float dp(float v) {
        return Util.dp(getContext(), v);
    }
}
```

### 用法

```java
// 主页 Hero：单值环形
RingView ring = new RingView(this);
LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(180), dp(180));
lp.gravity = Gravity.CENTER_HORIZONTAL;
int pct = (int) Math.round(e.weekDosePct());
ring.setSingle(pct / 100f, pct >= 100 ? cDanger : cAccent,
        pct + "%", "本周剂量");
hero.addView(ring, lp);

// 副页：多段甜甜圈（耳机 / 外放 / 外部暴露）
ring.setSegments(
        new float[]{hpMin, spMin, extMin},
        new int[]{cAccent, 0xFF38BDF8, 0xFFF59E0B},
        Util.fmtShort(hpMin + spMin + extMin), "本周合计");
```

### 注意事项

- 文字颜色目前硬编码，接入时改为跟随 `dark` 分支传入。
- 单值超额（≥100%）时颜色切 `cDanger`，并考虑在 100% 处画一条参照刻线。
- 刷新时只调用 `setSingle()/setSegments()`，不要重建 View（对应第 30 条）。

---

## 附录：评审依据

- 首页截图（228×2560，2026-11-30）
- `listenbreak/java/com/dsh/listenbreak/MainActivity.java`（880 行）
- `listenbreak/AndroidManifest.xml`（主题：`Theme.Material.Light.NoActionBar`）
- 参考图 5 张：AntennaPod、Apple Music ×2、DroidDeck、DSH 新对话页
