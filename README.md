<h1 align="center">Split 7z Studio</h1>

<div align="center">

[![Latest release](https://img.shields.io/github/v/release/atanucsejgec/split-7z-studio?style=for-the-badge&label=Split%207z%20Studio&color=00D4FF)](https://github.com/atanucsejgec/split-7z-studio/releases/latest)
![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Linux](https://img.shields.io/badge/Linux-Ubuntu%20%2F%20Debian-E95420?style=for-the-badge&logo=linux&logoColor=white)
![Windows](https://img.shields.io/badge/Windows-x64-0078D4?style=for-the-badge)
[![License](https://img.shields.io/badge/License-MIT-00C87A?style=for-the-badge)](LICENSE)

**Extract and create split 7-Zip archives, and rescue files even when a part is missing**

<a href="https://drive.google.com/file/d/1f2b9AzNPDwcVuIL2n3Hp6gR4zXKcnFRc/view?usp=sharing"><img src="docs/download-android.svg" alt="Download the Android APK" width="222"></a>
<a href="https://github.com/atanucsejgec/split-7z-studio/releases/latest/download/Split7zStudio-linux.deb"><img src="docs/download-linux.svg" alt="Download for Linux (.deb)" width="222"></a>
<a href="https://github.com/atanucsejgec/split-7z-studio/releases/latest/download/Split7zStudio-windows-x64.exe"><img src="docs/download-windows.svg" alt="Download for Windows (.exe)" width="222"></a>

[📱 Android APK](https://drive.google.com/file/d/1f2b9AzNPDwcVuIL2n3Hp6gR4zXKcnFRc/view?usp=sharing) • [🐧 Linux .deb](https://github.com/atanucsejgec/split-7z-studio/releases/latest/download/Split7zStudio-linux.deb) • [🪟 Windows .exe](https://github.com/atanucsejgec/split-7z-studio/releases/latest/download/Split7zStudio-windows-x64.exe) • [📦 All releases](https://github.com/atanucsejgec/split-7z-studio/releases) • [🐛 Report Bug](https://github.com/atanucsejgec/split-7z-studio/issues/new)

</div>

---

## 📱 Screenshots

<div align="center">
  <table>
    <tr>
      <td align="center"><img src="assets/extract-check.png" width="400" alt="Three archives are found; one of them lacks part .003, and 6 of its 8 files can still be saved"></td>
      <td align="center"><img src="assets/extract-done.png" width="400" alt="The result: which files are damaged, and that part .003 has to be downloaded again"></td>
    </tr>
    <tr>
      <td align="center"><b>Check before extracting</b></td>
      <td align="center"><b>Save what is left, and know what to download again</b></td>
    </tr>
    <tr>
      <td align="center"><img src="assets/create-options.png" width="400" alt="Name, size of the parts, password and checksum file for a new archive"></td>
      <td align="center"><img src="assets/android-home.png" width="180" alt="Split 7z Studio on Android"></td>
    </tr>
    <tr>
      <td align="center"><b>Encrypt and split</b></td>
      <td align="center"><b>The same on Android</b></td>
    </tr>
  </table>
</div>

---

## ✨ Features

A big download, such as a video course, is often cut into pieces (`name.7z.001`, `name.7z.002`, …). This app joins and
opens them, and makes them, in four clear steps. The Linux, Windows and Android apps can do the same.

**Extract**
- Finds every archive in a folder and its subfolders, split (`name.7z.001` or `name_7z.001`) or in one piece. Single
  `.7z` and `.zip` files work too.
- Shows each archive **before** extracting: its parts drawn to scale, what is missing or not fully downloaded, how many
  files can still be saved, and whether the disk has enough room.
- **Rescues** what is left: when a part is missing or damaged, every file outside of it still comes out whole, and the
  damaged ones are listed in `DAMAGED FILES.txt`.
- **Names the parts to download again**, exactly if there is a checksum file (`.sfv`, `.md5`, `.sha1`, `.sha256`) next to
  them. One click copies the names.
- Extract everything or only the files you choose, or just test the archive without writing anything.
- Checks the password before it starts, also when even the file names are hidden.
- If the folder exists already: make a new one, replace the files, or add only what is missing.
- Optional: delete the parts when everything came out without errors.

**Create**
- Packs any files and folders into one `.7z`, split into parts of any size (100 MB, 700 MB, 4 GB for USB sticks and DVDs,
  or your own size) or in one piece. The number of parts is shown beforehand.
- Optional password (AES-256), with the file names hidden too.
- Reads the finished archive back to make sure that it is good, and can write a `.sha256` file next to it.
- An archive is only put in its place when it is complete, so stopping never leaves half of one behind.

**Everywhere**
- Progress with speed and time left. On Android the work goes on in the background, with a notification.
- Light and dark, like the system or as you like it.
- Works with screen readers and with big letters. On the computer everything can be done with the keyboard.
- No ads, no account, no internet: your files stay on your device.

### 🛟 How the rescue works

A split 7-Zip archive keeps its list of files in the **last** part. As long as that part is present, Split 7z Studio can
open the archive even when another part is missing: it shows 7-Zip an empty stand-in in its place. The stand-in needs no
disk space, and your parts are never changed. Every file that lies outside the missing part comes out whole; files that
lie inside of it come out broken and are listed for you. If the **last** part is missing, nothing can be extracted, and
the app says so.

### 🔐 A note on passwords

7-Zip encrypts with AES-256. If you forget the password there is **no way to recover it** —
not by this app or any other. Keep created passwords somewhere safe.

---

## 📲 Download & Install

Nothing else to install: 7-Zip is already inside.

| System | Download | Then |
|---|---|---|
| **Android 7.0+ (64-bit)** | [Split 7z Studio.apk](https://drive.google.com/file/d/1f2b9AzNPDwcVuIL2n3Hp6gR4zXKcnFRc/view?usp=sharing) ([mirror](https://github.com/atanucsejgec/split-7z-studio/releases/latest/download/Split7zStudio-android.apk)) | Open it and press **Install**. If Android asks, allow installing from your browser or Drive. |
| **Ubuntu 22.04+ / Debian 12+** | [Split7zStudio-linux.deb](https://github.com/atanucsejgec/split-7z-studio/releases/latest/download/Split7zStudio-linux.deb) | Double-click it and press **Install**. It appears in your app menu, and opens `.7z.001` files from the file manager. |
| **Windows 10+ (64-bit)** | [Split7zStudio-windows-x64.exe](https://github.com/atanucsejgec/split-7z-studio/releases/latest/download/Split7zStudio-windows-x64.exe) | Double-click it. If SmartScreen warns (the app is not signed), click **More info → Run anyway**. |
| **Any Linux from 2022 on, no install** | [Split7zStudio-linux-x64](https://github.com/atanucsejgec/split-7z-studio/releases/latest/download/Split7zStudio-linux-x64) | `chmod +x Split7zStudio-linux-x64 && ./Split7zStudio-linux-x64` |

The Android app needs no permission for your files: you choose the files and the save folder yourself. New versions install over the old one.

---

## 🛠️ Build from Source

You need Python 3.9 or newer, `PySide6-Essentials` and 7-Zip (best the newest one from [7-zip.org](https://www.7-zip.org)).

### Linux

```bash
sudo apt install 7zip python3-venv        # once
./run.sh                                   # creates a venv, installs PySide6, launches
```

Or by hand:

```bash
python3 -m venv .venv
.venv/bin/pip install PySide6-Essentials
.venv/bin/python Split7zStudio.pyw
```

### Windows

1. Install **Python** from <https://python.org> (tick *Add python.exe to PATH*).
2. Install **7-Zip** from <https://www.7-zip.org>.
3. In a terminal: `pip install PySide6-Essentials`
4. Double-click **`Split7zStudio.pyw`** (no console window appears).

### Android

Open the [`android/`](android/) folder in Android Studio, or run `./gradlew assembleDebug` in it (JDK 17 or 21). More in
its [README](android/README.md).

### Tests

They make real archives and need a 7-Zip on the `PATH` (`SEVENZIP=/path/to/7zz` for the Android ones):

```bash
.venv/bin/pip install pytest && .venv/bin/python -m pytest tests/     # the desktop app
cd android && ./gradlew testDebugUnitTest                             # the engine of the Android app
```

---

## 🏗️ Tech Stack

| Technology | Purpose |
|---|---|
| 7-Zip | Extracting, packing, splitting and AES-256 encryption |
| Python + PySide6 | The Linux and Windows app |
| Kotlin + Jetpack Compose | The Android app |
| Android NDK | Builds the real 7-Zip for phones |
| PyInstaller + GitHub Actions | Build the one-file apps |

---

## 🗺️ Architecture

```mermaid
flowchart LR
    A([Parts or a folder]) --> B[Check: parts, size, password]
    B -->|all fine| C[7-Zip extracts]
    B -->|part missing or cut short| D[Rescue: an empty stand-in for it]
    D --> C
    C --> E[(Your files, and which parts to download again)]
    F([Files to pack]) --> G[7-Zip: split and encrypt]
    G --> H[Read back and check]
    H --> I[(.7z.001, .002, ...)]
```

---

## 📁 Project Structure

| Path | What it is |
|------|------------|
| `Split7zStudio.pyw` | The whole desktop app, in one file. |
| `requirements.txt` | Python dependency (PySide6). |
| `run.sh` / `run-windows.bat` | Run from source (sets up a venv first). |
| `build-linux.sh`, `build-deb.sh` | Build the one-file Linux app and its `.deb` installer in `dist/`. |
| `packaging/` | What the installers need: icons, menu entry, licences, and the script that gets 7-Zip. |
| `.github/workflows/` | Tests on every push; on a version tag they also build and publish the Windows and Linux apps. |
| `android/` | The Android app (Kotlin, Jetpack Compose). |
| `tests/` | Tests of the desktop app, with real archives. |
| `assets/`, `docs/` | Pictures for this README, and the text of the next release. |

---

## ❓ FAQ

**Q: A part is missing. Can I still open the archive?**
Often, yes. Extract it as usual: every file outside the missing part is saved, and the app tells you which parts to download again. If the **last** part is missing, nothing can be extracted.

**Q: Some files came out damaged. Do I have to download everything again?**
No. The app names the damaged part. Download only that one and extract again. If the files are packed together, any of several
parts can be the damaged one: then the app says so. A checksum file (`.sfv`, `.md5`, `.sha1` or `.sha256`) next to the parts makes it certain.

**Q: I forgot the password. Can the app recover it?**
No. 7-Zip uses AES-256, and nobody can open it without the password.

**Q: On Android, why can't I pick the whole Download folder?**
Android doesn't let apps open all of it. Use **Choose files** and select every part instead: hold one, then tap the others.

---

## 👨‍💻 Developer

<div align="center">

**Atanu Biswas**

[![GitHub](https://img.shields.io/badge/GitHub-181717?style=for-the-badge&logo=github&logoColor=white)](https://github.com/atanucsejgec)
[![LinkedIn](https://img.shields.io/badge/LinkedIn-0A66C2?style=for-the-badge&logo=linkedin&logoColor=white)](https://www.linkedin.com/in/atanu-biswas-58aa0b28b/)
[![Instagram](https://img.shields.io/badge/Instagram-E4405F?style=for-the-badge&logo=instagram&logoColor=white)](https://www.instagram.com/atanubiswas7450/)

</div>

---

## 🤝 Contributors

Everyone is welcome to use, change and build on this project — it is open source under the
MIT license.

- **Use it or change it for yourself:** just clone or [fork](https://github.com/atanucsejgec/split-7z-studio/fork)
  the repo and edit away. The app is a single Python file, so it is easy to read and tweak.
- **Suggest a change back:** fork the repo, commit your change on a branch, and open a
  **pull request**. Small, focused changes are easiest to review.
- **Report a bug or request a feature:** open an
  [issue](https://github.com/atanucsejgec/split-7z-studio/issues).

To run your changes:

```bash
./run.sh            # Linux (or: .venv/bin/python Split7zStudio.pyw)
```

Please keep the one-file structure and the existing style, and run the tests before opening a
pull request.

<div align="center">

[![Contributors](https://contrib.rocks/image?repo=atanucsejgec/split-7z-studio)](https://github.com/atanucsejgec/split-7z-studio/graphs/contributors)

</div>

---

## 📄 License

MIT — see [LICENSE](LICENSE). You are free to use, copy, modify and distribute this
software, including for your own projects, as long as the copyright notice is kept.

The apps include [7-Zip](https://www.7-zip.org), which is under the GNU LGPL with the unRAR restriction. The Linux and
Windows apps also include Qt for Python (PySide6), which is under the GNU LGPL. The licence texts are inside the apps,
under **About**.

---

## 🙏 Acknowledgements

* 7-Zip by Igor Pavlov
* PySide6 (Qt for Python)
* Jetpack Compose

<sub>The Android robot is reproduced or modified from work created and shared by Google and used according to terms described in the [Creative Commons 3.0 Attribution License](https://creativecommons.org/licenses/by/3.0/).</sub>

---

<div align="center">

⭐ If you find this app useful, please star the repository! ⭐

[📱 Android APK](https://drive.google.com/file/d/1f2b9AzNPDwcVuIL2n3Hp6gR4zXKcnFRc/view?usp=sharing) • [🐧 Linux .deb](https://github.com/atanucsejgec/split-7z-studio/releases/latest/download/Split7zStudio-linux.deb) • [🪟 Windows .exe](https://github.com/atanucsejgec/split-7z-studio/releases/latest/download/Split7zStudio-windows-x64.exe) • [📦 All releases](https://github.com/atanucsejgec/split-7z-studio/releases) • [🐛 Report Bug](https://github.com/atanucsejgec/split-7z-studio/issues/new)

</div>

<p align="center">
  <img src="https://capsule-render.vercel.app/api?type=waving&color=0:7F52FF,100:00D4FF&height=120&section=footer&animation=fadeIn" width="100%"/>
</p>
