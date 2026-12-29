**One click to install:**

- **Android:** open `Split7zStudio-android.apk` and press Install (Android may ask you to allow apps from your browser).
- **Ubuntu / Debian:** double-click `Split7zStudio-linux.deb` and press Install.
- **Windows:** double-click `Split7zStudio-windows-x64.exe`. If SmartScreen warns, click **More info → Run anyway** (the app is not signed).
- **Any Linux, no install:** `Split7zStudio-linux-x64` (allow it to run as a program first).

**New in 1.2.0**

- A new, calmer look for all apps, light and dark. Every archive is shown as a strip of its parts, and the strip fills up while it works.
- The apps name the parts to download again, and say so when any of several can be the damaged one. A checksum file (.sfv, .md5, .sha1, .sha256) next to them makes it certain.
- Extract only the files you choose. Single `.7z` and `.zip` files work too.
- If the folder exists already: make a new one, replace the files, or add only what is missing.
- Speed and time left, and a warning before you start if the disk is too full.
- Create: several files and folders in one archive, the number of parts beforehand, a check of the finished archive, and a `.sha256` file.
- Android: the work goes on in the background with a notification, also when you turn the phone. "Open with" and "Share" from other apps.
- All apps now come with 7-Zip 26.06.

**Fixed**

- A stopped or failed job leaves no half-written files, and never touches files that were there before.
- A wrong password is noticed before anything is written, and a damaged part is no longer taken for a wrong password.
- An empty or broken first part no longer hides its archive.
- Files with special characters in their names, links, and files with the same name are no longer lost.
- Passwords are no longer visible to other programs on the computer.
- Android: the app icon and the start screen no longer have a black edge.
