#!/usr/bin/env bash
# Build a single-file Linux app (Split7zStudio-linux-x64) with 7-Zip bundled
# inside, so it needs nothing installed. Output lands in dist/.
set -e
cd "$(dirname "$0")"

# 1. a build virtual environment
python3 -m venv .buildvenv
.buildvenv/bin/pip install -q --upgrade pip
.buildvenv/bin/pip install -q PySide6-Essentials pyinstaller

# 2. the official 7-Zip console binary to bundle
if [ ! -f 7zz ]; then
    curl -fsSL -o 7z.tar.xz https://www.7-zip.org/a/7z2301-linux-x64.tar.xz
    tar -xf 7z.tar.xz 7zz
    chmod +x 7zz
    rm -f 7z.tar.xz
fi

# 3. build
cp Split7zStudio.pyw Split7zStudio.py
.buildvenv/bin/pyinstaller --noconfirm --clean --onefile --name Split7zStudio \
    --add-binary "7zz:." --add-data "app_icon.png:." Split7zStudio.py
mv -f dist/Split7zStudio dist/Split7zStudio-linux-x64
rm -f Split7zStudio.py
echo
echo "Built:  dist/Split7zStudio-linux-x64"
