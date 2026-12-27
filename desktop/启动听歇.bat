@echo off
chcp 65001 >nul
cd /d "%~dp0"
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
echo 没有找到带 tkinter 的 Python。请先安装 Python 3.9 或更高版本
echo （https://www.python.org/downloads/ ，安装时保留默认的 tcl/tk 选项并勾选 Add python.exe to PATH）。
pause
