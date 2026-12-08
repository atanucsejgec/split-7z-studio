@echo off
rem Launch Split 7z Studio on Windows. Needs Python and 7-Zip installed.
cd /d "%~dp0"
if not exist .venv\ (
    echo Setting up ^(first run only^)...
    python -m venv .venv
    .venv\Scripts\pip install -r requirements.txt
)
start "" .venv\Scripts\pythonw Split7zStudio.pyw %*
