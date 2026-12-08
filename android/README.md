# Split 7z Studio — Android

The Android version of Split 7z Studio, with **full parity**: it both **extracts**
split 7-Zip archives (including rescue of ones with a missing part) and **creates**
encrypted, split archives — the same as the desktop app.

Built with **Kotlin + Jetpack Compose**. The engine is the **real 7-Zip CLI**
cross-compiled for Android and bundled inside the app, so it handles split volumes,
AES-256 and header encryption natively — not a limited pure-Java reimplementation.

![Home](../assets/android-home.png)

## How it works

- `app/src/main/jniLibs/<abi>/lib7zz.so` is the real `7zz` binary, cross-compiled
  with the NDK for `arm64-v8a` and `x86_64`. Shipping it as `lib*.so` makes Android
  extract it to the app's native-library dir, the one place a packaged binary may be
  executed. The app runs it with `ProcessBuilder`, exactly like the desktop app runs
  `7z`. See `SevenZip.kt`.
- The app asks for **All files access** so the native engine can work directly on
  your archives in Downloads and other folders (no slow copy into a sandbox). A small
  built-in file browser lets you pick a folder, a `.001` part, or items to pack.

## Build

```bash
# 1. Build the native 7-Zip engine for Android (once, or when bumping 7-Zip):
ANDROID_NDK="$HOME/Android/Sdk/ndk/<version>" ./build-7z-ndk.sh

# 2. Build the app:
./gradlew assembleDebug
# -> app/build/outputs/apk/debug/app-debug.apk
```

Requirements: Android SDK (compileSdk 36), an NDK (r25+), JDK 17+. The prebuilt
`lib7zz.so` files are committed, so step 1 is only needed to rebuild them.

- **minSdk** 24 (Android 7.0) · **targetSdk** 34 · ABIs: arm64-v8a, x86_64

## Layout

| Path | What it is |
|------|------------|
| `app/src/main/java/.../SevenZip.kt` | Runs the bundled 7-Zip: list, extract (+rescue), pack. |
| `app/src/main/java/.../Screens.kt`  | Compose UI: Home, Extract flow, Create flow. |
| `app/src/main/java/.../Storage.kt`  | All-files permission + the file browser. |
| `app/src/main/java/.../Theme.kt`    | Dark theme and the cyan→violet accents. |
| `app/src/main/jniLibs/*/lib7zz.so`  | The native 7-Zip engine, per ABI. |
| `build-7z-ndk.sh` | Cross-compiles 7-Zip for Android with the NDK. |

## A note on passwords

7-Zip encrypts with AES-256. If you forget the password there is **no way to recover
it** — not by this app or any other. Keep created passwords somewhere safe.
