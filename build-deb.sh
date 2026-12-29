#!/usr/bin/env bash
# Package the app into a .deb installer, dist/Split7zStudio-linux.deb. Run build-linux.sh first.
set -euo pipefail
cd "$(dirname "$0")"
VERSION="$(sed -n 's/^VERSION = "\([0-9.]*\)".*/\1/p' Split7zStudio.pyw)"
ROOT="$(mktemp -d)"; trap 'rm -rf "$ROOT"' EXIT
chmod 755 "$ROOT"
mkdir -p "$ROOT/DEBIAN" "$ROOT/usr/bin" "$ROOT/usr/lib"
cp -r dist/split7z-studio "$ROOT/usr/lib/split7z-studio"
chmod -R u=rwX,go=rX "$ROOT/usr/lib"
ln -s ../lib/split7z-studio/split7z-studio "$ROOT/usr/bin/split7z-studio"
install -Dm644 packaging/split7z-extractor.desktop -t "$ROOT/usr/share/applications"
for png in packaging/hicolor/*/split7z-studio.png; do
    size="$(basename "$(dirname "$png")")"
    install -Dm644 "$png" -t "$ROOT/usr/share/icons/hicolor/${size}x${size}/apps"
done
install -Dm644 LICENSE "$ROOT/usr/share/doc/split7z-studio/copyright"
ln -s ../../../lib/split7z-studio/_internal/licenses "$ROOT/usr/share/doc/split7z-studio/licenses"
SIZE="$(du -sk "$ROOT/usr" | cut -f1)"
sed "s/@VERSION@/$VERSION/; s/@SIZE@/$SIZE/" packaging/control.in > "$ROOT/DEBIAN/control"
install -m755 packaging/postinst "$ROOT/DEBIAN/postinst"
install -m755 packaging/postinst "$ROOT/DEBIAN/postrm"
mkdir -p dist
dpkg-deb --root-owner-group --build "$ROOT" dist/Split7zStudio-linux.deb
