"""Windows 采样：媒体会话（WinRT SMTC）+ 系统音量 / 输出设备 / 输出峰值（CoreAudio，ctypes）。

- SMTC：知道系统正在播什么、是否在播放（需要 winrt-Windows.Media.Control 等包，见 requirements.txt）。
- CoreAudio：读取默认输出设备的名称、主音量、静音状态与峰值（只用 ctypes 调 COM，不需要额外依赖）。
- 缺少 winrt 时降级为「按输出峰值判断是否在出声」，仍可计时与提醒，只是看不到曲目名。
- 非 Windows 平台返回「无媒体会话」的空采样，程序仍能打开设置、看历史与导出。
"""
from __future__ import annotations

import asyncio
import ctypes
import sys
import threading
import time
import uuid
from typing import Optional

from listenbreak_core import Sample

IS_WINDOWS = sys.platform == "win32"

# ---------------------------------------------------------------- 应用名映射

_APP_NAMES = [
    ("spotify", "Spotify"),
    ("cloudmusic", "网易云音乐"),
    ("netease", "网易云音乐"),
    ("qqmusic", "QQ 音乐"),
    ("kugou", "酷狗音乐"),
    ("kuwo", "酷我音乐"),
    ("applemusic", "Apple Music"),
    ("itunes", "Apple Music"),
    ("msedge", "浏览器"),
    ("chrome", "浏览器"),
    ("firefox", "浏览器"),
    ("foobar", "foobar2000"),
    ("potplayer", "PotPlayer"),
    ("vlc", "VLC"),
    ("musicbee", "MusicBee"),
    ("aimp", "AIMP"),
    ("deezer", "Deezer"),
    ("tidal", "TIDAL"),
    ("youtubemusic", "YouTube Music"),
    ("youtube", "YouTube"),
]


def app_display_name(app_id: str) -> str:
    a = (app_id or "").strip()
    if not a:
        return ""
    low = a.lower()
    for key, name in _APP_NAMES:
        if key in low:
            return name
    # 形如 "Spotify.exe" / "包名!App" 的标识，取最后一段可读名字
    tail = a.replace("!", "/").split("/")[-1]
    if tail.lower().endswith(".exe"):
        tail = tail[:-4]
    return tail


# ---------------------------------------------------------------- SMTC（WinRT）


class MediaSessionReader:
    """读取 Windows 全局媒体会话（GlobalSystemMediaTransportControlsSessionManager）。"""

    def __init__(self):
        self.available = False
        self.ready = False
        self.error = ""
        self.session_count = 0
        self._M = None
        self._Status = None
        self._mgr = None
        try:
            from winrt.windows.media.control import (
                GlobalSystemMediaTransportControlsSessionManager as _M,
                GlobalSystemMediaTransportControlsSessionPlaybackStatus as _Status,
            )
            self._M = _M
            self._Status = _Status
            self.available = True
        except Exception as e:  # 没装 winrt 包
            self.error = f"未安装 winrt 媒体会话组件（{e.__class__.__name__}）"

    async def ensure(self):
        if self._mgr is None:
            self._mgr = await asyncio.wait_for(self._M.request_async(), 3.0)
            self.ready = True
        return self._mgr

    async def poll(self) -> Optional[dict]:
        """返回正在播放的会话信息；没有正在播放的返回 None。"""
        mgr = await self.ensure()
        sessions = mgr.get_sessions()
        self.session_count = len(sessions)
        best = None
        best_pos = -1
        for s in sessions:
            try:
                info = s.get_playback_info()
                if int(info.playback_status) != int(self._Status.PLAYING):
                    continue
                best = s
                try:
                    best_pos = int(info.position or 0)
                except Exception:
                    best_pos = 0
                break
            except Exception:
                continue
        if best is None:
            return None
        app_id = ""
        try:
            app_id = best.source_app_user_model_id or ""
        except Exception:
            pass
        title = ""
        artist = ""
        try:
            props = await asyncio.wait_for(best.try_get_media_properties_async(), 1.0)
            title = props.title or ""
            artist = props.artist or ""
        except Exception:
            pass
        return {
            "app_id": app_id,
            "app": app_display_name(app_id),
            "title": title,
            "artist": artist,
        }

    def reset(self):
        self._mgr = None
        self.ready = False


