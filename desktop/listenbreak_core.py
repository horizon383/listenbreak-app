"""听歇（ListenBreak）桌面端核心：纯 Python，不依赖界面或 Windows API。

规则、剂量公式与 Android 端 Engine / Logic / DoseModel / Weeks 保持同一套口径：
  - 听满阈值进入「待提醒」，曲目结束（播完 / 切歌 / 暂停宽限）时强提醒；
  - 长曲先弱提醒；提醒后冷却清零；暂停太久清零；
  - 按系统音量估算 dB，按 WHO-ITU H.870 累计周剂量（成人 80 dB × 40 h，儿童 75 dB × 40 h）；
  - 日额度 = 周总额度 ÷ 7（展示用），额度提醒仍按周总额度；
  - 数据只存本机 JSON。
"""
from __future__ import annotations

import csv
import datetime as _dt
import io
import json
import math
import os
import tempfile
import time
from collections import deque
from dataclasses import dataclass, field
from typing import Callable, Dict, List, Optional

VERSION = "0.5.0"
APP_NAME = "听歇"
APP_NAME_EN = "ListenBreak"

# ---------------------------------------------------------------- 剂量模型（H.870）

ADULT_ALLOWANCE_PA2H = 1.6     # 80 dB × 40 h / 周
CHILD_ALLOWANCE_PA2H = 0.51    # 75 dB × 40 h / 周
ADULT_REF_DB = 80
CHILD_REF_DB = 75
DAYS_PER_WEEK = 7


def db_from_volume(vol_pct: float, max_db_at_full: float = 95.0) -> float:
    """音量百分比 → 估计声级。音量条按振幅线性，振幅减半 = -6 dB。"""
    if vol_pct is None or vol_pct <= 0:
        return 0.0
    ratio = min(1.0, max(0.0, float(vol_pct) / 100.0))
    if ratio <= 0.0:
        return 0.0
    return float(max_db_at_full) + 20.0 * math.log10(ratio)


def dose_pa2h(db: float, ms: float) -> float:
    """一段暴露折算的声剂量（Pa²h）。"""
    if ms is None or ms <= 0 or db is None or db <= 0:
        return 0.0
    p = 2e-5 * math.pow(10.0, db / 20.0)
    return p * p * (ms / 3600000.0)


def allowance_pa2h(child: bool) -> float:
    return CHILD_ALLOWANCE_PA2H if child else ADULT_ALLOWANCE_PA2H


def daily_allowance_pa2h(child: bool) -> float:
    return allowance_pa2h(child) / DAYS_PER_WEEK


def ref_db(child: bool) -> int:
    return CHILD_REF_DB if child else ADULT_REF_DB


def dose_pct(dose: float, child: bool) -> float:
    a = allowance_pa2h(child)
    return 0.0 if a <= 0 else dose / a * 100.0


def daily_dose_pct(today_dose: float, child: bool) -> float:
    a = daily_allowance_pa2h(child)
    return 0.0 if a <= 0 else today_dose / a * 100.0


def daily_remaining(today_dose: float, week_dose: float, child: bool) -> float:
    day_remain = max(0.0, daily_allowance_pa2h(child) - today_dose)
    week_remain = max(0.0, allowance_pa2h(child) - week_dose)
    return min(day_remain, week_remain)


def minutes_left(db: float, dose_used: float, child: bool) -> int:
    remain = max(0.0, allowance_pa2h(child) - dose_used)
    if db <= 0.0 or remain <= 0.0:
        return 0
    p = 2e-5 * math.pow(10.0, db / 20.0)
    hours = remain / (p * p)
    return int(round(hours * 60.0))


def minutes_left_today(db: float, today_dose: float, week_dose: float, child: bool) -> int:
    remain = daily_remaining(today_dose, week_dose, child)
    if db <= 0.0 or remain <= 0.0:
        return 0
    p = 2e-5 * math.pow(10.0, db / 20.0)
    hours = remain / (p * p)
    return int(round(hours * 60.0))


# ---------------------------------------------------------------- 纯规则（Logic）


def cooldown_ok(now_ms: int, last_at_ms: int, cool_sec: int) -> bool:
    if last_at_ms is None or last_at_ms <= 0:
        return True
    return now_ms - last_at_ms >= max(0, int(cool_sec)) * 1000


def grace_over(now_ms: int, pending_end_at: int) -> bool:
    return pending_end_at is not None and pending_end_at > 0 and now_ms >= pending_end_at


def track_long_enough(track_ms: int, debounce_sec: int) -> bool:
    return track_ms >= max(0, int(debounce_sec)) * 1000


def should_reset_after_pause(now_ms: int, paused_since_ms: int, pause_reset_min: int) -> bool:
    if not paused_since_ms or paused_since_ms <= 0:
        return False
    return now_ms - paused_since_ms >= max(1, int(pause_reset_min)) * 60000


def cap_dt(dt_ms: int, max_ms: int = 60000) -> int:
    if dt_ms is None or dt_ms < 0:
        return 0
    return min(int(dt_ms), int(max_ms))


def dose_over(week_dose: float, child: bool, limit_pct: int) -> bool:
    limit = 100 if not limit_pct or limit_pct <= 0 else limit_pct
    return dose_pct(week_dose, child) >= limit


