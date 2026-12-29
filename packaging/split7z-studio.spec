# How PyInstaller packs the app with 7-Zip and the licences, on Linux and Windows:
#     packaging/get-7zip.sh linux ; pyinstaller --noconfirm --clean packaging/split7z-studio.spec
# This gives the app in one file (dist/Split7zStudio-linux-x64 or Split7zStudio-windows-x64.exe)
# and on Linux also the folder dist/split7z-studio for the .deb, which has nothing to unpack at start.
import os
import re
from pathlib import Path

root = Path(SPECPATH).parent
windows = os.name == "nt"

# Parts of Qt for networks, other picture formats and devices without a desktop: not used here.
UNUSED = re.compile(r"translations/|Qt6?Network|EglF[Ss]|opengl32sw"
                    r"|/plugins/(tls|networkinformation|generic|egldeviceintegrations)/"
                    r"|/plugins/platforms/libq(eglfs|linuxfb|minimalegl|vkkhrdisplay|vnc)"
                    r"|/plugins/imageformats/(lib)?q(gif|icns|ico|jpeg|tga|tiff|wbmp|webp)")
# Of the Linux that builds this, only what a desktop may lack goes into the app. Everything else must
# come from the user's system: its file dialog and drivers don't work with older copies of GLib & Co.
# (Expat is an exception: Ubuntu's Python needs a function that the Expat of Debian 12 doesn't have.)
OURS = re.compile(r"lib(python|xcb-|xkbcommon|crypto|expat)")


def wanted(entry):
    name, source = entry[0].replace("\\", "/"), str(entry[1])
    of_the_system = source.startswith(("/lib/", "/lib64/", "/usr/lib/", "/usr/lib64/"))
    library = re.match(r"lib.*\.so", name.rsplit("/", 1)[-1])
    return not UNUSED.search(name) and not (of_the_system and library
                                            and not OURS.match(name.rsplit("/", 1)[-1]))


a = Analysis(
    [str(root / "Split7zStudio.pyw")],
    binaries=[(str(root / ("7za.exe" if windows else "7zz")), ".")],
    datas=[(str(root / "app_icon.png"), "."), (str(root / "LICENSE"), "licenses"),
           (str(root / "packaging/licenses/*.txt"), "licenses"),
           (str(root / "android/app/src/main/assets/licenses/*.txt"), "licenses")],
    # tkinter only tells that Qt is missing; the others would need more libraries of the system
    excludes=["tkinter"] + ([] if windows else ["bz2", "lzma", "ctypes", "_decimal", "readline"]),
)
a.binaries = [e for e in a.binaries if wanted(e)]
a.datas = [e for e in a.datas if wanted(e)]
pyz = PYZ(a.pure)
look = dict(icon=str(root / "packaging/app.ico") if windows else None, console=not windows, upx=False)

EXE(pyz, a.scripts, a.binaries, a.datas, **look,
    name="Split7zStudio-windows-x64" if windows else "Split7zStudio-linux-x64")
if not windows:
    COLLECT(EXE(pyz, a.scripts, exclude_binaries=True, name="split7z-studio", **look),
            a.binaries, a.datas, name="split7z-studio", upx=False)