# ---------------------------------------------------------------- CoreAudio（ctypes）

if IS_WINDOWS:
    _ole32 = ctypes.WinDLL("ole32")
    _ole32.CoCreateInstance.argtypes = [
        ctypes.c_void_p, ctypes.c_void_p, ctypes.c_uint32, ctypes.c_void_p,
        ctypes.POINTER(ctypes.c_void_p),
    ]
    _ole32.CoCreateInstance.restype = ctypes.c_long
    _ole32.CoTaskMemFree.argtypes = [ctypes.c_void_p]
    _ole32.CoTaskMemFree.restype = None
    _ole32.PropVariantClear.argtypes = [ctypes.c_void_p]
    _ole32.PropVariantClear.restype = ctypes.c_long
else:  # pragma: no cover
    _ole32 = None


class _GUID(ctypes.Structure):
    _fields_ = [
        ("Data1", ctypes.c_uint32),
        ("Data2", ctypes.c_uint16),
        ("Data3", ctypes.c_uint16),
        ("Data4", ctypes.c_ubyte * 8),
    ]


def _guid(text: str) -> _GUID:
    u = uuid.UUID(text)
    b = u.bytes_le
    g = _GUID()
    g.Data1 = int.from_bytes(b[0:4], "little")
    g.Data2 = int.from_bytes(b[4:6], "little")
    g.Data3 = int.from_bytes(b[6:8], "little")
    for i in range(8):
        g.Data4[i] = b[8 + i]
    return g


class _PROPERTYKEY(ctypes.Structure):
    _fields_ = [("fmtid", _GUID), ("pid", ctypes.c_uint32)]


def _com_call(ptr, index: int, restype, *argtypes):
    """取 COM 接口 vtable 上的方法并调用。ptr 为 c_void_p / int。"""
    table = ctypes.cast(ptr, ctypes.POINTER(ctypes.POINTER(ctypes.c_void_p))).contents
    proto = ctypes.WINFUNCTYPE(restype, ctypes.c_void_p, *argtypes)
    fn = proto(table[index])
    return fn


def _release(ptr):
    if not ptr:
        return
    try:
        _com_call(ptr, 2, ctypes.c_uint32)(ptr)
    except Exception:
        pass


