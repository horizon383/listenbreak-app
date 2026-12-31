# 听歇（ListenBreak）

> 听歌的时候，也看一眼耳朵还剩多少。

听歇是一个本地运行的听歌休息提醒器，有 Android 手机端和 Windows 电脑端：它通过系统媒体会话判断你正在听什么、是否在播放，累计本轮听歌时长；达到设定阈值后，等当前这首唱完再提醒你休息。它会按音量估算声剂量（参考 WHO-ITU H.870），显示今天的参考额度和本周总额度，并记录耳机/外放时长与提醒次数。

## 功能

- **听歌休息提醒**：默认听满 40 分钟进入「待提醒」，这首播完 / 切歌 / 换播放器时提醒；待提醒状态下单曲超过 10 分钟先轻提醒。
- **强提醒**：全屏卡片 + 响铃 + 振动；提醒后 5 分钟休息倒计时，可暂停提醒 1 小时。
- **声剂量**：按系统媒体音量估算 dB，按 WHO-ITU H.870 累计周剂量（成人 80 dB × 40 h / 周，儿童 75 dB × 40 h / 周）。
- **日 / 周额度**：概览主数字是当前音量下**今天**还能听多久（日额度 = 周总额度 ÷ 7，并受周剩余限制）；本周总额度显示在卡片内部的进度条里。额度提醒仍按本周总额度触发。
- **手动暴露**：演唱会、夜店、KTV、影院、健身房、摩托风噪、打靶等手机统计不到的暴露，可手动记入当天剂量。
- **记录与复盘**：本周复盘、最近 7 天、近 30 天剂量柱状图；每周一 09:00 发送上一周周报，可导出 CSV。
- **权限与自检**：权限引导逐项说明用途；自检页可查看通知使用权、前台服务、心跳、会话、音量、剂量和最近事件。
- **本地数据**：不联网、不登录；数据只存在本机。
- **电脑端（Windows）**：同样的提醒规则与剂量模型；读取 Windows 媒体会话（SMTC）和默认输出设备的音量/设备名；支持手动暴露、周报、导出 CSV、导入 Android 导出的 CSV。

## 环境与安装

- Android 8.0（API 26）及以上；当前目标版本 API 34。
- 从 Releases 下载 APK，或自行构建（见下文）。当前未上架应用商店。
- 首次打开会进入权限引导：必需项是通知使用权、显示在其他应用上层、电池不限制、通知权限；建议再开全屏通知（Android 14+）、精确闹钟（Android 12+）和自启动/后台弹窗。
- **通知使用权**只用于通过 `MediaSessionManager` 读取媒体会话，不读取通知内容。

## 电脑端（Windows 桌面版）

源码在 `desktop/`，用 Python 3 + tkinter 编写，界面与规则和手机端保持同一套口径。

### 运行

