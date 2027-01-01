# Building the port

This repository only holds the game **profile** (`0100A3F00C536000/`), the
launcher Java sources and the nx2android patches. The APK and data pack are
built locally from your own legally dumped game.

The build produces two things:

1. the **game APK + data pack** from `porter port` (`KillLaKillTheGameIf.apk`,
   `KillLaKillTheGameIf-data/`), and
2. the **launcher APK** (`KillLaKillTheGameIf-launcher.apk`) built with
   `mkapk.py` from the host library, the launcher dex and the `--asset` /
   `--extra-so` files — this is the APK you actually install for normal play
   (opening the app shows the launcher with data/driver import and PLAY).

> The patched launcher path (`LauncherActivity` + `DM_VK_DRIVER_DIR`) is what
> the tested build used. Upstream nx2android at the time of writing builds a
> plain `NativeActivity` APK; the `patches/nx2android-launcher.patch` adds
> `--launcher` to `mkapk.py` and the `DM_VK_DRIVER_DIR` env var to
> `gfx_vk_core.c`.

## Requirements

- Your own **Kill la Kill The Game - IF** dump (title ID `0100A3F00C536000`):
  the base game NSP/XCI **and** the 1.20 update (v262144), in one folder or
  passed as the dump file, plus a `prod.keys` file from your own console