class CoreAudio:
    """默认输出设备的主音量、静音、峰值与设备名。只在创建它的线程里使用。"""

    CLSID_ENUM = "BCDE0395-E52F-467C-8E3D-C4579291692E"
    IID_ENUM = "A95664D2-9614-4F35-A746-DE8DB63617E6"
    IID_ENDPOINT_VOLUME = "5CDF2C82-841E-4546-9722-0CF74078229A"
    IID_METER = "C02216F6-8C67-4B5B-9D00-D008E73E0064"
    PKEY_DEVICE_FRIENDLY_NAME = ("a45c254e-df1c-4efd-8020-67d146a850e0", 14)

    def __init__(self):
        self._enum = None
        self._device = None
        self._volume = None
        self._meter = None
        self.device_name = ""
        self.ok = False
        self.error = ""
        self._last_resolve = 0.0
        if IS_WINDOWS:
            try:
                ctypes.windll.ole32.CoInitializeEx(None, 0)
            except Exception:
                pass
            try:
                self._create_enumerator()
                self._resolve()
            except Exception as e:
                self.error = str(e)

    def _create_enumerator(self):
        clsid = _guid(self.CLSID_ENUM)
        iid = _guid(self.IID_ENUM)
        p = ctypes.c_void_p()
        hr = _ole32.CoCreateInstance(ctypes.byref(clsid), None, 23, ctypes.byref(iid),
                                     ctypes.byref(p))
        if hr != 0 or not p.value:
            raise OSError(f"CoCreateInstance(MMDeviceEnumerator) 失败 hr=0x{hr & 0xFFFFFFFF:08X}")
        self._enum = p

    def _mark_bad(self, e):
        self.ok = False
        self.error = str(e)
        self._volume = None
        self._meter = None
        self._device = None

    def _resolve(self):
        self._last_resolve = time.monotonic()
        if not self._enum:
            return
        self._volume = None
        self._meter = None
        dev = ctypes.c_void_p()
        # GetDefaultAudioEndpoint(eRender=0, eConsole=0)
        hr = _com_call(self._enum, 4, ctypes.c_long, ctypes.c_uint32, ctypes.c_uint32,
                       ctypes.POINTER(ctypes.c_void_p))(self._enum, 0, 0, ctypes.byref(dev))
        if hr != 0 or not dev.value:
            raise OSError(f"GetDefaultAudioEndpoint 失败 hr=0x{hr & 0xFFFFFFFF:08X}")
        _release(self._device)
        self._device = dev

        # 设备名
        name = ""
        store = ctypes.c_void_p()
        try:
            hr = _com_call(self._device, 4, ctypes.c_long, ctypes.c_uint32,
                           ctypes.POINTER(ctypes.c_void_p))(self._device, 0, ctypes.byref(store))
            if hr == 0 and store.value:
                pkey = _PROPERTYKEY()
                pkey.fmtid = _guid(self.PKEY_DEVICE_FRIENDLY_NAME[0])
                pkey.pid = self.PKEY_DEVICE_FRIENDLY_NAME[1]
                buf = (ctypes.c_uint64 * 4)()
                # IPropertyStore::GetValue(REFPROPERTYKEY, PROPVARIANT*)
                hr = _com_call(store, 5, ctypes.c_long, ctypes.POINTER(_PROPERTYKEY),
                               ctypes.c_void_p)(
                    store, ctypes.byref(pkey), ctypes.cast(buf, ctypes.c_void_p))
                if hr == 0:
                    vt = buf[0] & 0xFFFF
                    if vt == 31:  # VT_LPWSTR
                        pstr = ctypes.c_void_p.from_buffer(buf, 8).value
                        if pstr:
                            name = ctypes.wstring_at(pstr)
                    _ole32.PropVariantClear(ctypes.byref(buf))
        except Exception:
            name = ""
        finally:
            _release(store)
        self.device_name = name

        # 音量
        vol = ctypes.c_void_p()
        iid = _guid(self.IID_ENDPOINT_VOLUME)
        hr = _com_call(self._device, 3, ctypes.c_long, ctypes.c_void_p, ctypes.c_uint32,
                       ctypes.c_void_p, ctypes.POINTER(ctypes.c_void_p))(
            self._device, ctypes.byref(iid), 23, None, ctypes.byref(vol))
        if hr != 0 or not vol.value:
            raise OSError(f"Activate(IAudioEndpointVolume) 失败 hr=0x{hr & 0xFFFFFFFF:08X}")
        self._volume = vol

        # 峰值表（失败不影响音量读取）
        meter = ctypes.c_void_p()
        iid2 = _guid(self.IID_METER)
        try:
            hr = _com_call(self._device, 3, ctypes.c_long, ctypes.c_void_p, ctypes.c_uint32,
                           ctypes.c_void_p, ctypes.POINTER(ctypes.c_void_p))(
                self._device, ctypes.byref(iid2), 23, None, ctypes.byref(meter))
            if hr == 0 and meter.value:
                self._meter = meter
        except Exception:
            self._meter = None
        self.ok = True
        self.error = ""

    def read(self) -> dict:
        """返回 {volume_pct, muted, peak, device_name}。"""
        now = time.monotonic()
        if self._volume is None or now - self._last_resolve > 2.0:
            try:
                self._resolve()
            except Exception as e:
                self._mark_bad(e)
        if not self.ok or self._volume is None:
            return {"volume_pct": 0, "muted": False, "peak": 0.0,
                    "device_name": self.device_name, "ok": False, "error": self.error}
        vol = ctypes.c_float()
        hr = _com_call(self._volume, 9, ctypes.c_long, ctypes.POINTER(ctypes.c_float))(
            self._volume, ctypes.byref(vol))
        if hr != 0:
            self._mark_bad(f"GetMasterVolumeLevelScalar 失败 hr=0x{hr & 0xFFFFFFFF:08X}")
            return {"volume_pct": 0, "muted": False, "peak": 0.0,
                    "device_name": self.device_name, "ok": False, "error": self.error}
        mute = ctypes.c_int(0)
        try:
            _com_call(self._volume, 15, ctypes.c_long, ctypes.POINTER(ctypes.c_int))(
                self._volume, ctypes.byref(mute))
        except Exception:
            pass
        peak = 0.0
        if self._meter is not None:
            try:
                pv = ctypes.c_float()
                hr = _com_call(self._meter, 3, ctypes.c_long, ctypes.POINTER(ctypes.c_float))(
                    self._meter, ctypes.byref(pv))
                if hr == 0:
                    peak = float(pv.value)
            except Exception:
                peak = 0.0
        return {
            "volume_pct": max(0, min(100, int(round(vol.value * 100)))),
            "muted": bool(mute.value),
            "peak": peak,
            "device_name": self.device_name,
            "ok": True,
            "error": "",
        }

    def close(self):
        for p in (self._meter, self._volume, self._device, self._enum):
            _release(p)
        self._meter = self._volume = self._device = self._enum = None


