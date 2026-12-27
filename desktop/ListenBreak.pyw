"""双击启动听歇桌面端（不弹控制台窗口）。"""
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
if HERE not in sys.path:
    sys.path.insert(0, HERE)

try:
    from listenbreak_desktop import main
except Exception as ex:  # 例如用了没有 tkinter 的精简版 Python
    try:
        import ctypes
        ctypes.windll.user32.MessageBoxW(
            None,
            "启动失败：%s\n\n需要 Python 3.9+（python.org 官方安装包自带 tkinter）。" % ex,
            "听歇 ListenBreak", 0x10)
    except Exception:
        pass
    raise

if __name__ == "__main__":
    main()