- [nx2android](https://github.com/shirai91/nx2android) source tree
- Python 3.10+
- Android NDK **r27c** (`27.2.12479018`)
- .NET SDK **10** (for `nx_extract` and the shader translator `dmsh_xlate`)
- ~20 GB free disk space for the build (extraction + data pack + work files)
- JDK 17+ (`javac`) and Android build-tools (`d8`), plus an `android.jar`
  (API 36 platform) for the launcher dex
- For installing on the device: Android 10+ (API 29+), a Vulkan 1.1+ GPU
  (Adreno with Turnip tested; see the GPU table in the README) and either the
  launcher UI alone, or `adb` / root for `scripts/install.sh`

On-device building (Termux) works but needs an Ubuntu proot with
`qemu-user-x86_64` because Google's Android build tools and the JDK are
x86_64 (see [Building on Termux](#building-on-termux)).

## 1. Get nx2android

```bash
git clone https://github.com/shirai91/nx2android
cd nx2android
pip install lz4 pillow pycryptodome fonttools capstone zstd
```

## 2. Apply the patches

```bash
git apply /path/to/killlakill-android-port/patches/nx2android-launcher.patch
```

On Termux (arm64 Linux, native host build) also apply the build patch and
drop the libmedia stub into place:

```bash
git apply /path/to/killlakill-android-port/patches/nx2android-termux-build.patch
cp /path/to/killlakill-android-port/patches/stub_media.c nxnative/dm/android/compat/stub_media.c
```

See [Building on Termux](#building-on-termux) before applying the second
patch — it contains paths specific to the machine it was made on.

## 3. Drop the profile in

The profile in this repo is a **provisional/experimental** profile guessed
from a dump survey (there is no upstream profile for Kill la Kill The Game - IF
yet). Copy it into the nx2android games tree:

```bash
mkdir -p nxnative/dm/games/0100A3F00C536000
cp /path/to/killlakill-android-port/0100A3F00C536000/*.tsv nxnative/dm/games/0100A3F00C536000/
```

## 4. Configure toolchains

```bash
python3 -m porter config keys /path/to/prod.keys
python3 -m porter config ndk /path/to/android-ndk-r27c
# optional: python3 -m porter tools --download
```

## 5. Build the game APK and data pack

Put the base game and the update NSP in one folder (or pass a single merged
dump file), then:

```bash
python3 -m porter port --experimental "/path/to/KillLaKillTheGameIf-dump" --out ./out --jobs 1
```

- The positional argument is the game's folder, **or** one dump file (base
  NSP/XCI; updates and DLC beside it or merged into it are picked up). By
  default the newest version in the folder is packed; `-p v<N>` selects one.
- **Use `--jobs 1`.** With this game the parallel shader translation did not
  produce a complete bundle (38 of 101 shaders failed); the single-job run
  translated all 101 (60 pixel, 41 vertex). The resulting `shaders.dmsv` is
  245,472 bytes.

> **Note on the fixed data pack:** an earlier packaged data zip contained a
> 63-shader `shaders.dmsv` (141,646 bytes) and black-screened because the
> host skipped draws for programs missing from the bundle. The working
> bundle has **72 shaders** (157,783 bytes, sha256
> `d2ed9cd59923f209deb5817d9e1806ad2a14744e3c7ac8a618724206daedb8a7`):
> the 63 original shaders plus 9 captured on device
> (`captured_shaders/*.bin`), translated with `shader_vk.py` and merged into
> the bundle. If the log reports `... is not in the bundle: saved to
> captured_shaders`, translate and merge those captures the same way. A full
> `porter port --jobs 1` from the complete dump still gives the 101-shader
> bundle.

Outputs:

- `out/KillLaKillTheGameIf.apk` — plain game APK (NativeActivity)
- `out/KillLaKillTheGameIf-data/` — data pack (`RomFS/`, `shaders.dmsv`,
  `env.txt`, `mods/`, `nx2a-data.json`, `romfs.lst`, …)

The data pack's `nx2a-data.json` carries `profile_h`, a hash of the profile
header that must match the profile the host was built with. The header
embeds the path of `game.tsv` in the checkout, so `profile_h` is tied to the
build folder. If you edit any `.tsv`, rebuild **both** the APK/host and the
data pack.

Build the data-pack zip the launcher imports:

```bash
cd out
zip -r ../KillLaKillTheGameIf-game.zip KillLaKillTheGameIf-data
```

The launcher strips a single top-level folder inside the zip, so the zip can
be packed from `out/` as above or from inside the data folder.

## 6. Build the launcher APK

The launcher APK is built from:

- `libdmhost.so` **plus** the adrenotools libraries (`libadrenotools.so`,
  `libhook_impl.so`, `libmain_hook.so`, `libfile_redirect_hook.so`,
  `libgsl_alloc_hook.so`) — the host is built with `--adrenotools` so a
  driver imported by the launcher can be loaded through adrenotools
- `classes.dex` compiled from `launcher/java/org/nx2a/` (the three Java files
  in this repo)
- the overlay theme (`themes/ergo`) and the Fusion Pixel font + license files
- the icon (`icon.png`, `icon_fg.png`, `icon_bg.png`)

### 6.1 Host libraries

```bash
python3 nxnative/dm/android/build.py --game 0100A3F00C536000 \
  --ndk /path/to/android-ndk-r27c --out ./host --lib --release --adrenotools
```

This produces in `./host`: `libdmhost.so`, `libadrenotools.so`,
`libhook_impl.so`, `libmain_hook.so`, `libfile_redirect_hook.so`,
`libgsl_alloc_hook.so`. (The `porter port` run in step 5 already builds this
host in its work folder; running `build.py` directly makes a clean folder to
pack from.)

Check the host's needed libraries:

```bash
readelf -d host/libdmhost.so | grep NEEDED
```

It must **not** list `libvulkan.so.1`: the host loads Vulkan at runtime with
`dlopen("libvulkan.so")`. If a Termux build lists `libz.so.1`, see
[Building on Termux](#building-on-termux).

### 6.2 Launcher dex

```bash
AJ=/path/to/android.jar        # e.g. $ANDROID_HOME/platforms/android-36/android.jar
mkdir -p launcher-build/cls2 launcher-build/dex2
javac -source 8 -target 8 -classpath "$AJ" -Xlint:-options -encoding UTF-8 \
  -d launcher-build/cls2 \
  launcher/java/org/nx2a/LauncherActivity.java \
  launcher/java/org/nx2a/GameActivity.java \
  launcher/java/org/nx2a/GameKeyboard.java
d8 --lib "$AJ" --min-api 29 --output launcher-build/dex2 \
  launcher-build/cls2/org/nx2a/*.class
```

`launcher-build/dex2/classes.dex` is the dex passed to `mkapk.py`.

### 6.3 Icon

`icon.png` in this repo is the 256×256 app icon. The adaptive-icon layers
are derived from the same art the way nx2android's `porter/pipeline.py`
`icon()` does it (crop to the center square first):

```python
from PIL import Image, ImageFilter
art = Image.open("source.png").convert("RGB")
side = min(art.size); left = (art.width - side) // 2; top = (art.height - side) // 2
art = art.crop((left, top, left + side, top + side))
art.resize((256, 256), Image.LANCZOS).save("icon.png")
art.resize((432, 432), Image.LANCZOS).filter(ImageFilter.GaussianBlur(24)).save("icon_bg.png")
fg = Image.new("RGBA", (432, 432))
fg.paste(art.resize((288, 288), Image.LANCZOS), (72, 72))
fg.save("icon_fg.png")
```

(The same three files are written into the build's `android/` folder by
`porter port`.)

### 6.4 Pack and sign the launcher APK

Run from the nx2android root (the `--asset` source paths are relative to it):

```bash
NX=nxnative/dm/android
LIB=./host
python3 $NX/apk/mkapk.py $LIB/libdmhost.so ./KillLaKillTheGameIf-launcher.apk \
  ~/.config/nx2android/signing-key.json \
  --package org.nx2a.t0100a3f00c536000 \
  --label "Kill la Kill IF" \
  --lib dmhost --landscape \
  --icon ./icon.png --icon-fg ./icon_fg.png --icon-bg ./icon_bg.png \
  --dex ./launcher-build/dex2/classes.dex \
  --launcher org.nx2a.LauncherActivity \
  --activity org.nx2a.GameActivity \
  --asset overlay/theme.tsv=$NX/themes/ergo/theme.tsv \
  --asset overlay/tablet.png=$NX/themes/ergo/tablet.png \
  --asset overlay/phone.png=$NX/themes/ergo/phone.png \
  --asset font/ui.bin=nxnative/dm/third_party/fusion-pixel-font/fusion-pixel-12px-proportional-zh_tw.nxpf \
  --asset font/OFL.txt=nxnative/dm/third_party/fusion-pixel-font/OFL.txt \
  --asset font/LICENSES/ark-pixel/OFL.txt=nxnative/dm/third_party/fusion-pixel-font/LICENSES/ark-pixel/OFL.txt \
  --asset font/LICENSES/cubic-11/OFL.txt=nxnative/dm/third_party/fusion-pixel-font/LICENSES/cubic-11/OFL.txt \
  --asset font/LICENSES/galmuri/LICENSE.txt=nxnative/dm/third_party/fusion-pixel-font/LICENSES/galmuri/LICENSE.txt \
  --extra-so $LIB/libadrenotools.so \
  --extra-so $LIB/libhook_impl.so \
  --extra-so $LIB/libmain_hook.so \
  --extra-so $LIB/libfile_redirect_hook.so \
  --extra-so $LIB/libgsl_alloc_hook.so \
  --game-mode-performance --wake-lock --release \
  --version-code 7 --version-name "1.0"
```

Notes:

- The signing key file (`~/.config/nx2android/signing-key.json`) is created on
  first use if missing; keep the same file so later builds install over the
  old APK.
- The tested build is `versionCode` 7 (`versionName` 1.0), package
  `org.nx2a.t0100a3f00c536000` (same package nx2android derives from the
  title ID, so the launcher replaces a plain game APK of the same package).
- `--launcher org.nx2a.LauncherActivity` gives the launcher activity the
  MAIN/LAUNCHER intent filter; the game activity
  (`org.nx2a.GameActivity`) is not exported and is started by the launcher.
- `--extra-so` packs the adrenotools libraries beside `libdmhost.so`; they
  are what load an imported custom driver (`DM_VK_DRIVER` /
  `DM_VK_DRIVER_DIR`).

## 7. Install and play

Easiest: copy the launcher APK and the data-pack zip to the device, install
the APK, open it and use **IMPORT DATA (.zip)** / **PLAY** (see the README).

Or over adb / root:

```bash
./scripts/install.sh out/KillLaKillTheGameIf-launcher.apk out/KillLaKillTheGameIf-data
```

## Building on Termux

The port was built on an arm64 Android device (Termux) with native clang and
proot-distro Ubuntu for the x86_64 tools. `patches/nx2android-termux-build.patch`
contains the exact diffs used:

- `build.py`: accept `sys.platform == 'android'`; use Termux's native `clang`
  / `clang++` and `llvm-strip`; add the NDK x86_64 sysroot include/lib paths
  (`-L` and `-rpath-link`) so the NDK's `libvulkan.so` stub is found; link
  **without `-lvulkan`** (the host `dlopen`s `libvulkan.so` at runtime); add
  `android/compat/stub_media.c` (from `patches/stub_media.c`) for
  `AMEDIAFORMAT_KEY_*` / `aligned_alloc` symbols missing from Termux's
  libmedia; strip the adrenotools libs on release; a `glslc` path for an
  arm64 shaderc build.
- `build_ipa_from_nsp.py`: run `nx_extract`, `dotnet` and `dmsh_xlate` inside
  `proot-distro login ubuntu -- bash -c '...'`; cache `nx_extract` under the
  user config dir.
- `pipeline.py`: run `build.py` for the host inside proot Ubuntu with
  `DM_GAMES_DIR` / `DM_GAMES_FIRST` exported.
- `toolchain.py`: accept a cached `dmsh_xlate.dll` without a .NET SDK.
- `datapack.py`: tolerate `os.link` failures (`AttributeError` on Android).

Before using the patch:

- **`glslc` path**: the patch hard-codes
  `/data/data/com.termux/files/home/shaderc_install/bin/glslc`. Build (or
  install) an arm64 `glslc` from shaderc and edit that line in
  `nxnative/dm/android/build.py` to match your path.
- **proot Ubuntu**: `proot-distro login ubuntu` must see the same Termux
  prefix and Python path (it runs the same `python3` from the nx2android
  checkout), with `qemu-user-x86_64` available if your distro image is
  x86_64.
- **`libz.so.1`**: if `readelf -d host/libdmhost.so | grep NEEDED` shows
  `libz.so.1`, the host will not load on Android (bionic has `libz.so`).
  Rewrite that `DT_NEEDED` entry to `libz.so` in the built
  `libdmhost.so` (this was done manually for the tested build and is not
  automated by the patch), then re-check with `readelf -d`.

These patches are a reference for reproducing the tested build; on a normal
x86_64 Linux/Windows host only `patches/nx2android-launcher.patch` is needed.

## Notes

- Package name: `org.nx2a.t0100a3f00c536000`
- Activities: `org.nx2a.LauncherActivity` (exported, MAIN/LAUNCHER),
  `org.nx2a.GameActivity` (not exported, `NativeActivity` subclass with the
  keyboard bridge)
- `profile_h` in the data pack must match the profile the APK was built with;
  rebuild both after editing any `.tsv`.
- The shader bundle `shaders.dmsv` is produced by `porter port` (step 5); the
  launcher only chooses the driver and starts the game activity.
