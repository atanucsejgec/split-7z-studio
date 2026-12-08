# Split 7z Studio

A small, friendly desktop app for **extracting and creating split 7-Zip archives**
(`name.7z.001`, `name.7z.002`, …) — the kind you get when a large download, such as a
video course, is cut into pieces.

It walks you through four clear steps, shows what is inside before you start, can **rescue
files from archives with missing or damaged parts**, and can **pack a folder into an
encrypted, split archive**. One Python file, runs on **Linux and Windows**.

![Checking a split archive before extracting](assets/extract-check.png)

## What it does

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

![Creating an encrypted, split archive](assets/create-options.png)

## Download (one-click apps — nothing to install)

Grab a ready-made app from the **[Releases](../../releases)** page. Python and 7-Zip are
packed inside, so there is nothing else to install.

- **Windows:** download `Split7zStudio-windows-x64.exe` and double-click it. The first time,
  Windows SmartScreen may warn about an unknown app (it is unsigned) — click
  **More info → Run anyway**.
- **Ubuntu / Debian (one-click install):** download `split7z-studio_*_amd64.deb`,
  double-click it to install (or `sudo apt install ./split7z-studio_*_amd64.deb`). It then
  appears in your app menu, with an icon, like any installed app. Remove it anytime with
  `sudo apt remove split7z-studio`.
- **Any Linux (portable, no install):** download `Split7zStudio-linux-x64`, then run it, or
  `chmod +x Split7zStudio-linux-x64 && ./Split7zStudio-linux-x64`
- **Android:** download `Split7zStudio-android.apk` and open it on your phone (you may need to
  allow installing from this source). Grant **All files access** when asked. Same features —
  extract, rescue and create — powered by real 7-Zip built into the app. See
  [`android/`](android/) for the Kotlin + Jetpack Compose source.

Prefer to run from source, or build it yourself? Read on.

## Requirements

- **Python 3.9 or newer**
- **PySide6** — `pip install PySide6-Essentials`
- **7-Zip**
  - Linux: `sudo apt install 7zip` (or `p7zip-full`)
  - Windows: install from <https://www.7-zip.org> (found automatically)

## Run from source (for developers)

**Most people don't need this** — just download a ready-made app from the
[Releases](../../releases) above; nothing is installed and 7-Zip is already inside. The steps
below are for running or editing the code yourself.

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

## How the rescue works

A split 7-Zip archive keeps its list of files in the **last** part. As long as that part is
present, Split 7z Studio can open the archive even when a middle part is missing: while
7-Zip runs, it puts a temporary empty stand-in where the missing part should be (it uses no
disk space and is removed afterwards). Every file that lies outside the missing part comes
out whole; files that lie inside it come out broken and are listed for you. If the **last**
part is the one missing, nothing can be extracted, and the app says so.

## A note on passwords

7-Zip encrypts with AES-256. If you forget the password there is **no way to recover it** —
not by this app or any other. Keep created passwords somewhere safe.

## Project layout

| Path | What it is |
|------|------------|
| `Split7zStudio.pyw` | The whole app — one file. |
| `requirements.txt` | Python dependency (PySide6). |
| `run.sh` / `run-windows.bat` | Run from source (sets up a venv first). |
| `build-linux.sh` | Build the one-file Linux app with PyInstaller. |
| `build-deb.sh`, `packaging/` | Package the Linux binary as a `.deb` installer. |
| `.github/workflows/build.yml` | CI that builds the Windows `.exe`, Linux binary and `.deb` and attaches them to a Release. |
| `assets/` | README screenshots. |

## Contributing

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

## License

MIT — see [LICENSE](LICENSE). You are free to use, copy, modify and distribute this
software, including for your own projects, as long as the copyright notice is kept.

