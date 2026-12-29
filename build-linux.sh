#!/usr/bin/env bash
# Build the app for Linux with 7-Zip inside, so it needs nothing installed: as one file
# (dist/Split7zStudio-linux-x64) and as a folder for build-deb.sh (dist/split7z-studio).
# It runs on this version of Linux and on newer ones, not on older ones; the released file is
# built on Ubuntu 22.04 (see .github/workflows/build.yml).
set -euo pipefail
cd "$(dirname "$0")"

# 1. a build virtual environment
python3 -m venv .buildvenv
.buildvenv/bin/pip install -q --upgrade pip
.buildvenv/bin/pip install -q -r requirements.txt pyinstaller

# 2. the official 7-Zip program to put in
packaging/get-7zip.sh linux

# 3. build, and see whether both start
.buildvenv/bin/pyinstaller --noconfirm --clean --log-level WARN packaging/split7z-studio.spec
export QT_QPA_PLATFORM=offscreen
dist/Split7zStudio-linux-x64 --which-7z
dist/split7z-studio/split7z-studio --which-7z
echo
echo "Built:  dist/Split7zStudio-linux-x64"
