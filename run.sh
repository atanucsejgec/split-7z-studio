#!/usr/bin/env bash
# Create the virtual environment on first run, then launch Split 7z Studio.
set -e
cd "$(dirname "$0")"
if ! command -v 7z >/dev/null 2>&1 && ! command -v 7zz >/dev/null 2>&1; then
    echo "7-Zip is not installed.  Run:  sudo apt install 7zip" >&2
fi
if [ ! -e .venv/ready ]; then       # also when an earlier try broke off
    echo "Setting up (first run only)…"
    python3 -m venv .venv
    .venv/bin/pip install -q -r requirements.txt
    touch .venv/ready
fi
exec .venv/bin/python Split7zStudio.pyw "$@"