# ---------------------------------------------------------------- 日期工具（Weeks）


def date_key_ms(ms: int) -> str:
    return _dt.datetime.fromtimestamp(ms / 1000.0).strftime("%Y-%m-%d")


def today_key() -> str:
    return _dt.date.today().isoformat()


def _monday_of(d: _dt.date) -> _dt.date:
    return d - _dt.timedelta(days=d.weekday())


def monday_start_ms(now_ms: int) -> int:
    d = _dt.date.fromtimestamp(now_ms / 1000.0)
    mon = _monday_of(d)
    dt = _dt.datetime.combine(mon, _dt.time.min)
    return int(dt.timestamp() * 1000)


def week_key_ms(now_ms: int) -> str:
    return date_key_ms(monday_start_ms(now_ms))


def week_days_ms(now_ms: int) -> List[str]:
    """本周一到今天（含）的日期键列表。"""
    today = _dt.date.fromtimestamp(now_ms / 1000.0)
    mon = _monday_of(today)
    out = []
    d = mon
    while d <= today:
        out.append(d.isoformat())
        d += _dt.timedelta(days=1)
    return out


def week_days_full_ms(any_ms: int) -> List[str]:
    """任意时刻所在周的周一到周日（固定 7 天）。"""
    d = _monday_of(_dt.date.fromtimestamp(any_ms / 1000.0))
    return [(d + _dt.timedelta(days=i)).isoformat() for i in range(7)]


def previous_monday_start_ms(now_ms: int) -> int:
    return monday_start_ms(now_ms) - 7 * 24 * 3600 * 1000


def next_monday_9am_ms(now_ms: int) -> int:
    mon = _monday_of(_dt.date.fromtimestamp(now_ms / 1000.0))
    nine = _dt.datetime.combine(mon, _dt.time(9, 0))
    ms = int(nine.timestamp() * 1000)
    if ms <= now_ms:
        ms = int((nine + _dt.timedelta(days=7)).timestamp() * 1000)
    return ms


def this_monday_9am_ms(now_ms: int) -> int:
    mon = _monday_of(_dt.date.fromtimestamp(now_ms / 1000.0))
    return int(_dt.datetime.combine(mon, _dt.time(9, 0)).timestamp() * 1000)


# ---------------------------------------------------------------- 格式化


def fmt_min(ms: float) -> str:
    m = int(round((ms or 0) / 60000.0))
    if m <= 0:
        return "0 分钟"
    if m < 60:
        return f"{m} 分钟"
    return f"{m // 60} 小时 {m % 60} 分钟"


def fmt_short(ms: float) -> str:
    m = int(round((ms or 0) / 60000.0))
    if m <= 0:
        return "0 分"
    if m < 60:
        return f"{m} 分"
    return f"{m // 60} 时 {m % 60} 分"


def fmt_pct(pct: float) -> str:
    if 0.0 < pct < 0.5:
        return "<1%"
    return f"{int(round(pct))}%"


