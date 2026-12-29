@echo off
rem Launch Split 7z Studio on Windows. Needs Python and 7-Zip installed.
cd /d "%~dp0"
if not exist .venv\ready (
    echo Setting up ^(first run only^)...
    python -m venv .venv && .venv\Scripts\pip install -q -r requirements.txt && echo ok> .venv\ready
)
if not exist .venv\ready (
    pause
    exit /b 1
)
start "" .venv\Scripts\pythonw Split7zStudio.pyw %*