# ---------------------------------------------------------------- 采样线程


class WinProbe(threading.Thread):
    """后台线程：每 0.5 秒刷新一次采样，界面/引擎只读 latest()，不阻塞 UI。"""

    def __init__(self, interval: float = 0.5):
        super().__init__(name="listenbreak-probe", daemon=True)
        self.interval = interval
        self._stop_evt = threading.Event()
        self._lock = threading.Lock()
        self._sample = Sample(error="采样线程尚未启动")
        self.media = MediaSessionReader()
        self.audio: Optional[CoreAudio] = None
        self.audio_ok = False
        self.audio_error = ""

    def latest(self) -> Sample:
        with self._lock:
            return self._sample

    def stop(self):
        self._stop_evt.set()

    def _set(self, s: Sample):
        with self._lock:
            self._sample = s

    def run(self):
        loop = None
        if IS_WINDOWS:
            try:
                self.audio = CoreAudio()
                self.audio_ok = self.audio.ok
                self.audio_error = self.audio.error
            except Exception as e:
                self.audio_error = str(e)
        if self.media.available:
            loop = asyncio.new_event_loop()
            asyncio.set_event_loop(loop)
            try:
                loop.run_until_complete(self.media.ensure())
            except Exception as e:
                self.media.error = f"媒体会话初始化失败：{e}"

        while not self._stop_evt.is_set():
            s = Sample()
            audio_info = {"volume_pct": 0, "muted": False, "peak": 0.0,
                          "device_name": "", "ok": False, "error": ""}
            if self.audio is not None:
                audio_info = self.audio.read()
                self.audio_ok = bool(audio_info.get("ok"))
                if not audio_info.get("ok"):
                    self.audio_error = audio_info.get("error", "")
                else:
                    self.audio_error = ""
            s.volume_pct = int(audio_info.get("volume_pct", 0))
            s.muted = bool(audio_info.get("muted", False))
            s.peak = float(audio_info.get("peak", 0.0))
            s.device_name = audio_info.get("device_name", "")

            info = None
            if self.media.available and loop is not None:
                try:
                    info = loop.run_until_complete(
                        asyncio.wait_for(self.media.poll(), 1.2))
                    if self.media.ready:
                        self.media.error = ""
                except Exception as e:
                    self.media.error = str(e)
                    # 管理器失效时下次重建
                    self.media.reset()
            if info:
                s.playing = True
                s.app = info.get("app", "")
                s.title = info.get("title", "")
                s.artist = info.get("artist", "")
                s.source = "smtc"
            elif not self.media.ready:
                # 降级：没有媒体会话可读时，按输出峰值粗判是否在出声
                if s.peak > 0.003:
                    s.playing = True
                    s.title = "正在播放（未识别曲目）"
                    s.source = "peak"
                else:
                    s.source = "none"
                s.error = self.media.error
            else:
                s.source = "smtc"
            # 系统静音时不算在听（避免音量 0 时还计时）
            if s.muted:
                s.volume_pct = 0
            self._set(s)
            self._stop_evt.wait(self.interval)

        if self.audio is not None:
            try:
                self.audio.close()
            except Exception:
                pass
        if loop is not None:
            try:
                loop.close()
            except Exception:
                pass


if __name__ == "__main__":
    # 自检：打印几帧采样，便于排查媒体会话 / 音量读取
    p = WinProbe(interval=0.5)
    p.start()
    n = int(sys.argv[1]) if len(sys.argv) > 1 and sys.argv[1].isdigit() else 4
    for _ in range(n):
        time.sleep(0.6)
        s = p.latest()
        print(s)
    p.stop()
    p.join(timeout=2)