def fmt_clock(ms: int) -> str:
    s = max(0, int(ms) // 1000)
    return f"{s // 60}:{s % 60:02d}"


# ---------------------------------------------------------------- 预设与默认值

SCENES = [
    ("演唱会 / 音乐节", 100, "站后排、带耳塞；前排音箱下面是危险区"),
    ("夜店 / 酒吧", 105, "别贴着音箱，中场去安静处"),
    ("KTV / 包厢", 95, "少飙高音，别对着音箱唱"),
    ("电影院", 90, "一般安全，动作片爆炸声偏响"),
    ("健身房团课", 90, "教练音响通常开得很大"),
    ("摩托车 / 骑行风噪", 95, "风噪是最被低估的伤耳源，建议耳塞"),
    ("打靶 / 爆竹", 130, "峰值级噪声，必须护听器，一次就可能永久损伤"),
]

DEFAULT_SETTINGS: Dict[str, object] = {
    # 规则
    "trigger_min": 40,
    "long_min": 10,
    "cooldown_sec": 60,
    "pause_reset_min": 10,
    "hp_daily_min": 120,
    "sp_daily_min": 240,
    "long_weak": True,
    "strong_on": True,
    "grace_pause_sec": 30,
    "debounce_track_sec": 20,
    "snooze_enabled": False,
    # 剂量
    "max_db": 95,
    "profile": "adult",          # adult / child
    "dose_limit_pct": 100,
    "vol_nag": True,
    "vol_nag_pct": 85,
    "vol_nag_min": 5,
    # 电脑端：输出设备怎么算耳机（auto 按设备名识别 / headphone 一律耳机 / speaker 一律外放）
    "output_mode": "auto",
    # 界面
    "theme": "dark",             # dark / light / system
    "debug_thresholds": False,
    "welcome_done": False,
    # 交互（毫秒时间戳）
    "pause_until": 0,
    "snooze_until": 0,
}

# Android 端 Prefs 的默认值，用于导入时对齐
HISTORY_LIMIT = 120

HEADPHONE_WORDS = (
    "耳机", "耳麦", "headphone", "headset", "earphone", "earbud", "airpod",
    "buds", "freebuds", "wh-1000", "wf-1000", "momentum", "beats", "iem",
)


def classify_headphone(device_name: str) -> bool:
    """按输出设备名粗略判断是不是耳机（蓝牙音箱名里含 speaker / 音箱 / bar 等算外放）。"""
    n = (device_name or "").lower()
    if not n:
        return False
    if any(w in n for w in ("speaker", "音箱", "音响", "soundbar", "回音壁")):
        return False
    return any(w in n for w in HEADPHONE_WORDS)


def default_data_dir() -> str:
    env = os.environ.get("LISTENBREAK_HOME")
    if env:
        return env
    appdata = os.environ.get("APPDATA")
    if appdata:
        return os.path.join(appdata, "ListenBreak")
    return os.path.join(os.path.expanduser("~"), ".listenbreak")


# ---------------------------------------------------------------- 采样数据


@dataclass
class Sample:
    playing: bool = False
    app: str = ""
    title: str = ""
    artist: str = ""
    volume_pct: int = 0
    muted: bool = False
    device_name: str = ""
    peak: float = 0.0
    source: str = "none"        # smtc / peak / none
    error: str = ""


# ---------------------------------------------------------------- 本地存储


class StateStore:
    def __init__(self, path: str):
        self.path = path
        self.data = self._load()

    def _load(self) -> dict:
        d = None
        try:
            with open(self.path, "r", encoding="utf-8") as f:
                d = json.load(f)
        except (OSError, ValueError):
            d = None
        if not isinstance(d, dict):
            d = {}
        settings = d.get("settings")
        if not isinstance(settings, dict):
            settings = {}
        merged = dict(DEFAULT_SETTINGS)
        merged.update(settings)
        d["settings"] = merged
        for k in ("history", "session", "flags"):
            if not isinstance(d.get(k), dict):
                d[k] = {}
        return d

    def save(self):
        try:
            os.makedirs(os.path.dirname(os.path.abspath(self.path)), exist_ok=True)
            fd, tmp = tempfile.mkstemp(prefix="state-", suffix=".tmp",
                                       dir=os.path.dirname(os.path.abspath(self.path)))
            with os.fdopen(fd, "w", encoding="utf-8") as f:
                json.dump(self.data, f, ensure_ascii=False, indent=1)
            os.replace(tmp, self.path)
        except OSError:
            pass

    # 便捷访问
    @property
    def settings(self) -> dict:
        return self.data["settings"]

    @property
    def history(self) -> dict:
        return self.data["history"]

    @property
    def session(self) -> dict:
        return self.data["session"]

    @property
    def flags(self) -> dict:
        return self.data["flags"]


# ---------------------------------------------------------------- 计时引擎


class ListenBreakEngine:
    """与 Android Engine 对应的桌面版计时引擎。notify(kind, payload) 由界面层接管提醒呈现。"""

    MAX_DT_MS = 60000
    REST_MS = 5 * 60000

    def __init__(self, store: StateStore, clock: Callable[[], float] = time.time):
        self.store = store
        self._clock = clock
        self.settings = store.settings
        self.history = store.history
        self.flags = store.flags
        self.session = store.session
        self.notify: Optional[Callable[[str, dict], None]] = None
        self.diag: deque = deque(maxlen=120)

        now = self.now_ms()
        self.day = date_key_ms(now)

        # 本轮 / 今日
        self.session_ms = 0
        self.track_ms = 0
        self.day_hp = 0
        self.day_sp = 0
        self.day_rem = 0
        self.day_dose = 0.0
        self.day_vol_sum = 0
        self.day_vol_ms = 0
        self.cur_app = ""
        self.cur_title = ""
        self.cur_artist = ""
        self.armed = False
        self.long_warned = False
        self.last_playing = False
        self.volume_pct = 0
        self.device_name = ""
        self.last_source = "none"

        self.paused_since = 0
        self.last_strong_at = 0
        self.last_weak_at = 0
        self.reset_at = 0
        self.pending_end_at = 0
        self.last_track_played_ms = 0
        self.last_key: Optional[str] = None
        self.high_vol_since = 0
        self.rest_end = 0
        self.last_rest_update = 0
        self.week_cache = 0.0
        self.week_cache_at = 0
        self.last_digest_check = 0

        self.session_dirty = False
        self.day_dirty = False
        self.last_flush = 0
        self.last_tick = now

        self._load_day()
        self._restore_session(now)
        self._diag("引擎启动")

    # ------------------------------------------------ 基础

    def now_ms(self) -> int:
        return int(self._clock() * 1000)

    def _diag(self, msg: str):
        try:
            ts = _dt.datetime.fromtimestamp(self.now_ms() / 1000.0).strftime("%m-%d %H:%M:%S")
            self.diag.append(f"{ts}  {msg}")
        except Exception:
            pass

    def diag_dump(self) -> str:
        return "\n".join(self.diag)

    def _emit(self, kind: str, payload: dict):
        cb = self.notify
        if cb is None:
            return
        try:
            cb(kind, payload)
        except Exception as e:  # 界面异常不能把引擎带崩
            self._diag(f"提醒回调失败：{e}")

    @property
    def debug(self) -> bool:
        return bool(self.settings.get("debug_thresholds", False))

    def _mins_ms(self, key: str, default: int) -> int:
        m = int(self.settings.get(key, default))
        return m * (1000 if self.debug else 60000)

    def _is_child(self) -> bool:
        return self.settings.get("profile", "adult") == "child"

    def _load_day(self):
        o = self.history.get(self.day) or {}
        self.day_hp = int(o.get("hp", 0) or 0)
        self.day_sp = int(o.get("sp", 0) or 0)
        self.day_rem = int(o.get("rem", 0) or 0)
        try:
            self.day_dose = float(o.get("dose", 0.0) or 0.0)
        except (TypeError, ValueError):
            self.day_dose = 0.0
        self.day_vol_sum = 0
        self.day_vol_ms = 0
        self.high_vol_since = 0

    def _restore_session(self, now: int):
        s = self.session
        try:
            at = int(s.get("at", 0) or 0)
            ms = int(s.get("ms", 0) or 0)
        except (TypeError, ValueError):
            return
        if at > 0 and ms > 0 and now - at < 10 * 60000:
            self.session_ms = ms
            self.armed = bool(s.get("armed", False))
            self.last_strong_at = int(s.get("strong_wall", 0) or 0)
            self.last_weak_at = int(s.get("weak_wall", 0) or 0)
            self.last_key = s.get("key", "") or ""
            self.long_warned = bool(s.get("long_warned", False))
            self._diag(f"恢复会话 {ms // 1000}s，armed={self.armed}")

    # ------------------------------------------------ 对外状态

    def snapshot(self):
        """(今日耳机ms, 今日外放ms, 今日提醒次数, 本轮累计ms, 本曲累计ms)"""
        return (self.day_hp, self.day_sp, self.day_rem, self.session_ms, self.track_ms)

    def is_playing_now(self) -> bool:
        return self.last_playing

    def is_armed_now(self) -> bool:
        return self.armed

    def current_track(self) -> str:
        t, a = self.cur_title, self.cur_artist
        if not t and not a:
            return ""
        if not a:
            return t
        if not t:
            return a
        return f"{t} · {a}"

    def today_dose(self) -> float:
        return self.day_dose

    def current_db(self) -> int:
        return int(round(db_from_volume(self.volume_pct, int(self.settings.get("max_db", 95)))))

    def is_headphone(self, device_name: str) -> bool:
        mode = self.settings.get("output_mode", "auto")
        if mode == "headphone":
            return True
        if mode == "speaker":
            return False
        return classify_headphone(device_name)

    def week_dose(self) -> float:
        now = self.now_ms()
        if self.week_cache_at > 0 and now - self.week_cache_at < 5000:
            return self.week_cache
        total = self.day_dose
        for k in week_days_ms(now):
            if k == self.day:
                continue
            try:
                o = self.history.get(k) or {}
                total += float(o.get("dose", 0.0) or 0.0)
            except (TypeError, ValueError):
                pass
        self.week_cache = total
        self.week_cache_at = now
        return total

    def week_dose_pct(self) -> float:
        return dose_pct(self.week_dose(), self._is_child())

    def minutes_left_today_at_current_volume(self) -> int:
        return minutes_left_today(self.current_db(), self.day_dose, self.week_dose(), self._is_child())

    def minutes_left_at_current_volume(self) -> int:
        return minutes_left(self.current_db(), self.week_dose(), self._is_child())

    # ------------------------------------------------ 主循环

    def tick(self, sample: Optional[Sample]):
        now = self.now_ms()
        self._roll_day(now)

        if sample is not None:
            self.volume_pct = int(sample.volume_pct or 0)
            if sample.muted:
                self.volume_pct = 0
            self.device_name = sample.device_name or ""
            self.last_source = sample.source or self.last_source

        if self.reset_at and now >= self.reset_at:
            # 冷却到点只清本轮，不打断正在走的休息倒计时
            self._reset_round(now, cancel_rest=False)

        dt = cap_dt(now - self.last_tick, self.MAX_DT_MS)
        self.last_tick = now

        playing = bool(sample and sample.playing)
        if playing:
            self.pending_end_at = 0
            app = sample.app or ""
            title = sample.title or ""
            artist = sample.artist or ""
            key = f"{app}|{title}|{artist}"

            if self.last_playing and self.last_key is not None and self.last_key != key:
                self._end_track(now, self.last_track_played_ms)
                self.track_ms = 0
                self.long_warned = False
                self.session_dirty = True
            if self.last_playing:
                self.session_ms += dt
                self.track_ms += dt
                self.last_track_played_ms = self.track_ms
                if self.is_headphone(self.device_name):
                    self.day_hp += dt
                    self._add_dose(dt)
                else:
                    self.day_sp += dt
                self.session_dirty = True
                self.day_dirty = True
            if not self.last_playing or key != (self.last_key or ""):
                self.session_dirty = True
            self.last_playing = True
            self.paused_since = 0
            self.last_key = key
            self.cur_app = app
            self.cur_title = title
            self.cur_artist = artist

            if not self._reminders_paused(now):
                self._check_thresholds(now)
                self._check_daily_budget(now)
                self._check_volume_nag(now)
                self._check_dose_limit(now)

            # 休息倒计时不随播放状态联动：由用户（「再听 10 分钟」/「休息好了」）或本轮重置来取消
        else:
            if self.last_playing:
                self.last_playing = False
                self.paused_since = now
                self.session_dirty = True
                grace = int(self.settings.get("grace_pause_sec", 30))
                self.pending_end_at = now + max(0, grace) * 1000
            elif grace_over(now, self.pending_end_at):
                self.pending_end_at = 0
                self._end_track(now, self.last_track_played_ms)
            elif should_reset_after_pause(now, self.paused_since,
                                          int(self.settings.get("pause_reset_min", 10))):
                self._reset_round(now)

        self._update_rest(now)
        self._flush_if_needed(now)
        self._maybe_weekly_digest(now)

    def _reminders_paused(self, now: int) -> bool:
        return (now < int(self.settings.get("pause_until", 0) or 0)
                or now < int(self.settings.get("snooze_until", 0) or 0))

    def _add_dose(self, dt: int):
        db = db_from_volume(self.volume_pct, int(self.settings.get("max_db", 95)))
        self.day_dose += dose_pa2h(db, dt)
        self.day_vol_sum += self.volume_pct * dt
        self.day_vol_ms += dt

    # ------------------------------------------------ 提醒判定

    def _check_thresholds(self, now: int):
        if not self.armed and self.session_ms >= self._mins_ms("trigger_min", 40):
            self.armed = True
            self.session_dirty = True
            self._diag(f"进入待提醒（{self.session_ms // 1000}s）")
        if (self.armed and not self.long_warned
                and self.track_ms >= self._mins_ms("long_min", 10)
                and bool(self.settings.get("long_weak", True))
                and cooldown_ok(now, self.last_weak_at, int(self.settings.get("cooldown_sec", 60)))):
            self.long_warned = True
            self.last_weak_at = now
            self.session_dirty = True
            self.flush_now()
            self._emit("weak_track", {})
            self._diag("长曲弱提醒")

    def _end_track(self, now: int, played_ms: int):
        if not self.armed:
            return
        debounce = int(self.settings.get("debounce_track_sec", 20))
        if not track_long_enough(played_ms, debounce):
            self._diag(f"短曲防抖，跳过（{played_ms // 1000}s）")
            return
        cool = int(self.settings.get("cooldown_sec", 60))
        if not cooldown_ok(now, self.last_strong_at, cool):
            return
        pause_until = int(self.settings.get("pause_until", 0) or 0)
        if now < pause_until:
            self._diag("提醒已暂停，跳过")
            self.reset_at = now + cool * 1000
            return
        snooze_until = int(self.settings.get("snooze_until", 0) or 0)
        if now < snooze_until:
            self._diag("贪睡中，跳过")
            self.last_strong_at = now
            self.reset_at = now + cool * 1000
            self.session_dirty = True
            self.flush_now()
            return
        self.last_strong_at = now
        self.reset_at = now + cool * 1000
        self.session_dirty = True
        if bool(self.settings.get("strong_on", True)):
            self.day_rem += 1
            self.day_dirty = True
            self._emit("strong", self.strong_payload())
            self.rest_end = now + self.REST_MS
            self.last_rest_update = 0
            self._emit("rest_start", {"seconds": self.REST_MS // 1000})
            self._diag(f"强提醒（本轮 {self.session_ms // 60000} 分钟）")
        self.flush_now()

    def _reset_round(self, now: int, cancel_rest: bool = True):
        self.session_ms = 0
        self.track_ms = 0
        self.last_track_played_ms = 0
        self.armed = False
        self.long_warned = False
        self.paused_since = 0
        self.last_strong_at = 0
        self.last_weak_at = 0
        self.reset_at = 0
        self.pending_end_at = 0
        if cancel_rest and self.rest_end > 0:
            self.rest_end = 0
            self._emit("rest_cancel", {})
        self.last_tick = now
        self.session_dirty = True
        self.day_dirty = True
        self.flush_now()
        self._diag("本轮清零")

    def _check_volume_nag(self, now: int):
        if not bool(self.settings.get("vol_nag", True)):
            return
        need = int(self.settings.get("vol_nag_pct", 85))
        if self.volume_pct < need:
            self.high_vol_since = 0
            return
        if self.high_vol_since == 0:
            self.high_vol_since = now
            return
        hold_min = int(self.settings.get("vol_nag_min", 5))
        hold = hold_min * (1000 if self.debug else 60000)
        if now - self.high_vol_since < hold:
            return
        cnt = int(self.flags.get("vol_nag_count", 0) or 0) if self.flags.get("vol_nag_day") == self.day else 0
        if cnt >= 2:
            return
        self.flags["vol_nag_day"] = self.day
        self.flags["vol_nag_count"] = cnt + 1
        self.high_vol_since = now
        self._emit("volume_nag", {"pct": self.volume_pct})
        self._diag(f"音量提醒 {self.volume_pct}%")
        self.store.save()

    def _check_daily_budget(self, now: int):
        hp_limit = int(self.settings.get("hp_daily_min", 120)) * 60000
        if self.day_hp >= hp_limit and self.flags.get("hp_warn_day") != self.day:
            self.flags["hp_warn_day"] = self.day
            self._emit("daily_budget", {"used": int(round(self.day_hp / 60000.0)),
                                        "limit": int(self.settings.get("hp_daily_min", 120))})
            self._diag("耳机日时长到参考值")
            self.store.save()
        sp_limit = int(self.settings.get("sp_daily_min", 240)) * 60000
        if self.day_sp >= sp_limit and self.flags.get("sp_warn_day") != self.day:
            self.flags["sp_warn_day"] = self.day
            self._emit("speaker_budget", {"used": int(round(self.day_sp / 60000.0)),
                                          "limit": int(self.settings.get("sp_daily_min", 240))})
            self._diag("外放日时长到参考值")
            self.store.save()

    def _check_dose_limit(self, now: int):
        wk = week_key_ms(now)
        if self.flags.get("dose_warn_week") == wk:
            return
        if not dose_over(self.week_dose(), self._is_child(),
                         int(self.settings.get("dose_limit_pct", 100))):
            return
        self.flags["dose_warn_week"] = wk
        self._emit("week_limit", {"pct": int(round(self.week_dose_pct()))})
        self._diag("周剂量到上限")
        self.store.save()

    # ------------------------------------------------ 休息倒计时

    def _update_rest(self, now: int):
        if self.rest_end <= 0:
            return
        left = self.rest_end - now
        if left <= 0:
            self.rest_end = 0
            self._emit("rest_cancel", {})
            self._diag("休息倒计时结束")
            return
        if now - self.last_rest_update >= 15000:
            self.last_rest_update = now
            self._emit("rest_update", {"remain_ms": left})

    def rest_remaining_ms(self) -> int:
        if self.rest_end <= 0:
            return 0
        return max(0, self.rest_end - self.now_ms())

    # ------------------------------------------------ 日期滚动与落盘

    def _roll_day(self, now: int):
        k = date_key_ms(now)
        if k == self.day:
            return
        if self.day_dirty:
            self._flush_day()
            self.day_dirty = False
        self.day = k
        self._load_day()
        self.day_vol_sum = 0
        self.day_vol_ms = 0
        self.high_vol_since = 0
        self.week_cache_at = 0
        self._diag(f"跨天滚动到 {self.day}")

    def _flush_if_needed(self, now: int):
        if (self.session_dirty or self.day_dirty) and now - self.last_flush >= 15000:
            self.flush_now()

    def flush_now(self):
        self.last_flush = self.now_ms()
        if self.day_dirty:
            self._flush_day()
            self.day_dirty = False
        if self.session_dirty:
            self._flush_session()
            self.session_dirty = False

    def _flush_session(self):
        now = self.now_ms()
        self.session.clear()
        self.session.update({
            "ms": self.session_ms,
            "at": now,
            "armed": self.armed,
            "strong_wall": self.last_strong_at,
            "weak_wall": self.last_weak_at,
            "key": self.last_key or "",
            "long_warned": self.long_warned,
        })
        self.store.save()

    def _flush_day(self):
        o = self.history.get(self.day)
        if not isinstance(o, dict):
            o = {}
            self.history[self.day] = o
        o["hp"] = self.day_hp
        o["sp"] = self.day_sp
        o["rem"] = self.day_rem
        o["dose"] = round(self.day_dose, 9)
        o["volPct"] = self.day_vol_sum // self.day_vol_ms if self.day_vol_ms > 0 else 0
        if len(self.history) > HISTORY_LIMIT:
            for k in sorted(self.history.keys())[: len(self.history) - HISTORY_LIMIT]:
                self.history.pop(k, None)
        self.store.save()

    # ------------------------------------------------ 操作

    def reset_today(self):
        self.day_hp = 0
        self.day_sp = 0
        self.day_rem = 0
        self.day_dose = 0.0
        self.day_vol_sum = 0
        self.day_vol_ms = 0
        self.high_vol_since = 0
        for k in ("hp_warn_day", "sp_warn_day", "vol_nag_day", "vol_nag_count"):
            self.flags.pop(k, None)
        self.week_cache_at = 0
        self.day_dirty = True
        self.session_dirty = True
        self.flush_now()
        self._diag("重置今日统计")
        self.store.save()

    def add_manual_exposure(self, db: int, minutes: int, src: str):
        if minutes <= 0:
            return
        self.day_dose += dose_pa2h(db, minutes * 60000)
        self.week_cache_at = 0
        o = self.history.get(self.day)
        if not isinstance(o, dict):
            o = {}
            self.history[self.day] = o
        arr = o.get("exp")
        if not isinstance(arr, list):
            arr = []
        arr.append({"at": self.now_ms(), "db": db, "min": minutes, "src": src})
        o["exp"] = arr
        self.day_dirty = True
        self.flush_now()
        self._diag(f"手动暴露：{src} {db}dB {minutes}min")

    def reset_round(self):
        self._reset_round(self.now_ms())

    def set_reminder_pause(self, minutes: float = 60):
        self.settings["pause_until"] = self.now_ms() + int(minutes * 60000)
        self.store.save()

    def clear_reminder_pause(self):
        self.settings["pause_until"] = 0
        self.store.save()

    def pause_until(self) -> int:
        return int(self.settings.get("pause_until", 0) or 0)

    def snooze(self, minutes: int = 10):
        self.settings["snooze_until"] = self.now_ms() + minutes * 60000
        self.cancel_rest()
        self.store.save()
        self._diag(f"贪睡 {minutes} 分钟")

    def cancel_rest(self):
        """用户选择「休息好了」或贪睡时结束休息倒计时。"""
        if self.rest_end > 0:
            self.rest_end = 0
            self.last_rest_update = 0
            self._emit("rest_cancel", {})
            self._diag("休息倒计时提前结束")

    # ------------------------------------------------ 提醒文案

    def strong_payload(self) -> dict:
        return {
            "title": "该让耳朵歇歇了",
            "lead": self.strong_lead(),
            "body": self.strong_body(),
        }

    def strong_lead(self) -> str:
        minutes = max(1, self.session_ms // 60000)
        return f"这一轮已经听了 {minutes} 分钟。这首歌刚好唱完，现在放下耳机最省事。"

    def strong_body(self) -> str:
        sb = ["WHO–ITU H.870 用「剂量」衡量风险：成人 80 dB × 每周 40 小时 = 100% 额度"
              "（儿童 75 dB × 40 小时）。单次连续别超过 60 分钟，每 45–60 分钟安静休息 5–10 分钟。",
              "",
              "毛细胞不会再生，噪声造成的损伤是累积的。"]
        pct = int(round(self.week_dose_pct()))
        line = f"\n本周已用额度约 {pct}%"
        if pct >= 100:
            line += "（已超额）"
        line += "。"
        sb.append(line)
        today = int(round((self.day_hp + self.day_sp) / 60000.0))
        if today > 0:
            t = f"今天已听 {today} 分钟"
            if self.day_hp > 0:
                t += f"，其中耳机约 {int(round(self.day_hp / 60000.0))} 分钟"
            sb.append(t + "。")
        return "\n".join(sb)

    def week_limit_payload(self) -> dict:
        pct = int(round(self.week_dose_pct()))
        return {
            "title": "本周额度用完了",
            "lead": f"本周声剂量已经到 {pct}%，按 WHO-ITU H.870 的参考额度算是用满了。",
            "body": ("额度不是硬性红线，但再听就是超额暴露。\n\n"
                     "接下来这周：能外放就外放；必须戴耳机时把音量降一档；"
                     "每次听 40 分钟左右主动歇 5–10 分钟。\n\n"
                     "顺带一提：耳鸣、耳闷、听不清高频，是比额度更该当回事的信号，别硬撑。"),
        }

    def weak_track_payload(self) -> dict:
        lng = int(self.settings.get("long_min", 10))
        dur = f"{lng} 秒" if self.debug else f"{lng} 分钟"
        return {
            "title": "这首歌挺长的",
            "body": (f"这一首已经唱了 {dur} 以上。长曲中间没有自然断点，最容易一口气听过头；"
                     "等它播完，我会提醒你歇一下。想现在就让耳朵安静一会儿也可以。"),
        }

    def volume_nag_payload(self, pct: int) -> dict:
        hold = int(self.settings.get("vol_nag_min", 5))
        hold_text = f"{hold} 秒" if self.debug else f"{hold} 分钟"
        return {
            "title": "音量有点高",
            "body": (f"音量已经 {pct}%，持续了 {hold_text} 以上。降到 60% 以下通常还听得清，"
                     "但到达耳蜗的能量会小一个数量级。"),
        }

    # ------------------------------------------------ 周报

    def _digest_text(self, days: List[str], title: str) -> str:
        hp = sp = rem = 0
        dose = 0.0
        best_day = ""
        best_hp = 0
        today = date_key_ms(self.now_ms())
        for k in days:
            if k == today:
                d_hp, d_sp, d_rem = self.day_hp, self.day_sp, self.day_rem
                d_dose = self.day_dose
            else:
                o = self.history.get(k) or {}
                d_hp = int(o.get("hp", 0) or 0)
                d_sp = int(o.get("sp", 0) or 0)
                d_rem = int(o.get("rem", 0) or 0)
                try:
                    d_dose = float(o.get("dose", 0.0) or 0.0)
                except (TypeError, ValueError):
                    d_dose = 0.0
            hp += d_hp
            sp += d_sp
            rem += d_rem
            dose += d_dose
            if d_hp > best_hp:
                best_hp = d_hp
                best_day = k
        child = self._is_child()
        pct = dose_pct(dose, child)
        lines = [
            f"耳机 {fmt_short(hp)}，外放 {fmt_short(sp)}。",
            f"声剂量约占额度 {int(round(pct))}%（{'儿童 75 dB' if child else '成人 80 dB'} 参照）。",
        ]
        tail = f"强提醒 {rem} 次"
        if best_hp > 0 and len(best_day) >= 5:
            tail += f"；听得最多的是 {best_day[5:]}，耳机 {fmt_short(best_hp)}"
        lines.append(tail + "。")
        lines.append("")
        if pct >= 100:
            trig = int(self.settings.get("trigger_min", 40))
            lines.append(f"这一周的额度已用完。接下来把音量降一档、每 {trig} 分钟左右歇 5–10 分钟。")
        elif pct >= 70:
            lines.append("接近额度上限，接下来尽量换外放或少听。")
        else:
            lines.append("保持得不错。音量能再低一点会更稳。")
        return "\n".join(lines)

    def run_current_digest(self) -> str:
        days = week_days_ms(self.now_ms())
        return self._digest_text(days, "本周听歌复盘")

    def _maybe_weekly_digest(self, now: int):
        if now - self.last_digest_check < 30000:
            return
        self.last_digest_check = now
        if now < this_monday_9am_ms(now):
            return
        wk = week_key_ms(now)
        if self.flags.get("digest_week") == wk:
            return
        days = week_days_full_ms(previous_monday_start_ms(now))
        # 上一周完全没有任何记录（例如第一次运行、刚过周一）就不弹空周报
        has_data = False
        for k in days:
            o = self.history.get(k) or {}
            try:
                if (int(o.get("hp", 0) or 0) > 0 or int(o.get("sp", 0) or 0) > 0
                        or int(o.get("rem", 0) or 0) > 0 or float(o.get("dose", 0.0) or 0.0) > 0.0):
                    has_data = True
                    break
            except (TypeError, ValueError):
                continue
        self.flags["digest_week"] = wk
        self.store.save()
        if not has_data:
            self._diag("上周无记录，跳过周报")
            return
        text = self._digest_text(days, "上周听歌复盘")
        self._emit("digest", {"title": "上周听歌复盘", "text": text, "week": wk})
        self._diag("周报已发送")

    # ------------------------------------------------ 导出

    def export_csv_text(self) -> str:
        self.flush_now()
        buf = io.StringIO()
        w = csv.writer(buf, lineterminator="\n")
        w.writerow(["日期", "耳机分钟", "外放分钟", "剂量Pa2h", "剂量百分比", "提醒次数"])
        child = self._is_child()
        for k in sorted(self.history.keys()):
            o = self.history.get(k) or {}
            try:
                dose = float(o.get("dose", 0.0) or 0.0)
            except (TypeError, ValueError):
                dose = 0.0
            w.writerow([
                k,
                int(o.get("hp", 0) or 0) // 60000,
                int(o.get("sp", 0) or 0) // 60000,
                f"{dose:.4f}",
                int(round(dose_pct(dose, child))),
                int(o.get("rem", 0) or 0),
            ])
        return buf.getvalue()

    def import_csv_history(self, text: str) -> int:
        """合并 Android / 桌面端导出的历史 CSV（日期,耳机分钟,外放分钟,剂量Pa2h,...）。

        同一天按各项较大值合并，重复导入同一份文件不会翻倍。返回更新的天数。
        """
        if not text:
            return 0
        self.flush_now()
        text = text.lstrip("\ufeff")
        updated = 0
        for row in csv.reader(io.StringIO(text)):
            if not row or len(row) < 4:
                continue
            day = (row[0] or "").strip()
            try:
                _dt.datetime.strptime(day, "%Y-%m-%d")
            except ValueError:
                continue
            try:
                hp = int(float(row[1] or 0)) * 60000
                sp = int(float(row[2] or 0)) * 60000
                dose = float(row[3] or 0.0)
            except ValueError:
                continue
            try:
                rem = int(float(row[5])) if len(row) > 5 and (row[5] or "").strip() else 0
            except ValueError:
                rem = 0
            o = self.history.get(day)
            if not isinstance(o, dict):
                o = {}
                self.history[day] = o
            changed = False
            if hp > int(o.get("hp", 0) or 0):
                o["hp"] = hp
                changed = True
            if sp > int(o.get("sp", 0) or 0):
                o["sp"] = sp
                changed = True
            try:
                old_dose = float(o.get("dose", 0.0) or 0.0)
            except (TypeError, ValueError):
                old_dose = 0.0
            if dose > old_dose:
                o["dose"] = round(dose, 9)
                changed = True
            if rem > int(o.get("rem", 0) or 0):
                o["rem"] = rem
                changed = True
            if changed:
                updated += 1
        if len(self.history) > HISTORY_LIMIT:
            keep = set(sorted(self.history.keys())[-HISTORY_LIMIT:])
            keep.add(self.day)
            for k in list(self.history.keys()):
                if k not in keep:
                    self.history.pop(k, None)
        self.store.save()
        # 重新读取今天，让内存里的今日统计与合并后的历史一致
        self._load_day()
        self.week_cache_at = 0
        self._diag(f"导入 CSV：更新 {updated} 天")
        return updated

    def summary_dict(self) -> dict:
        """给界面用的当天/本周概览数值（与 Android 概览同一口径）。"""
        child = self._is_child()
        week_dose = self.week_dose()
        today_dose = self.day_dose
        allow = allowance_pa2h(child)
        daily_allow = daily_allowance_pa2h(child)
        day_remain = max(0.0, daily_allow - today_dose)
        week_remain_dose = max(0.0, allow - week_dose)
        available = min(day_remain, week_remain_dose)
        today_used_pct = int(round(daily_dose_pct(today_dose, child)))
        week_used_pct = int(round(dose_pct(week_dose, child)))
        week_remain_pct = max(0, 100 - week_used_pct)
        if week_remain_dose + 1e-9 < day_remain:
            remain_pct = int(math.floor(available / daily_allow * 100.0 + 1e-9))
        else:
            remain_pct = 100 - today_used_pct
        remain_pct = max(0, min(100, remain_pct))
        return {
            "child": child,
            "week_dose": week_dose,
            "today_dose": today_dose,
            "allowance": allow,
            "daily_allowance": daily_allow,
            "day_remain": day_remain,
            "week_remain_dose": week_remain_dose,
            "available": available,
            "today_used_pct": today_used_pct,
            "week_used_pct": week_used_pct,
            "week_remain_pct": week_remain_pct,
            "remain_pct": remain_pct,
            "week_over": week_used_pct >= 100,
            "over": available <= 0.0,
        }
