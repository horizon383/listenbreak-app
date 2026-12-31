@echo off
chcp 65001 >nul
cd /d "%~dp0"
if exist "听歇.exe" (
  start "" "听歇.exe"
  exit /b 0
)
where pythonw >nul 2>nul
if %errorlevel%==0 (
  python -c "import tkinter" >nul 2>nul
  if not errorlevel 1 (
    start "" pythonw "ListenBreak.pyw"
    exit /b 0
  )
)
where py >nul 2>nul
if %errorlevel%==0 (
  py -3 -c "import tkinter" >nul 2>nul
  if not errorlevel 1 (
    where pyw >nul 2>nul
    if errorlevel 1 (
      start "" py -3 "ListenBreak.pyw"
    ) else (
      start "" pyw -3 "ListenBreak.pyw"
    )
    exit /b 0
  )
)
echo 没有找到可用的启动方式。
echo 请直接双击 听歇.exe（免安装）；如果它被安全软件拦下，
echo 请安装带 tkinter 的 Python 3.9+（https://www.python.org/downloads/）后再运行本脚本。
pause
