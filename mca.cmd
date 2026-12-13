@echo off
setlocal
where uv >nul 2>&1
if errorlevel 1 (
    echo Golem needs uv. Install it for this user, then run .\mca.cmd doctor. 1>&2
    exit /b 1
)
set PYTHONUTF8=1
uv run --quiet --python 3.12 --script "%~dp0server\desktop.py" %*
exit /b %errorlevel%
