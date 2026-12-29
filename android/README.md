# Split 7z Studio for Android

The Android version of Split 7z Studio. It can do the same as the desktop app: extract split 7-Zip archives, rescue what
is left when a part is missing, and create encrypted, split archives.

It is made with **Kotlin and Jetpack Compose**. The work is done by the **real 7-Zip program**, built for Android and
shipped inside the app, so split volumes, AES-256 and hidden file names work as they do on a computer.

![Home](../assets/android-home.png)

## How it works

- `app/src/main/jniLibs/<abi>/lib7zz.so` is the `7zz` program, built with the NDK for `arm64-v8a` and `x86_64`. As a
  `lib*.so` file, Android puts it into the app's folder for native code, the only place from which an app may run a
  program. The app starts it with `ProcessBuilder` and types the password in, so no other app can read it.
- The app asks for **no permission for your files**. You choose files and folders with Android's own picker, or send them
  from another app with *Open with* or *Share*. 7-Zip needs real files, so the app gives it stand-ins of the parts
  (`Stage.kt`): only the bytes that 7-Zip will read are copied, and nothing at all if the parts can be read in place.
- Files are written straight to `Download/Split7zStudio` where Android allows it. For any other folder they are unpacked in
  the app's own storage and handed over one by one, so the space is needed only once.
- A foreground service keeps the work going while the app is in the background. The notification shows the progress and has
  a Stop button. That is what the four permissions in the manifest are for; there is none for the internet.

## Build

```bash
./gradlew assembleDebug          # -> app/build/outputs/apk/debug/app-debug.apk
```

You need the Android SDK (platform 37) and JDK 17 or newer. The `lib7zz.so` files are in the repository. To build them
again, or for a newer 7-Zip, you also need an NDK (r25 or newer):

```bash
ANDROID_NDK="$HOME/Android/Sdk/ndk/<version>" ./build-7z-ndk.sh
```

minSdk 24 (Android 7.0), targetSdk 36, for arm64-v8a and x86_64.

## Tests

The tests make real archives and run the engine of the app on them, on your computer. They need a 7-Zip for it, on the
`PATH` or named with `SEVENZIP` (`../packaging/get-7zip.sh linux` gets one):

```bash
SEVENZIP="$PWD/../7zz" ./gradlew testDebugUnitTest
```

## Layout

All of it is in `app/src/main/java/com/crontel/split7zstudio/`. The first group knows nothing about Android, so it can be
tested on a computer.

| File | What it is |
|------|------------|
| `Archives.kt` | Finds archives and their parts; works out which files a missing part takes with it |
| `Stage.kt` | Gives 7-Zip the parts as files, with empty stand-ins for the missing ones |
| `SevenZip.kt` | Runs 7-Zip and understands what it prints |
| `Folder.kt` | Where the results go: a real folder, or one that only Android can write to |
| `Jobs.kt` | Extracting, testing and packing, from the first check to the last file |
| `Pieces.kt` | What the strip of parts shows |
| `Storage.kt` | Files and folders as Android hands them out |
| `Studio.kt` | What the app is doing and what the user has chosen |
| `Keeper.kt` | The foreground service and its notifications |
| `HomeScreen.kt`, `ExtractScreens.kt`, `CreateScreens.kt` | The pages |
| `Widgets.kt`, `Strip.kt`, `Icons.kt`, `Theme.kt` | What the pages are made of |
