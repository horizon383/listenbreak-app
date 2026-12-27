"""桌面端核心逻辑单测：python -m unittest discover -s tests -v（在 desktop/ 目录下运行）"""
import os
import sys
import tempfile
import unittest
import datetime as dt

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

import listenbreak_core as core
from listenbreak_core import Sample


class FakeClock:
    def __init__(self, t):
        self.t = float(t)

    def __call__(self):
        return self.t

    def advance(self, seconds):
        self.t += seconds


def ms_at(y, mo, d, h=10, mi=0):
    return int(dt.datetime(y, mo, d, h, mi).timestamp() * 1000)


class DoseModelTest(unittest.TestCase):
    def test_h870_reference(self):
        self.assertAlmostEqual(
            core.dose_pct(core.dose_pa2h(80, 40 * 3600_000), False), 100.0, delta=0.5)
        self.assertAlmostEqual(
            core.dose_pct(core.dose_pa2h(100, 24 * 60_000), False), 100.0, delta=1.0)
        self.assertAlmostEqual(
            core.dose_pct(core.dose_pa2h(95, 76 * 60_000), False), 100.0, delta=1.0)
        self.assertAlmostEqual(
            core.dose_pct(core.dose_pa2h(75, 40 * 3600_000), True), 99.2, delta=1.0)
        self.assertGreater(core.dose_pct(core.dose_pa2h(80, 3600_000), True), 7.0)

    def test_volume_to_db(self):
        self.assertAlmostEqual(core.db_from_volume(100, 95), 95.0, places=2)
        self.assertAlmostEqual(core.db_from_volume(50, 95), 88.98, delta=0.2)
        self.assertEqual(core.db_from_volume(0, 95), 0.0)

    def test_minutes_left(self):
        self.assertAlmostEqual(core.minutes_left(80, 0.8, False), 1200.0, delta=1.0)
        self.assertEqual(core.minutes_left(80, 1.6, False), 0)
        self.assertAlmostEqual(core.minutes_left_today(80, 0, 0, False), 40 * 60 / 7, delta=1.0)
        self.assertEqual(core.minutes_left_today(80, 0.8, 0.8, False), 0)
        self.assertAlmostEqual(core.minutes_left_today(80, 0, 1.5, False), 150.0, delta=1.0)

    def test_daily_allowance(self):
        self.assertAlmostEqual(core.daily_allowance_pa2h(False), 1.6 / 7, places=9)
        self.assertAlmostEqual(core.daily_allowance_pa2h(True), 0.51 / 7, places=9)
        self.assertAlmostEqual(core.daily_dose_pct(core.daily_allowance_pa2h(False), False), 100.0, delta=0.01)

    def test_rules(self):
        self.assertTrue(core.cooldown_ok(100_000, 0, 60))
        self.assertFalse(core.cooldown_ok(100_000, 95_000, 60))
        self.assertTrue(core.cooldown_ok(155_000, 95_000, 60))
        self.assertFalse(core.grace_over(1000, 2000))
        self.assertTrue(core.grace_over(2000, 2000))
        self.assertFalse(core.track_long_enough(15_000, 20))
        self.assertTrue(core.track_long_enough(20_000, 20))
        self.assertTrue(core.should_reset_after_pause(11 * 60_000, 60_000, 10))
        self.assertFalse(core.should_reset_after_pause(10 * 60_000, 60_000, 10))
        self.assertFalse(core.should_reset_after_pause(12 * 60_000, 0, 10))
        self.assertEqual(core.cap_dt(-5), 0)
        self.assertEqual(core.cap_dt(70_000), 60_000)
        self.assertTrue(core.dose_over(core.dose_pa2h(85, 13 * 3600_000), False, 100))
        self.assertFalse(core.dose_over(core.dose_pa2h(80, 10 * 3600_000), False, 100))

    def test_weeks(self):
        # 2026-01-05 是周一
        mon = ms_at(2026, 1, 5, 0, 0)
        wed = ms_at(2026, 1, 7, 15, 30)
        self.assertEqual(core.week_key_ms(wed), "2026-01-05")
        self.assertEqual(core.week_days_ms(wed), ["2026-01-05", "2026-01-06", "2026-01-07"])
        self.assertEqual(len(core.week_days_full_ms(wed)), 7)
        self.assertEqual(core.date_key_ms(core.monday_start_ms(wed)), "2026-01-05")
        self.assertEqual(core.week_key_ms(mon), "2026-01-05")

    def test_headphone_classification(self):
        self.assertTrue(core.classify_headphone("耳机 (WH-1000XM5)"))
        self.assertTrue(core.classify_headphone("Headphones (Realtek)"))
        self.assertFalse(core.classify_headphone("扬声器 (Realtek High Definition Audio)"))
        self.assertFalse(core.classify_headphone("Bluetooth Speaker"))


class EngineTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.path = os.path.join(self.tmp.name, "state.json")
        self.clock = FakeClock(dt.datetime(2026, 1, 5, 10, 0).timestamp())
        self.store = core.StateStore(self.path)
        self.store.flags["digest_week"] = "2026-01-05"
        self.ev = []
        self.engine = core.ListenBreakEngine(self.store, clock=self.clock)
        self.engine.notify = lambda kind, payload: self.ev.append((kind, payload))
        self.hp = Sample(playing=True, app="网易云音乐", title="歌 A", artist="歌手",
                         volume_pct=50, device_name="耳机 (WH-1000XM5)", source="smtc")
        self.sp = Sample(playing=True, app="网易云音乐", title="歌 A", artist="歌手",
                         volume_pct=50, device_name="扬声器 (Realtek)", source="smtc")
        self.idle = Sample(playing=False, volume_pct=50, device_name="耳机 (WH-1000XM5)")

    def tearDown(self):
        self.tmp.cleanup()

    def run_for(self, sample, seconds, step=30):
        done = 0
        while done < seconds:
            s = min(step, seconds - done)
            self.clock.advance(s)
            self.engine.tick(sample)
            done += s

    def test_arm_and_strong_reminder_on_track_switch(self):
        self.engine.tick(self.hp)  # 首帧建立播放状态
        self.run_for(self.hp, 40 * 60, step=60)
        self.assertTrue(self.engine.is_armed_now())
        # 单曲一路听到 40 分钟：进入待提醒的同时因是长曲先发弱提醒，但还没到强提醒
        self.assertEqual([k for k, _ in self.ev], ["weak_track"])
        # 切歌：上一首播了 40 分钟 → 强提醒 + 休息倒计时
        nxt = Sample(playing=True, app="网易云音乐", title="歌 B", artist="歌手",
                     volume_pct=50, device_name="耳机 (WH-1000XM5)", source="smtc")
        self.clock.advance(1)
        self.engine.tick(nxt)
        kinds = [k for k, _ in self.ev]
        self.assertIn("strong", kinds)
        self.assertIn("rest_start", kinds)
        self.assertEqual(self.engine.snapshot()[2], 1)
        self.assertGreater(self.engine.rest_remaining_ms(), 0)
        payload = dict(self.ev)["strong"]
        self.assertIn("这一轮已经听了 40 分钟", payload["lead"])

    def test_long_track_weak_reminder(self):
        self.engine.settings["trigger_min"] = 10
        self.engine.settings["long_min"] = 15
        self.engine.tick(self.hp)
        self.run_for(self.hp, 11 * 60, step=60)
        self.assertTrue(self.engine.is_armed_now())
        self.assertFalse(self.engine.long_warned)
        self.run_for(self.hp, 5 * 60, step=60)
        kinds = [k for k, _ in self.ev]
        self.assertIn("weak_track", kinds)
        self.assertTrue(self.engine.long_warned)

    def test_short_track_debounce_skips_strong(self):
        self.engine.tick(self.hp)
        self.run_for(self.hp, 40 * 60, step=60)
        # 本来待提醒；改阈值让曲末时这首只播了 10 秒
        s = Sample(playing=True, app="网易云音乐", title="新歌", artist="x",
                   volume_pct=50, device_name="耳机", source="smtc")
        self.engine.tick(s)  # 这首开始，同时上一首 40 分钟触发强提醒
        strong_count = sum(1 for k, _ in self.ev if k == "strong")
        self.assertEqual(strong_count, 1)
        self.engine.reset_round()
        self.ev.clear()
        # 新一轮：直接 armed 但曲长不足 20 秒
        self.engine.tick(self.hp)
        self.run_for(self.hp, 40 * 60, step=60)
        self.engine.armed = True
        self.engine.last_track_played_ms = 10_000
        self.engine._end_track(self.engine.now_ms(), 10_000)
        self.assertEqual([k for k, _ in self.ev if k == "strong"], [])

    def test_pause_grace_and_reset(self):
        self.engine.tick(self.hp)
        self.run_for(self.hp, 41 * 60, step=60)
        self.assertTrue(self.engine.is_armed_now())
        # 暂停超过宽限 30 秒 → 强提醒
        self.clock.advance(1)
        self.engine.tick(self.idle)
        self.assertFalse([k for k, _ in self.ev if k == "strong"])
        self.clock.advance(31)
        self.engine.tick(self.idle)
        self.assertEqual(sum(1 for k, _ in self.ev if k == "strong"), 1)
        # 再暂停 10 分钟以上 → 本轮清零
        self.run_for(self.idle, 10 * 60 + 5, step=60)
        self.assertFalse(self.engine.is_armed_now())
        self.assertEqual(self.engine.snapshot()[3], 0)

    def test_speaker_counts_duration_not_dose(self):
        self.engine.tick(self.sp)
        self.run_for(self.sp, 10 * 60, step=60)
        self.assertEqual(self.engine.snapshot()[1], 600_000)
        self.assertEqual(self.engine.snapshot()[0], 0)
        self.assertEqual(self.engine.today_dose(), 0.0)

    def test_dose_and_persistence(self):
        self.engine.tick(self.hp)
        self.run_for(self.hp, 5 * 60, step=60)
        self.assertGreater(self.engine.today_dose(), 0)
        self.engine.flush_now()
        # 重新打开（10 分钟内）恢复本轮
        eng2 = core.ListenBreakEngine(self.store, clock=self.clock)
        self.assertEqual(eng2.session_ms, self.engine.session_ms)
        self.assertEqual(eng2.day_hp, self.engine.day_hp)

    def test_day_roll(self):
        self.engine.tick(self.hp)
        self.run_for(self.hp, 10 * 60, step=60)
        # 跨到第二天
        self.clock.t = dt.datetime(2026, 1, 6, 0, 5).timestamp()
        self.engine.tick(self.idle)
        self.assertEqual(self.engine.day, "2026-01-06")
        self.assertIn("2026-01-05", self.store.history)
        self.assertGreater(self.store.history["2026-01-05"]["hp"], 0)
        self.assertEqual(self.engine.snapshot()[0], 0)

    def test_manual_exposure_and_csv(self):
        self.engine.tick(self.idle)
        self.engine.add_manual_exposure(100, 30, "演唱会 / 音乐节")
        self.assertGreater(self.engine.today_dose(), 0)
        csv_text = self.engine.export_csv_text()
        self.assertIn("日期,耳机分钟,外放分钟,剂量Pa2h,剂量百分比,提醒次数", csv_text)
        self.assertIn("2026-01-05", csv_text)
        self.assertEqual(len(self.store.history["2026-01-05"]["exp"]), 1)

    def test_pause_suppresses_reminders_and_volume_nag(self):
        self.engine.set_reminder_pause(60)
        vol = Sample(playing=True, app="x", title="t", artist="a", volume_pct=95,
                     device_name="耳机", source="smtc")
        self.engine.tick(vol)
        # 暂停期间：即使音量 95% 持续很久也不提醒
        self.run_for(vol, 10 * 60, step=60)
        self.assertFalse([k for k, _ in self.ev if k in ("volume_nag", "strong")])

    def test_volume_nag_daily_cap(self):
        vol = Sample(playing=True, app="x", title="t", artist="a", volume_pct=95,
                     device_name="耳机", source="smtc")
        self.engine.tick(vol)
        self.run_for(vol, 5 * 60 + 5, step=30)  # 高音量持续 5 分钟
        self.assertEqual(sum(1 for k, _ in self.ev if k == "volume_nag"), 1)
        self.run_for(vol, 5 * 60 + 10, step=30)
        # 当天最多 2 次；重置高音量起点需要先降到阈值以下
        low = Sample(playing=True, app="x", title="t", artist="a", volume_pct=40,
                     device_name="耳机", source="smtc")
        self.engine.tick(low)
        self.engine.tick(vol)
        self.run_for(vol, 5 * 60 + 5, step=30)
        self.assertEqual(sum(1 for k, _ in self.ev if k == "volume_nag"), 2)
        self.engine.tick(low)
        self.engine.tick(vol)
        self.run_for(vol, 5 * 60 + 5, step=30)
        self.assertEqual(sum(1 for k, _ in self.ev if k == "volume_nag"), 2)

    def test_reset_today(self):
        self.engine.tick(self.hp)
        self.run_for(self.hp, 10 * 60, step=60)
        self.engine.reset_today()
        self.assertEqual(self.engine.snapshot(), (0, 0, 0, self.engine.session_ms, self.engine.track_ms))
        self.assertEqual(self.engine.today_dose(), 0.0)

    def test_snooze_cancels_rest_and_suppresses(self):
        self.engine.tick(self.hp)
        self.run_for(self.hp, 40 * 60, step=60)
        nxt = Sample(playing=True, app="网易云音乐", title="歌 B", artist="歌手",
                     volume_pct=50, device_name="耳机 (WH-1000XM5)", source="smtc")
        self.clock.advance(1)
        self.engine.tick(nxt)
        self.assertGreater(self.engine.rest_remaining_ms(), 0)
        self.engine.snooze(10)
        self.assertEqual(self.engine.rest_remaining_ms(), 0)
        self.assertIn("rest_cancel", [k for k, _ in self.ev])
        self.assertGreater(self.engine.settings["snooze_until"], self.engine.now_ms())
        # 贪睡期间换歌不再立刻弹强提醒
        self.ev.clear()
        self.engine.reset_at = 0
        self.engine.armed = True
        self.engine.last_track_played_ms = 30 * 60_000
        self.engine.last_strong_at = 0
        self.clock.advance(2)
        self.engine.tick(self.hp)
        self.assertNotIn("strong", [k for k, _ in self.ev])
        # 贪睡结束后恢复
        self.clock.advance(11 * 60)
        self.engine.armed = True
        self.engine.last_track_played_ms = 30 * 60_000
        self.engine.last_strong_at = 0
        self.engine.reset_at = 0
        self.engine.tick(nxt)
        self.assertIn("strong", [k for k, _ in self.ev])

    def test_csv_import_merges_and_is_idempotent(self):
        self.engine.tick(self.idle)
        csv_text = ("日期,耳机分钟,外放分钟,剂量Pa2h,剂量百分比,提醒次数\n"
                    "2026-01-03,90,15,0.2000,13,1\n"
                    "2026-01-04,45,0,0.0500,3,0\n"
                    "2026-01-03,60,10,0.1000,6,1\n")
        n = self.engine.import_csv_history(csv_text)
        self.assertEqual(n, 2)
        self.assertEqual(self.store.history["2026-01-03"]["hp"], 90 * 60000)
        self.assertEqual(self.store.history["2026-01-03"]["sp"], 15 * 60000)
        self.assertEqual(self.store.history["2026-01-03"]["rem"], 1)
        self.assertAlmostEqual(self.store.history["2026-01-03"]["dose"], 0.2)
        # 重复导入不翻倍；不合法行忽略
        n2 = self.engine.import_csv_history(csv_text + "坏行,1,2,3\n2026-13-40,1,1,1,1,1\n")
        self.assertEqual(n2, 0)
        self.assertEqual(self.store.history["2026-01-03"]["hp"], 90 * 60000)
        self.assertNotIn("坏行", self.store.history)

    def test_empty_weekly_digest_is_skipped(self):
        tmp = tempfile.TemporaryDirectory()
        try:
            store = core.StateStore(os.path.join(tmp.name, "s.json"))
            clock = FakeClock(dt.datetime(2026, 1, 5, 10, 0).timestamp())
            eng = core.ListenBreakEngine(store, clock=clock)
            ev = []
            eng.notify = lambda k, p: ev.append(k)
            eng.tick(self.idle)
            self.assertNotIn("digest", ev)
            self.assertEqual(store.flags.get("digest_week"), "2026-01-05")
            # 有记录时，下周一 9 点后补发上周周报
            store.history["2026-01-05"] = {"hp": 3600000, "sp": 0, "rem": 1, "dose": 0.3}
            clock.t = dt.datetime(2026, 1, 12, 9, 1).timestamp()
            eng.last_digest_check = 0
            eng.tick(self.idle)
            self.assertIn("digest", ev)
            self.assertEqual(ev.count("digest"), 1)
            eng.tick(self.idle)  # 同一周不重复发
            self.assertEqual(ev.count("digest"), 1)
        finally:
            tmp.cleanup()


if __name__ == "__main__":
    unittest.main(verbosity=2)
