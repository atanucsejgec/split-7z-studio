#!/usr/bin/env bash
# Gets the official 7-Zip program that goes into the apps, and makes sure it is the right file.
# Usage: packaging/get-7zip.sh linux|windows     -> 7zz or 7za.exe in the project folder
set -euo pipefail
cd "$(dirname "$0")/.."
case "${1:-linux}" in
    linux)   from=7z2606-linux-x64.tar.xz  inside=7zz          to=7zz
             sum=2b539cf067b2ad48e1baa5093dbaa8818b73542d1222a0ffde9dc5f2922ea62e ;;
    windows) from=7z2606-extra.7z          inside=x64/7za.exe  to=7za.exe
             sum=396c180f12d2247c24b0b1fcd482c6fc2a2700f61211ffede1061dd971f5e104 ;;
    *)       echo "usage: $0 linux|windows" >&2; exit 1 ;;
esac
work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
curl -fsSL --retry 5 --retry-all-errors -o "$work/$from" "https://github.com/ip7z/7zip/releases/download/26.06/$from"
echo "$sum  $work/$from" | sha256sum -c --quiet -
case "$from" in
    *.tar.xz) tar -xf "$work/$from" -C "$work" "$inside" ;;
    *)        7z x -y -bd "-o$work" "$work/$from" "$inside" > /dev/null ;;
esac
cp "$work/$inside" "$to" && chmod 755 "$to"
echo "got $to from $from"
