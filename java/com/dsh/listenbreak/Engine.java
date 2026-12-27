package com.dsh.listenbreak;

import android.content.ComponentName;
import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * 计时引擎：每 1 秒读一次系统媒体会话，累计收听时长与声剂量，并在曲目结束时决定提醒。
 *
 * 规则（都可在设置里改）：
 *  - 累计到阈值 → 待提醒；曲目结束（播完/切歌/暂停宽限后）→ 强提醒；
 *  - 长曲先弱提醒；提醒后冷却清零；中断太久清零；
 *  - 耳机时段按音量估算剂量（H.870），每周额度用完提醒一次；
 *  - 状态全部落盘，进程被杀/重启后恢复，不重复提醒。
 */
public class Engine {
    static final String TAG = "ListenBreak";
    private static final long MAX_DT_MS = 60000L;
    private static final long HEARTBEAT_MS = 90000L;
    private static final long REST_MIN_MS = 5L * 60000L;

    private static Engine inst;

    public static synchronized Engine get(Context c) {
        if (inst == null) inst = new Engine(c.getApplicationContext());
        return inst;
    }

    public static Engine peek() {
        return inst;
    }

    final Context ctx;
    /** 计时线程：tick 里的媒体会话 / 音量 / 设备查询都是 binder 调用，放到后台线程避免卡界面。 */
    private HandlerThread tickThread;
    private Handler tickHandler;
    private MediaSessionManager msm;
    private final List<MediaController> sessions = new ArrayList<>();
    private boolean listenerRegistered;
    private volatile boolean started;
    private long lastRefresh;

    // 本轮 / 今日
    volatile long sessionMs, trackMs, dayHp, daySp, dayRem;
    volatile double dayDose;
    long dayVolSum, dayVolMs;
    String day;
    volatile String curPkg = "", curTitle = "", curArtist = "";
    volatile boolean armed, longWarned, lastPlaying;
    /** 只有数据真正变了才落盘，避免空闲时每 15 秒白白序列化整份历史。 */
    private boolean sessDirty, dayDirty;

    private long pausedSince, lastStrongAt, lastWeakAt, resetAt, lastTick, lastFlush;
    private long pendingEndAt, lastTrackPlayedMs;
    private String lastKey;
    private long lastHpCheck;
    private boolean lastHp;
    private long lastVolCheck, lastVolIndex, lastVolMax, lastVolPct;
    private long highVolSince;
    private long restEnd, lastRestUpdate;
    private double weekCache;
    private long weekCacheAt;

