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
      <td align="center"><img src="assets/extract-check.png" width="380" alt="Checking a split archive before extracting"></td>
      <td align="center"><img src="assets/create-options.png" width="380" alt="Creating an encrypted, split archive"></td>
      <td align="center"><img src="assets/android-home.png" width="190" alt="Split 7z Studio on Android"></td>
    </tr>
    <tr>
      <td align="center"><b>Check before extracting</b></td>
      <td align="center"><b>Encrypt and split</b></td>
      <td align="center"><b>Android</b></td>
    </tr>
  </table>
</div>

---

## ✨ Features

A big download, such as a video course, is often cut into pieces (`name.7z.001`, `name.7z.002`, …). This app joins and
opens them, and makes them, in four clear steps.

**Extract**
- Finds every split archive in a folder (and its subfolders), in `name.7z.001` or
  `name_7z.001` style.
- Shows each archive with its size, part count and status **before** extracting.
- Detects a missing part or a wrong password and explains it in plain words.
- **Rescue mode:** when a part is missing or damaged, it still saves every file that is
  not inside the broken part, and lists the damaged ones in `DAMAGED FILES.txt`.
- Optional: delete the parts after a successful extraction to save space.

**Create**
- Packs a folder, or any set of files, into a single `.7z` archive.
- Optional password, with the file names hidden too (AES-256).
- Split into parts of any size (100 MB, 1 GB, 4 GB for FAT32/DVD, or a custom size), or
  keep it as one file.
- Store mode for already-compressed files (videos, photos) packs fast with no size loss.

### 🛟 How the rescue works

A split 7-Zip archive keeps its list of files in the **last** part. As long as that part is
present, Split 7z Studio can open the archive even when a middle part is missing: while
7-Zip runs, it puts a temporary empty stand-in where the missing part should be (it uses no
disk space and is removed afterwards). Every file that lies outside the missing part comes
out whole; files that lie inside it come out broken and are listed for you. If the **last**
part is the one missing, nothing can be extracted, and the app says so.

### 🔐 A note on passwords

7-Zip encrypts with AES-256. If you forget the password there is **no way to recover it** —
not by this app or any other. Keep created passwords somewhere safe.

---

## 📲 Download & Install

Nothing else to install: 7-Zip is already inside.

| System | Download | Then |
|---|---|---|
| **Android 7.0+** | [Split 7z Studio.apk](https://drive.google.com/file/d/1f2b9AzNPDwcVuIL2n3Hp6gR4zXKcnFRc/view?usp=sharing) ([mirror](https://github.com/atanucsejgec/split-7z-studio/releases/latest/download/Split7zStudio-android.apk)) | Open it and press **Install**. If Android asks, allow installing from your browser or Drive. |
| **Ubuntu / Debian** | [Split7zStudio-linux.deb](https://github.com/atanucsejgec/split-7z-studio/releases/latest/download/Split7zStudio-linux.deb) | Double-click it and press **Install**. It appears in your app menu. |
| **Windows** | [Split7zStudio-windows-x64.exe](https://github.com/atanucsejgec/split-7z-studio/releases/latest/download/Split7zStudio-windows-x64.exe) | Double-click it. If SmartScreen warns (the app is not signed), click **More info → Run anyway**. |
| **Any Linux, no install** | [Split7zStudio-linux-x64](https://github.com/atanucsejgec/split-7z-studio/releases/latest/download/Split7zStudio-linux-x64) | `chmod +x Split7zStudio-linux-x64 && ./Split7zStudio-linux-x64` |

The Android app needs no file permission: you choose the files and the save folder yourself. New versions install over the old one.

---

## 🛠️ Build from Source

You need Python 3.9 or newer, `PySide6-Essentials` and 7-Zip.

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

Open the [`android/`](android/) folder in Android Studio, or run `./gradlew assembleDebug` in it (JDK 17 or 21).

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
    B -->|part missing or damaged| D[Rescue mode: stand-in part]
    D --> C
    C --> E[(Your files)]
    F([Files to pack]) --> G[7-Zip: split and encrypt]
    G --> H[(.7z.001, .002, ...)]
```

---

## 📁 Project Structure

| Path | What it is |
|------|------------|
| `Split7zStudio.pyw` | The whole app — one file. |
| `requirements.txt` | Python dependency (PySide6). |
| `run.sh` / `run-windows.bat` | Run from source (sets up a venv first). |
| `build-linux.sh` | Build the one-file Linux app with PyInstaller. |
| `build-deb.sh`, `packaging/` | Package the Linux binary as a `.deb` installer. |
| `.github/workflows/build.yml` | CI that builds the Windows `.exe`, Linux binary and `.deb` and attaches them to a Release. |
| `android/` | The Android app (Kotlin, Jetpack Compose). |
| `tests/` | Tests of the 7-Zip engine. |
| `assets/`, `docs/` | README pictures. |

---

## ❓ FAQ

**Q: A part is missing. Can I still open the archive?**
Often, yes. Turn on **Rescue mode**: every file outside the missing part is saved. If the **last** part is missing, nothing can be extracted.

**Q: I forgot the password. Can the app recover it?**
No. 7-Zip uses AES-256, and nobody can open it without the password.

**Q: On Android, why can't I pick the whole Download folder?**
Android doesn't let apps open all of it. Use **Pick the parts** and select every part instead.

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

Please keep the one-file structure and the existing style, and test both the Extract and
Create flows before opening a pull request.

<div align="center">

[![Contributors](https://contrib.rocks/image?repo=atanucsejgec/split-7z-studio)](https://github.com/atanucsejgec/split-7z-studio/graphs/contributors)

</div>

---

## 📄 License

MIT — see [LICENSE](LICENSE). You are free to use, copy, modify and distribute this
software, including for your own projects, as long as the copyright notice is kept.

The apps include [7-Zip](https://www.7-zip.org), which is under the GNU LGPL with the unRAR restriction.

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