需要 Windows 10/11 和 Python 3.9+（[python.org](https://www.python.org/downloads/) 的官方安装包自带 tkinter；先确认 `python -c "import tkinter"` 不报错）。

```bat
:: 推荐：双击 desktop\启动听歇.bat，或双击 desktop\ListenBreak.pyw（不弹控制台）
:: 也可以命令行启动：
python desktop\listenbreak_desktop.py
```

- **可选依赖**（用于显示曲目名与播放器名）：`pip install -r desktop/requirements.txt`，安装 `winrt-Windows.Media.Control` 等包。装好后通过 Windows 系统媒体会话（SMTC）读取正在播放的播放器、曲目和歌手。
- **不装也能用**：没有 winrt 时降级为读取输出峰值判断「是否在出声」，仍会计时和提醒，只是看不到曲目名。
- 音量、静音状态、默认输出设备名称与峰值通过 CoreAudio（ctypes 调系统 COM）读取，不需要额外依赖。
- 数据位置：`%APPDATA%\ListenBreak\state.json`；可用环境变量 `LISTENBREAK_HOME` 改到别的目录。
- **免安装 exe**：发布包 `听歇电脑端-v0.5.0.zip` 内附带用 PyInstaller 打包的 `听歇.exe`（双击即可，不依赖本机 Python，已内置 winrt 媒体会话组件）；`启动听歇.bat` 会优先启动它，找不到时再回退到 Python 方式。自行重新打包：

```sh
pip install pyinstaller
pyinstaller --noconfirm --clean --onefile --windowed --name ListenBreak ^
  --icon desktop/assets/app.ico --add-data "desktop/assets;assets" ^
  --hidden-import winrt.windows.media.control --hidden-import winrt.windows.foundation ^
  --hidden-import winrt.windows.foundation.collections --hidden-import winrt.windows.storage.streams ^
  --paths desktop desktop/listenbreak_desktop.py
ren dist\ListenBreak.exe 听歇.exe
```

### 电脑端说明

- 概览 / 记录 / 设置三页与手机端对应：当前曲目与状态、本轮进度、今日/本周额度、休息倒计时、本周复盘、30 天剂量柱状图、最近 7 天列表。
- 强提醒是置顶卡片 + 系统提示音 + 5 分钟休息倒计时；可选「再听 10 分钟」；弱提醒以右下角弹窗出现，不抢焦点。
- 输出设备按名称识别耳机或外放；识别不准时可在「设置 → 输出设备识别」里改成「一律当作耳机」或「一律当作外放」。
- 「设置 → 本机数据」可打开数据文件夹、导入 Android 端导出的历史 CSV（同一天各项取较大值，重复导入不会翻倍）、导出全部历史 CSV。
- 「设置 → 工具」可测试强/弱提醒、重置本轮、重置今日、查看诊断；外观可选深色 / 跟随系统 / 浅色。
- 关闭主窗口即退出程序（没有托盘常驻，退出后不会提醒）。
- 桌面端也可以用 Android 端的剂量口径：成人 80 dB × 40 h/周、儿童 75 dB × 40 h/周；日额度 = 周额度 ÷ 7。

### 电脑端测试

```sh
cd desktop
python -m unittest discover -s tests -v   # 21 条核心逻辑单测
python win_probe.py 4                     # 采样自检：打印几帧媒体会话 / 音量 / 设备
```

## 规则默认值

| 项 | 默认 | 说明 |
|---|---|---|
| 触发 | 40 分钟 | 累计播放到该值进入「待提醒」 |
| 触发方式 | 曲末 | 播完 / 切歌 / 暂停超过宽限 / 换播放器 |
| 暂停宽限 | 30 秒 | 短于它的暂停不算这首结束（躲开来电、通知打断） |
| 短曲防抖 | 20 秒 | 短于它的切歌不算「听完一首」 |
| 长曲 | 10 分钟 | 待提醒状态下单曲连续超过它先弱提醒 |
| 冷却 | 60 秒 | 提醒后等 60 秒清零，重新计时 |
| 中断清零 | 10 分钟 | 暂停超过它，本轮清零 |
| 剂量参照 | 80 dB × 40 h/周 | 儿童 75 dB × 40 h/周；概览按 ÷7 显示日额度；满音量估计 95 dB（可改） |
| 音量提醒 | 85% 持续 5 分钟 | 每天最多 2 次 |

## 实现

- `MusicListenerService`（通知使用权）：只读取系统媒体会话，不读通知内容。
- `WatchService`（前台服务，specialUse）+ `BootReceiver`：锁屏/后台继续计时，开机或更新后恢复。
- `Engine`：每秒 tick，读会话、媒体音量和输出设备；`Logic` 判规则，`DoseModel` 算剂量；状态落盘。
- `Reminders`：弱通知 / 强卡片（悬浮窗或全屏页）/ 休息倒计时 / 周报 / 权限失效。
- `Perms` + `OnboardingActivity`：7 项权限/设置的状态检查与跳转。
- `SelfCheckActivity`：自检与一键复制诊断。
- `ExposureLog`：手动暴露记录；`WeeklyDigest` + `DigestReceiver`：周报；`MainActivity`：首页统计、设置、导出。

## 构建与测试

项目没有使用 Gradle，构建由 `build.sh` 直接调用 JDK 和 Android SDK 工具完成。需要：

- JDK 17+（开发时使用 OpenJDK 21）
- Python 3
- Android SDK：至少一个 API 34 及以上的 platform，以及含 `d8`、`aapt2`、`zipalign`、`apksigner` 的 build-tools

```sh
export ANDROID_HOME=/path/to/android-sdk
./build.sh --test     # 只跑纯逻辑单测
./build.sh            # 单测 + 构建、签名、输出 build/listenbreak.apk
./build.sh 0.3 4      # 改版本名和 versionCode 后构建
```

脚本会优先从 SDK build-tools 里选择可执行的工具，找不到时使用 `PATH` 中的对应工具；也可以用 `AAPT2`、`ZIPALIGN`、`APKSIGNER`、`D8`、`PLATFORM_JAR`、`RESOURCE_JAR` 环境变量覆盖。

首次构建会自动生成 `debug.keystore`（已加入 `.gitignore`，不会进入仓库）。发布 APK 请换用你自己的 release keystore，并且不要把私钥提交到仓库：

```sh
KEYSTORE=release.keystore KEY_ALIAS=your-alias \
KEYSTORE_PASS=... KEY_PASS=... ./build.sh
```

Android 端纯逻辑单测目前共 38 条，覆盖触发阈值、暂停宽限、短曲防抖、剂量公式、音量换算、周额度和日额度限制；桌面端核心逻辑单测 21 条（见上文「电脑端测试」）。

## 项目结构

```text
java/com/dsh/listenbreak/   手机端源码（无第三方 AndroidX 依赖）
res/                        图标、颜色、主题等资源
tests/CoreTest.java         不依赖 Android 的 JVM 单测
docs/                       历史设计记录
build.sh                    手工构建脚本
desktop/                    电脑端（Windows，Python 3 + tkinter）
  listenbreak_core.py       剂量模型、规则引擎、状态存储（纯逻辑）
  win_probe.py              媒体会话（SMTC）与 CoreAudio 采样
  listenbreak_desktop.py    tkinter 界面与提醒窗口
  ListenBreak.pyw           双击启动（无控制台）
  启动听歇.bat              启动脚本（优先 听歇.exe，其次 Python）
  使用说明.txt              电脑端使用说明
  assets/app.png, app.ico   窗口 / exe 图标
  requirements.txt          可选依赖（读取媒体会话）
  tests/test_core.py        核心逻辑单测
LICENSE                     GPL-3.0 许可全文
CHANGELOG.md                更新记录
```

## 隐私说明

- Manifest 没有申请网络权限；不联网、不登录、不上传听歌统计、剂量数据或系统信息。
- 通知使用权只用于读取媒体会话，不读取通知内容。
- 应用数据只保存在本机 `SharedPreferences`；卸载 App 会一并清除。
- CSV 只写到本机 `Download/听歇/导出/`（或应用专属外部目录）。
- 自检页的「一键复制诊断」只在你主动点击时复制到剪贴板，不会自动外发。
- 电脑端同样不联网：只读取 Windows 系统媒体会话的曲目信息（播放器、歌名、歌手）与默认输出设备的名称、音量、静音和峰值，不录音、不读通知内容；数据保存在 `%APPDATA%\ListenBreak\state.json`。未安装 winrt 依赖时只读取输出峰值。

## 已知限制

- 手机读不到真实声压级，剂量是按媒体音量条的**估算**；「满音量约多少 dB」需要按耳机型号大致填（默认 95 dB）。这不是医疗器械，不能替代听力检查。
- 剂量只按耳机播放估算；外放只记录时长，不计入剂量。蓝牙音箱按设备名判断，名字不包含 speaker / 音箱 / bar 等词时仍可能被记成耳机（设置里可改成「一律算耳机」）。
- 播客、有声书也按「在听」计入。
- 概览里的 5 根律动条目前是界面动画，不读取音频内容。
- 应用被「强行停止」后 Android 不允许自动恢复，需要手动打开一次 App；其他情况下前台服务和监听服务会自动恢复。
- 某些厂商系统会限制后台自启/前台服务，需在系统设置里允许。
- 电脑端目前只支持 Windows；非 Windows 系统可以打开界面看历史和导出，但读不到媒体会话与系统音量。
- 电脑端依赖播放器把播放状态接入 Windows 媒体会话（主流播放器和浏览器一般支持）；没接入或未安装 winrt 依赖时，只能按输出峰值粗判是否在播放，安静段落可能被当成暂停，也不会显示曲目名。
- 电脑端关闭窗口即退出，没有托盘常驻；退出期间不提醒。

## 依据与数字核对

- WHO–ITU H.870：成人 80 dB × 40 h/周 = 1.6 Pa²h（儿童 75 dB × 40 h = 0.51 Pa²h）。
- 按此换算：100 dB 用满额度需 **24 分钟**（16 分钟只到 67%）；95 dB 约 76 分钟；85 dB 约 12.6 小时。
- 自定义的「日额度 = 周额度 ÷ 7」只是把周额度平分为 7 天作展示参考；周额度才是累计上限，周报和额度提醒也按周额度计算。
- 单次连续 ≤60 分钟、每 45–60 分钟休息 5–10 分钟、音量 ≤设备最大 60% 为通行建议。
- NIOSH：85 dBA/8 h，+3 dB 安全时长减半。

## 贡献

欢迎提 Issue 或 Pull Request。提交前请先运行 `./build.sh --test`。提交代码即表示你同意按本项目的 GPL-3.0 许可发布你的贡献。

## 许可证

Copyright (C) 2026 听歇（ListenBreak）贡献者。

本项目以 **GNU General Public License v3.0（GPL-3.0-only）** 开源。你可以自由使用、修改和再分发，但衍生作品也必须以 GPL 兼容的许可开源并保留署名。完整条款见 [LICENSE](LICENSE)。
