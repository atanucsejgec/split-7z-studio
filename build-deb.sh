#!/usr/bin/env bash
# Package an already-built Linux binary into a .deb installer.
# Usage: build-deb.sh <path-to-binary> [version]
set -e
cd "$(dirname "$0")"
BIN="${1:?usage: build-deb.sh <binary> [version]}"
VER="${2:-1.0.0}"; VER="${VER#v}"
ROOT="deb/split7z-studio_${VER}_amd64"
rm -rf deb; mkdir -p "$ROOT/DEBIAN" "$ROOT/usr/bin" \
    "$ROOT/usr/share/applications" "$ROOT/usr/share/icons/hicolor/256x256/apps"
install -m0755 "$BIN" "$ROOT/usr/bin/split7z-studio"
install -m0644 packaging/icon.png "$ROOT/usr/share/icons/hicolor/256x256/apps/split7z-studio.png"
install -m0644 packaging/split7z-extractor.desktop "$ROOT/usr/share/applications/split7z-extractor.desktop"
SIZE_KB=$(du -sk "$ROOT/usr" | cut -f1)
sed "s/@VERSION@/$VER/; s/@SIZE@/$SIZE_KB/" packaging/control.in > "$ROOT/DEBIAN/control"
install -m0755 packaging/postinst "$ROOT/DEBIAN/postinst"
install -m0755 packaging/postinst "$ROOT/DEBIAN/postrm"
OUT="split7z-studio_${VER}_amd64.deb"
dpkg-deb --root-owner-group --build "$ROOT" "$OUT"
echo "built $OUT"
