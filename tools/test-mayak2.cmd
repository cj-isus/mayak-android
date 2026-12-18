@echo off
setlocal
cd /d "%~dp0"
where py.exe >nul 2>nul
if errorlevel 1 (
    python -B start_pair.py
) else (
    py -3 -B start_pair.py
)
set "result=%errorlevel%"
pause
exit /b %result%
