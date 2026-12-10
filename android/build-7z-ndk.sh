#!/usr/bin/env bash
# Cross-compile the real 7-Zip CLI (7zz) for Android with the NDK and place the
# binaries where the app bundles them (app/src/main/jniLibs/<abi>/lib7zz.so).
#
# The app ships 7zz as "lib7zz.so" so Android extracts it to the app's native
# library dir, where it is allowed to be executed (W^X). The app then runs it
# exactly like the desktop app runs 7-Zip. This is what gives full parity:
# split volumes, AES-256, header encryption, create and extract — all native.
#
# Usage:  ANDROID_NDK=/path/to/ndk ./build-7z-ndk.sh
# Needs:  a 7-Zip source tree (downloaded automatically if curl is available),
#         the NDK (any r25+), and 7z/7za on PATH to unpack the source .7z.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
NDK="${ANDROID_NDK:-${ANDROID_NDK_HOME:-}}"
API="${API:-24}"
VER="${SEVENZIP_VERSION:-2606}"
[ -n "$NDK" ] || { echo "Set ANDROID_NDK to your NDK path"; exit 1; }
TC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
[ -d "$TC" ] || { echo "No NDK toolchain at $TC"; exit 1; }

work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
cd "$work"
echo ">> fetching 7-Zip $VER source"
# new releases are hosted on GitHub (7-zip.org links there); older ones on 7-zip.org
curl -fsSL --retry 3 -o src.7z "https://github.com/ip7z/7zip/releases/download/${VER:0:2}.${VER:2}/7z${VER}-src.7z" ||
  curl -fsSL --retry 3 -o src.7z "https://www.7-zip.org/a/7z${VER}-src.7z"
mkdir src && (cd src && 7z x -y ../src.7z >/dev/null)

build() {  # $1 = clang triple prefix, $2 = jniLibs abi dir
  echo ">> building $2"
  ( cd "src/CPP/7zip/Bundles/Alone2" && rm -rf _o &&
    make -s -j"$(nproc)" -f makefile.gcc \
      CC="$TC/$1$API-clang" CXX="$TC/$1$API-clang++" \
      CFLAGS_WARN_WALL= LIB2="" LDFLAGS="-static-libstdc++" )
  install -D "src/CPP/7zip/Bundles/Alone2/_o/7zz" \
    "$HERE/app/src/main/jniLibs/$2/lib7zz.so"
}

# No USE_ASM / IS_X64 -> portable C/C++, so it cross-compiles cleanly for ARM.
# Android folds pthread/dl into libc, so LIB2 (its -lpthread -ldl) must be empty.
build aarch64-linux-android arm64-v8a
build x86_64-linux-android  x86_64

# 7-Zip's license (LGPL + unRAR restriction) must ship with the app; the
# About & licenses screen reads these.
install -D -m644 src/DOC/License.txt "$HERE/app/src/main/assets/licenses/7-zip-license.txt"
install -D -m644 src/DOC/copying.txt "$HERE/app/src/main/assets/licenses/lgpl-2.1.txt"

echo ">> done:"
file "$HERE"/app/src/main/jniLibs/*/lib7zz.so