    private final MediaSessionManager.OnActiveSessionsChangedListener sessionListener =
            new MediaSessionManager.OnActiveSessionsChangedListener() {
                @Override
                public void onActiveSessionsChanged(List<MediaController> controllers) {
                    synchronized (Engine.this) {
                        sessions.clear();
                        if (controllers != null) sessions.addAll(controllers);
                        lastRefresh = SystemClock.elapsedRealtime();
                    }
                }
            };

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!started) return;
            try {
                tick();
            } catch (Throwable t) {
                Log.w(TAG, "tick failed", t);
                Diagnostics.add("tick 异常：" + t);
            }
            Handler h = tickHandler;
            if (started && h != null) h.postDelayed(this, 1000L);
        }
    };

    private Engine(Context c) {
        ctx = c;
        day = Prefs.todayKey();
        try {
            msm = (MediaSessionManager) c.getSystemService(Context.MEDIA_SESSION_SERVICE);
        } catch (Throwable t) {
            msm = null;
        }
    }

    public synchronized void start() {
        if (started) return;
        started = true;
        loadToday();
        restoreSession();
        sessDirty = false;
        dayDirty = false;
        lastTick = SystemClock.elapsedRealtime();
        attachSessions();
        if (tickThread == null) {
            tickThread = new HandlerThread("listenbreak-engine");
            tickThread.start();
            tickHandler = new Handler(tickThread.getLooper());
        }
        tickHandler.removeCallbacks(ticker);
        tickHandler.postDelayed(ticker, 300L);
        Diagnostics.add("引擎启动，会话数=" + sessions.size());
    }

    public synchronized void stop() {
        started = false;
        if (tickHandler != null) tickHandler.removeCallbacks(ticker);
        if (restEnd > 0) {
            restEnd = 0;
            Reminders.cancelRest(ctx);
        }
        flushNow();
        Diagnostics.add("引擎停止");
    }

    public boolean isStarted() {
        return started;
    }

    // ------------------------------------------------------------ 媒体会话

    private ComponentName cn() {
        return new ComponentName(ctx, MusicListenerService.class);
    }

    private void attachSessions() {
        if (msm == null) {
            Diagnostics.add("MediaSessionManager 不可用");
            return;
        }
        try {
            if (!listenerRegistered) {
                msm.addOnActiveSessionsChangedListener(sessionListener, cn());
                listenerRegistered = true;
            }
            refreshNow();
        } catch (Throwable t) {
            Diagnostics.add("附加媒体会话失败：" + t);
        }
    }

    private void refreshNow() {
        if (msm == null) return;
        try {
            sessions.clear();
            List<MediaController> l = msm.getActiveSessions(cn());
            if (l != null) sessions.addAll(l);
            lastRefresh = SystemClock.elapsedRealtime();
        } catch (Throwable t) {
            Diagnostics.add("读取媒体会话失败：" + t);
        }
    }

    private MediaController pickPlaying() {
        if (sessions.isEmpty() && SystemClock.elapsedRealtime() - lastRefresh > 5000L) {
            refreshNow();
        }
        MediaController best = null;
        long bestAt = Long.MIN_VALUE;
        for (int i = 0; i < sessions.size(); i++) {
            MediaController mc = sessions.get(i);
            if (mc == null) continue;
            try {
                PlaybackState ps = mc.getPlaybackState();
                if (ps == null || ps.getState() != PlaybackState.STATE_PLAYING) continue;
                long at = ps.getLastPositionUpdateTime();
                if (best == null || at > bestAt) {
                    best = mc;
                    bestAt = at;
                }
            } catch (Throwable ignored) {
            }
        }
        return best;
    }

    private static String meta(MediaMetadata m, String key) {
        if (m == null) return "";
        try {
            String s = m.getString(key);
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    // ------------------------------------------------------------ 计时

    private long triggerMs() {
        int m = Prefs.getInt(ctx, Prefs.K_TRIGGER, Prefs.DEF_TRIGGER);
        return Prefs.getBool(ctx, Prefs.K_DEBUG, false) ? m * 1000L : m * 60000L;
    }

    private long longTrackMs() {
        int m = Prefs.getInt(ctx, Prefs.K_LONG, Prefs.DEF_LONG);
        return Prefs.getBool(ctx, Prefs.K_DEBUG, false) ? m * 1000L : m * 60000L;
    }

    private long pauseResetMs() {
        int m = Prefs.getInt(ctx, Prefs.K_PAUSE_RESET, Prefs.DEF_PAUSE_RESET);
        return Prefs.getBool(ctx, Prefs.K_DEBUG, false) ? m * 1000L : m * 60000L;
    }

    private int coolSec() {
        return Prefs.getInt(ctx, Prefs.K_COOLDOWN, Prefs.DEF_COOLDOWN);
    }

    private synchronized void tick() {
        long nowE = SystemClock.elapsedRealtime();
        long nowW = System.currentTimeMillis();
        rollDay(nowW);

        long gap = nowE - lastTick;
        if (lastTick > 0L && gap > HEARTBEAT_MS) {
            Diagnostics.add("心跳空档 " + (gap / 1000L) + "s，重建会话");
            refreshNow();
        }
        if (resetAt > 0L && nowE >= resetAt) resetRound();

        // pickPlaying 只返回正在播放的会话，不再重复读一次 PlaybackState。
        MediaController mc = pickPlaying();
        boolean playing = mc != null;

        long dt = Logic.capDt(nowE - lastTick, MAX_DT_MS);
        lastTick = nowE;

        if (playing) {
            pendingEndAt = 0L;
            String pkg = mc.getPackageName();
            MediaMetadata md = null;
            try {
                md = mc.getMetadata();
            } catch (Throwable ignored) {
            }
            String title = meta(md, MediaMetadata.METADATA_KEY_TITLE);
            String artist = meta(md, MediaMetadata.METADATA_KEY_ARTIST);
            String key = pkg + "|" + title + "|" + artist;

            if (lastPlaying && lastKey != null && !lastKey.equals(key)) {
                endTrack(nowE, lastTrackPlayedMs);
                trackMs = 0L;
                longWarned = false;
                sessDirty = true;
            }
            if (lastPlaying) {
                sessionMs += dt;
                trackMs += dt;
                lastTrackPlayedMs = trackMs;
                if (isHeadphone()) {
                    dayHp += dt;
                    addDose(dt);
                } else {
                    daySp += dt;
                }
                sessDirty = true;
                dayDirty = true;
            }
            if (!lastPlaying || !key.equals(lastKey == null ? "" : lastKey)) sessDirty = true;
            lastPlaying = true;
            pausedSince = 0L;
            lastKey = key;
            curPkg = pkg;
            curTitle = title;
            curArtist = artist;
            if (!remindersPaused()) {
                checkThresholds(nowE);
                checkDailyBudget();
                checkVolumeNag(nowE);
                checkDoseLimit();
            }
            if (restEnd > 0L) {
                restEnd = 0L;
                Reminders.cancelRest(ctx);
                Diagnostics.add("音乐恢复，取消休息倒计时");
            }
        } else {
            if (lastPlaying) {
                lastPlaying = false;
                pausedSince = nowE;
                sessDirty = true;
                int grace = Prefs.getInt(ctx, Prefs.K_GRACE_SEC, Prefs.DEF_GRACE);
                pendingEndAt = nowE + Math.max(0, grace) * 1000L;
            } else if (Logic.graceOver(nowE, pendingEndAt)) {
                pendingEndAt = 0L;
                endTrack(nowE, lastTrackPlayedMs);
            } else if (Logic.shouldResetAfterPause(nowE, pausedSince,
                    Prefs.getInt(ctx, Prefs.K_PAUSE_RESET, Prefs.DEF_PAUSE_RESET))) {
                resetRound();
            }
        }
        updateRest(nowE);
        flushIfNeeded(nowW);
    }

    /** 主页「暂停提醒 1 小时」和强提醒里的「再听 10 分钟」期间，所有提醒都先收起来。 */
    private boolean remindersPaused() {
        long now = System.currentTimeMillis();
        return now < Prefs.getLong(ctx, Prefs.K_PAUSE_UNTIL, 0L)
                || now < Prefs.getLong(ctx, Prefs.K_SNOOZE_UNTIL, 0L);
    }

    private void checkThresholds(long nowE) {
        if (!armed && sessionMs >= triggerMs()) {
            armed = true;
            sessDirty = true;
            Diagnostics.add("进入待提醒（" + (sessionMs / 1000L) + "s）");
        }
        if (armed && !longWarned && trackMs >= longTrackMs()
                && Prefs.getBool(ctx, Prefs.K_LONG_WEAK, true)
                && Logic.cooldownOk(nowE, lastWeakAt, coolSec())) {
            longWarned = true;
            lastWeakAt = nowE;
            sessDirty = true;
            flushNow();
            Reminders.weakTrack(ctx, this);
            Diagnostics.add("长曲弱提醒");
        }
    }

    private void endTrack(long nowE, long playedMs) {
        if (!armed) return;
        int debounce = Prefs.getInt(ctx, Prefs.K_DEBOUNCE_SEC, Prefs.DEF_DEBOUNCE);
        if (!Logic.trackLongEnough(playedMs, debounce)) {
            Diagnostics.add("短曲防抖，跳过（" + (playedMs / 1000L) + "s）");
            return;
        }
        int cool = coolSec();
        if (!Logic.cooldownOk(nowE, lastStrongAt, cool)) return;
        long wall = System.currentTimeMillis();
        long pauseUntil = Prefs.getLong(ctx, Prefs.K_PAUSE_UNTIL, 0L);
        if (wall < pauseUntil) {
            Diagnostics.add("提醒已暂停，跳过");
            resetAt = nowE + cool * 1000L;
            return;
        }
        long snoozeUntil = Prefs.getLong(ctx, Prefs.K_SNOOZE_UNTIL, 0L);
        if (wall < snoozeUntil) {
            Diagnostics.add("贪睡中，跳过");
            lastStrongAt = nowE;
            resetAt = nowE + cool * 1000L;
            sessDirty = true;
            flushNow();
            return;
        }
        lastStrongAt = nowE;
        resetAt = nowE + cool * 1000L;
        sessDirty = true;
        if (Prefs.getBool(ctx, Prefs.K_STRONG, true)) {
            dayRem += 1L;
            dayDirty = true;
            Reminders.strong(ctx, this);
            restEnd = nowE + REST_MIN_MS;
            lastRestUpdate = 0L;
            Reminders.startRest(ctx, REST_MIN_MS);
            Diagnostics.add("强提醒（本轮 " + (sessionMs / 60000L) + " 分钟）");
        }
        flushNow();
    }

    private void resetRound() {
        sessionMs = 0L;
        trackMs = 0L;
        lastTrackPlayedMs = 0L;
        armed = false;
        longWarned = false;
        pausedSince = 0L;
        lastStrongAt = 0L;
        lastWeakAt = 0L;
        resetAt = 0L;
        pendingEndAt = 0L;
        if (restEnd > 0L) {
            restEnd = 0L;
            Reminders.cancelRest(ctx);
        }
        lastTick = SystemClock.elapsedRealtime();
        sessDirty = true;
        dayDirty = true;
        flushNow();
        Diagnostics.add("本轮清零");
    }

    // ------------------------------------------------------------ 剂量与音量

    private void refreshVolume() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastVolCheck < 2000L) return;
        lastVolCheck = now;
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            int vol = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            lastVolIndex = vol;
            lastVolMax = max;
            lastVolPct = max > 0 ? Math.round(vol * 100f / max) : 0;
        } catch (Throwable t) {
            Diagnostics.add("读音量失败：" + t);
        }
    }

    private void addDose(long dt) {
        refreshVolume();
        int maxDb = Prefs.getInt(ctx, Prefs.K_MAX_DB, Prefs.DEF_MAX_DB);
        double db = DoseModel.dbFromVolume((int) lastVolIndex, (int) lastVolMax, maxDb);
        dayDose += DoseModel.dosePa2h(db, dt);
        dayVolSum += lastVolPct * dt;
        dayVolMs += dt;
    }

    private void checkVolumeNag(long nowE) {
        if (!Prefs.getBool(ctx, Prefs.K_VOL_NAG, true)) return;
        int need = Prefs.getInt(ctx, Prefs.K_VOL_NAG_PCT, Prefs.DEF_VOL_NAG_PCT);
        if (lastVolPct < need) {
            highVolSince = 0L;
            return;
        }
        if (highVolSince == 0L) {
            highVolSince = nowE;
            return;
        }
        int holdMin = Prefs.getInt(ctx, Prefs.K_VOL_NAG_MIN, Prefs.DEF_VOL_NAG_MIN);
        long hold = holdMin * (Prefs.getBool(ctx, Prefs.K_DEBUG, false) ? 1000L : 60000L);
        if (nowE - highVolSince < hold) return;
        String d = Prefs.todayKey();
        int cnt = d.equals(Prefs.getString(ctx, Prefs.K_VOL_NAG_DAY, ""))
                ? Prefs.getInt(ctx, Prefs.K_VOL_NAG_COUNT, 0) : 0;
        if (cnt >= 2) return;
        Prefs.putString(ctx, Prefs.K_VOL_NAG_DAY, d);
        Prefs.putInt(ctx, Prefs.K_VOL_NAG_COUNT, cnt + 1);
        highVolSince = nowE;
        Reminders.volumeNag(ctx, (int) lastVolPct);
        Diagnostics.add("音量提醒 " + lastVolPct + "%");
    }

    private void checkDailyBudget() {
        long limitMs = Prefs.getInt(ctx, Prefs.K_HP_DAILY, Prefs.DEF_HP_DAILY) * 60000L;
        if (dayHp >= limitMs) {
            String warned = Prefs.getString(ctx, Prefs.K_HP_WARN, "");
            if (!day.equals(warned)) {
                Prefs.putString(ctx, Prefs.K_HP_WARN, day);
                Reminders.dailyBudget(ctx, this);
                Diagnostics.add("耳机日时长到参考值");
            }
        }
        long spLimitMs = Prefs.getInt(ctx, Prefs.K_SP_DAILY, Prefs.DEF_SP_DAILY) * 60000L;
        if (daySp >= spLimitMs) {
            String warned = Prefs.getString(ctx, Prefs.K_SP_WARN_DAY, "");
            if (!day.equals(warned)) {
                Prefs.putString(ctx, Prefs.K_SP_WARN_DAY, day);
                Reminders.speakerBudget(ctx, this);
                Diagnostics.add("外放日时长到参考值");
            }
        }
    }

    private void checkDoseLimit() {
        String wk = Weeks.currentKey();
        if (wk.equals(Prefs.getString(ctx, Prefs.K_DOSE_WARN_WEEK, ""))) return;
        boolean child = Prefs.isChild(ctx);
        if (!Logic.doseOver(weekDose(), child, Prefs.getInt(ctx, Prefs.K_DOSE_LIMIT_PCT,
                Prefs.DEF_DOSE_LIMIT))) return;
        Prefs.putString(ctx, Prefs.K_DOSE_WARN_WEEK, wk);
        Reminders.weekLimit(ctx, this);
        Diagnostics.add("周剂量到上限");
    }

    // ------------------------------------------------------------ 耳机 / 音箱

    private boolean isHeadphone() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastHpCheck < 3000L) return lastHp;
        lastHpCheck = now;
        boolean hp = false;
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                boolean btAsHp = Prefs.getBool(ctx, Prefs.K_BT_AS_HEADPHONE, false);
                AudioDeviceInfo[] ds = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
                for (int i = 0; ds != null && i < ds.length; i++) {
                    int t = ds[i].getType();
                    if (t == AudioDeviceInfo.TYPE_WIRED_HEADSET
                            || t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                            || t == AudioDeviceInfo.TYPE_USB_HEADSET
                            || t == AudioDeviceInfo.TYPE_HEARING_AID
                            || t == 26 /* TYPE_BLE_HEADSET */) {
                        hp = true;
                        break;
                    }
                    if (t == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                            || t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) {
                        if (btAsHp) {
                            hp = true;
                            break;
                        }
                        CharSequence pn = ds[i].getProductName();
                        String n = pn == null ? "" : pn.toString().toLowerCase();
                        boolean speakerish = n.contains("speaker") || n.contains("音箱")
                                || n.contains("音响") || n.contains("soundbar")
                                || n.contains("bar") && n.contains("sound");
                        if (!speakerish) {
                            hp = true;
                            break;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Diagnostics.add("设备判断失败：" + t);
        }
        lastHp = hp;
        return hp;
    }

    // ------------------------------------------------------------ 日期与落盘

    private void loadToday() {
        day = Prefs.todayKey();
        JSONObject hist = Prefs.history(ctx);
        long[] d = Prefs.dayStats(hist, day);
        dayHp = d[0];
        daySp = d[1];
        dayRem = d[2];
        dayDose = Prefs.dayDose(hist, day);
    }

    private void restoreSession() {
        long at = Prefs.getLong(ctx, Prefs.K_SESS_AT, 0L);
        long ms = Prefs.getLong(ctx, Prefs.K_SESS_MS, 0L);
        if (at > 0L && ms > 0L && System.currentTimeMillis() - at < 10L * 60000L) {
            sessionMs = ms;
            armed = Prefs.getBool(ctx, Prefs.K_SESS_ARMED, false);
            long nowE0 = SystemClock.elapsedRealtime();
            long nowW0 = System.currentTimeMillis();
            long sw = Prefs.getLong(ctx, Prefs.K_SESS_STRONG_WALL, 0L);
            long ww = Prefs.getLong(ctx, Prefs.K_SESS_WEAK_WALL, 0L);
            lastStrongAt = sw > 0L ? nowE0 - (nowW0 - sw) : 0L;
            lastWeakAt = ww > 0L ? nowE0 - (nowW0 - ww) : 0L;
            lastKey = Prefs.getString(ctx, Prefs.K_SESS_KEY, "");
            longWarned = Prefs.getBool(ctx, Prefs.K_SESS_LONG_WARNED, false);
            Diagnostics.add("恢复会话 " + (ms / 1000L) + "s，armed=" + armed);
        }
    }


    private void rollDay(long nowW) {
        String k = Prefs.dayKey(nowW);
        if (k.equals(day)) return;
        if (dayDirty) {
            flushDay();
            dayDirty = false;
        }
        day = k;
        JSONObject hist = Prefs.history(ctx);
        long[] d = Prefs.dayStats(hist, day);
        dayHp = d[0];
        daySp = d[1];
        dayRem = d[2];
        dayDose = Prefs.dayDose(hist, day);
        dayVolSum = 0L;
        dayVolMs = 0L;
        highVolSince = 0L;
        weekCacheAt = 0L;
        Diagnostics.add("跨天滚动到 " + day);
    }

    private void flushIfNeeded(long nowW) {
        if ((sessDirty || dayDirty) && nowW - lastFlush >= 15000L) flushNow();
    }

    /** 把有变化的数据一次性写回：历史只序列化一次，会话状态合并成一次 apply。 */
    public synchronized void flushNow() {
        lastFlush = System.currentTimeMillis();
        if (dayDirty) {
            flushDay();
            dayDirty = false;
        }
        if (sessDirty) {
            flushSession();
            sessDirty = false;
        }
    }

    private void flushSession() {
        long nowE = SystemClock.elapsedRealtime();
        long nowW = System.currentTimeMillis();
        Prefs.sp(ctx).edit()
                .putLong(Prefs.K_SESS_MS, sessionMs)
                .putLong(Prefs.K_SESS_AT, nowW)
                .putBoolean(Prefs.K_SESS_ARMED, armed)
                .putLong(Prefs.K_SESS_STRONG_WALL,
                        lastStrongAt > 0L ? nowW - (nowE - lastStrongAt) : 0L)
                .putLong(Prefs.K_SESS_WEAK_WALL,
                        lastWeakAt > 0L ? nowW - (nowE - lastWeakAt) : 0L)
                .putString(Prefs.K_SESS_KEY, lastKey == null ? "" : lastKey)
                .putBoolean(Prefs.K_SESS_LONG_WARNED, longWarned)
                .apply();
    }

    private void flushDay() {
        final String dayKey = day;
        boolean ok = Prefs.updateHistory(ctx, new Prefs.HistoryEdit() {
            @Override
            public void apply(JSONObject hist) throws Exception {
                JSONObject o = hist.optJSONObject(dayKey);
                if (o == null) o = new JSONObject();
                o.put("hp", dayHp);
                o.put("sp", daySp);
                o.put("rem", dayRem);
                o.put("dose", Math.round(dayDose * 1e9) / 1e9);
                o.put("volPct", dayVolMs > 0L ? dayVolSum / dayVolMs : 0L);
                hist.put(dayKey, o);
                if (hist.length() > 120) {
                    List<String> keys = new ArrayList<>();
                    Iterator<String> it = hist.keys();
                    while (it.hasNext()) keys.add(it.next());
                    Collections.sort(keys);
                    for (int i = 0; i < keys.size() - 120; i++) hist.remove(keys.get(i));
                }
            }
        });
        if (!ok) Log.w(TAG, "flush history failed");
    }

    // ------------------------------------------------------------ 休息倒计时

    private void updateRest(long nowE) {
        if (restEnd <= 0L) return;
        long left = restEnd - nowE;
        if (left <= 0L) {
            restEnd = 0L;
            Reminders.cancelRest(ctx);
            Diagnostics.add("休息倒计时结束");
            return;
        }
        if (nowE - lastRestUpdate >= 15000L) {
            lastRestUpdate = nowE;
            Reminders.updateRest(ctx, left);
        }
    }

    // ------------------------------------------------------------ 对外数据

    /** {今日耳机ms, 今日外放ms, 今日提醒次数, 本轮累计ms, 本曲累计ms} */
    public synchronized long[] snapshot() {
        return new long[]{dayHp, daySp, dayRem, sessionMs, trackMs};
    }

    public boolean isPlayingNow() {
        return lastPlaying;
    }

    public boolean isArmedNow() {
        return armed;
    }

    public String currentTrack() {
        String t = curTitle;
        String a = curArtist;
        if (t.length() == 0 && a.length() == 0) return "";
        if (a.length() == 0) return t;
        if (t.length() == 0) return a;
        return t + " · " + a;
    }

    public String currentPackage() {
        return curPkg;
    }

    public synchronized int volumePct() {
        refreshVolume();
        return (int) lastVolPct;
    }

    public synchronized int currentDb() {
        refreshVolume();
        return (int) Math.round(DoseModel.dbFromVolume((int) lastVolIndex, (int) lastVolMax,
                Prefs.getInt(ctx, Prefs.K_MAX_DB, Prefs.DEF_MAX_DB)));
    }

    public double todayDose() {
        return dayDose;
    }

    /** 本周（周一起）累计剂量，含今天实时值。 */
    public synchronized double weekDose() {
        long now = System.currentTimeMillis();
        if (weekCacheAt > 0L && now - weekCacheAt < 5000L) return weekCache;
        double sum = dayDose;
        JSONObject hist = Prefs.history(ctx);
        List<String> days = Weeks.days(now);
        for (int i = 0; i < days.size() - 1; i++) {
            sum += Prefs.dayDose(hist, days.get(i));
        }
        weekCache = sum;
        weekCacheAt = now;
        return sum;
    }

    public double weekDosePct() {
        return DoseModel.dosePct(weekDose(), Prefs.isChild(ctx));
    }

    public double minutesLeftAtCurrentVolume() {
        return DoseModel.minutesLeft(currentDb(), weekDose(), Prefs.isChild(ctx));
    }

    public long minutesLeftTodayAtCurrentVolume() {
        return DoseModel.minutesLeftToday(currentDb(), dayDose, weekDose(),
                Prefs.isChild(ctx));
    }

    public long lastTickAgeMs() {
        if (lastTick <= 0L) return -1L;
        return SystemClock.elapsedRealtime() - lastTick;
    }

    public synchronized int sessionsCount() {
        return sessions.size();
    }

    public synchronized void resetRoundNow() {
        resetRound();
    }

    public synchronized void resetTodayNow() {
        dayHp = 0L;
        daySp = 0L;
        dayRem = 0L;
        dayDose = 0.0;
        dayVolSum = 0L;
        dayVolMs = 0L;
        highVolSince = 0L;
        Prefs.sp(ctx).edit()
                .remove(Prefs.K_HP_WARN)
                .remove(Prefs.K_SP_WARN_DAY)
                .remove(Prefs.K_VOL_NAG_DAY)
                .remove(Prefs.K_VOL_NAG_COUNT)
                .apply();
        weekCacheAt = 0L;
        dayDirty = true;
        sessDirty = true;
        flushNow();
    }

    /** 手动记录的暴露（演唱会等），计入今日剂量，并在历史里留一条明细。 */
    public synchronized void addManualExposure(final int db, final int minutes, final String src) {
        dayDose += DoseModel.dosePa2h(db, minutes * 60000L);
        weekCacheAt = 0L;
        final long at = System.currentTimeMillis();
        boolean ok = Prefs.updateHistory(ctx, new Prefs.HistoryEdit() {
            @Override
            public void apply(JSONObject hist) throws Exception {
                JSONObject o = hist.optJSONObject(day);
                if (o == null) o = new JSONObject();
                JSONArray arr = o.optJSONArray("exp");
                if (arr == null) arr = new JSONArray();
                JSONObject ev = new JSONObject();
                ev.put("at", at);
                ev.put("db", db);
                ev.put("min", minutes);
                ev.put("src", src);
                arr.put(ev);
                o.put("exp", arr);
                hist.put(day, o);
            }
        });
        if (!ok) Diagnostics.add("写入暴露明细失败");
        dayDirty = true;
        flushNow();
        Diagnostics.add("手动暴露：" + src + " " + db + "dB " + minutes + "min");
    }
}
