<p align="center">
  <img src="icon.png" alt="Kill la Kill The Game - IF" width="160" height="160">
</p>

<h1 align="center">Kill la Kill The Game - IF Android Port</h1>

<p align="center">
  <strong>Experimental Android port of <em>Kill la Kill The Game - IF</em> (title ID <code>0100A3F00C536000</code>, SDK 7.4.0, update 1.20 / v262144)</strong><br>
  Built with <a href="https://github.com/shirai91/nx2android">nx2android</a> — Nintendo Switch games running natively on Android
</p>

<p align="center">
  <img alt="Status" src="https://img.shields.io/badge/status-playing%20%7C%2060%20fps-brightgreen">
  <img alt="Platform" src="https://img.shields.io/badge/platform-Android%2010%2B-blue">
  <img alt="GPU" src="https://img.shields.io/badge/GPU-Adreno%20%7C%20Mali%20%7C%20Xclipse%20%7C%20PowerVR-orange">
  <img alt="License" src="https://img.shields.io/badge/license-MIT-lightgrey">
  <img alt="Repo" src="https://img.shields.io/badge/repo-public-brightgreen">
</p>

<p align="center">
  <a href="https://github.com/gabrielbskk/killlakill-android-port/releases/latest/download/KillLaKillTheGameIf-launcher.apk"><img alt="Download Launcher APK" src="https://img.shields.io/badge/download-Launcher%20APK%20v1.1-blue?style=for-the-badge"></a>
</p>

---

## 🎮 Status

| Component | Status | Notes |
|-----------|--------|-------|
| **Boot** | ✅ | Reaches the title screen / opening |
| **Rendering** | ✅ | 60 fps on Adreno 740 (SM-S911B) with Turnip |
| **Gameplay** | ✅ | Runs on the test device; full playthrough not exhaustively tested |
| **Audio** | ✅ | Works normally |
| **Input** | ✅ | Works normally (touch / gamepad overlay / keyboard bridge) |
| **Saves** | ✅ | Works normally |
| **Shaders** | ✅ | 72 shaders in the fixed data pack (63 from build + 9 captured on device); missing ones are captured on demand |
| **Launcher** | ✅ | Play, import data ZIP, import driver `.so`/ZIP, select system or custom driver |

The initial data pack shipped a 63-shader `shaders.dmsv` and black-screened
on device; the 9 missing shaders were captured, translated and merged (72
total). A full `porter port --jobs 1` from the complete dump produces the
101-shader bundle. Other untested areas: stock system Adreno driver, other
GPUs/drivers, other devices, and long thermal sessions.

**Launcher APK v1.1 (corrected):**
<https://github.com/gabrielbskk/killlakill-android-port/releases/latest/download/KillLaKillTheGameIf-launcher.apk>
— the shader fix lives in the data pack's `shaders.dmsv`, so re-import the
corrected data zip if you installed before the fix.

**Tested on:** Samsung Galaxy S23 (SM-S911B) — Snapdragon 8 Gen 2 / Adreno 740 / Android 16 (API 36) — with Mesa Turnip `v27.0.0-20261223-r5-8G2-OneUI` imported through the launcher. The stock system driver is selectable in the launcher and is the default option, but it was not verified with this game on the test device.

---

## 📁 Repository Structure

```
killlakill-android-port/
├── icon.png                          # App icon (same as the APK)
├── README.md                         # This file
├── .gitignore                        # Ignores APK, data pack, keys, build artifacts
├── 0100A3F00C536000/                 # Game profile (nx2android metadata)
│   ├── android.tsv                   # Android-specific settings
│   ├── game.tsv                      # Core game metadata
│   ├── shader_map.tsv                # Shader translation map
│   ├── shader_facts.tsv              # Shader facts
│   ├── shader_pairs.tsv              # Shader pairs
│   ├── bf_want.tsv                   # Buffer wants
│   ├── pso_manifest.tsv              # Pipeline manifest
│   └── shader_map.tsv.conflicts.tsv  # Map conflicts
├── launcher/
│   └── java/org/nx2a/                # Launcher front end (source)
│       ├── LauncherActivity.java     # Data import, driver picker, PLAY
│       ├── GameActivity.java         # NativeActivity + text entry bridge
│       └── GameKeyboard.java         # Android text input dialog for the guest
├── patches/
│   ├── nx2android-launcher.patch     # mkapk --launcher, DM_VK_DRIVER_DIR support
│   ├── nx2android-termux-build.patch # Building on Termux (arm64 host, proot Ubuntu)
│   └── stub_media.c                  # Missing libmedia symbols on Termux NDK
└── docs/
    ├── BUILD.md                      # Build instructions (game, data pack, launcher APK)
    └── STATUS.md                     # Detailed status, profile notes, debugging checklist
```

> **Nothing from the game is hosted here.** No NSP/XCI, no `prod.keys`, no extracted RomFS/shaders, no data pack. The repository tree carries only the nx2android profile metadata (TSVs), launcher/patcher sources and docs; the launcher APK is published as a GitHub Release asset (link above).

---

## 📋 Requirements

| | Minimum (estimated) | Tested |
|---|---|---|
| **Android** | 10 (API 29) | Android 16 (API 36) |
| **GPU** | Vulkan 1.1+ (system driver) / Vulkan 1.3 GPU for a custom driver | Adreno 740 with Turnip `v27.0.0-20261223-r5-8G2-OneUI` |
| **Storage** | ~7 GB for the extracted data pack | **~11 GB free while importing** (6.6 GB data pack + 3.9 GB `.zip`) |
| **RAM** | 8 GB **tested**; below 8 GB untested | 8 GB (S23) |
| **Access** | None for the launcher (it writes to its own external files folder) | adb or root only for `scripts/install.sh` |

> ⚠️ Only **one device** has been tested. RAM usage on smaller devices, other GPUs and other drivers are unverified.

### Prerequisites
- Your own legally dumped **Kill la Kill The Game - IF** (base game + update 1.20) + `prod.keys`
- Android 10+ (API 29+) with a Vulkan 1.1+ GPU

### Build
Follow [`docs/BUILD.md`](docs/BUILD.md) — builds the game APK + data pack, then the launcher APK from your dump.

### Install
Two ways:

**A. From the launcher UI (no root, no adb)**
1. Download the launcher APK — [KillLaKillTheGameIf-launcher.apk v1.1](https://github.com/gabrielbskk/killlakill-android-port/releases/latest/download/KillLaKillTheGameIf-launcher.apk) (or copy your own build) — to the phone and install it (allow install from unknown sources).
2. Copy `KillLaKillTheGameIf-game.zip` (the data pack zip) to the phone (e.g. `Download/`).
3. Open **Kill la Kill IF**, tap **IMPORT DATA (.zip)** and pick the zip.

**B. From a PC / root shell**
```bash
./scripts/install.sh out/KillLaKillTheGameIf-launcher.apk out/KillLaKillTheGameIf-data
```

### Play
1. Open the **Kill la Kill IF** app (launcher).
2. If the game data card says it is missing: **IMPORT DATA (.zip)** → select `KillLaKillTheGameIf-game.zip`.  
   The zip is extracted into the app's files folder (`/sdcard/Android/data/org.nx2a.t0100a3f00c536000/files/`); a single top-level folder inside the zip is stripped.
3. (Optional) **IMPORT DRIVER (.so)** → select a driver `.so` (ARM64 ELF) or a driver ZIP containing one (for example a Mesa Turnip pack). Imported drivers are stored in the app's private files folder and appear in the driver list. **Long-press a driver to delete it.**
4. Pick the driver: **System driver (default)** or an imported custom driver. The choice is written to `env.txt` (`DM_VK_DRIVER` / `DM_VK_DRIVER_DIR`).
5. Tap **PLAY**.

Launcher layout: a **GAME DATA** card (checks `RomFS/`, `romfs.lst`, `shaders.dmsv`, `nx2a-data.json`, `env.txt`), a **VULKAN DRIVER** card (system driver + imported drivers, import button), the big **PLAY** button, and a footer showing the game files and drivers folders.

---

## 🎯 GPU Compatibility

| GPU | Driver | Status |
|-----|--------|--------|
| **Adreno 740** (SM-S911B) | Turnip `v27.0.0-20261223-r5-8G2-OneUI` imported via launcher | ✅ Tested — plays normally, 60 fps |
| **Other Adreno** | System driver / Turnip | ⚠️ Untested |
| **Mali** | System driver / PanVK | ⚠️ Untested |
| **Xclipse** | System driver / RADV-Xclipse | ⚠️ Untested |
| **PowerVR** | System driver | ⚠️ Untested |

> **Default = System driver.** A custom driver is loaded through `libadrenotools` and must expose a **Vulkan 1.3 GPU**; otherwise the host logs `[RED]` and falls back to the system driver.

---

## 📚 Documentation

- [`docs/BUILD.md`](docs/BUILD.md) — Step-by-step build from dump to data pack + launcher APK, including the Termux notes
- [`docs/STATUS.md`](docs/STATUS.md) — Current status, profile notes, launcher notes, debugging checklist

---

## ⚖️ Legal

The repository tree contains **only metadata and source text** (TSV profiles, launcher Java sources, patches, docs) generated/used by nx2android tooling; the launcher APK is distributed separately under Releases.  
**No game assets, game code, or keys are distributed here.** You must own a legal copy of Kill la Kill The Game - IF and dump it yourself.

---

## 🤝 Credits

- [nx2android](https://github.com/shirai91/nx2android) — The porting framework
- [Ryujinx](https://github.com/Ryujinx/Ryujinx) — Shader translation / NVN implementation
- [Mesa / Turnip](https://gitlab.freedesktop.org/mesa/mesa) — Open-source Adreno Vulkan driver
- [libadrenotools](https://github.com/bylaws/libadrenotools) — Loading a custom Vulkan driver on Android (bundled by nx2android)
- [Fusion Pixel Font](https://github.com/TakWolf/fusion-pixel-font) — Overlay font (SIL OFL 1.1; with Ark Pixel, Cubic 11 and Galmuri license files in the launcher APK assets)
- A+ Games / Arc System Works — Kill la Kill The Game - IF

---

<p align="center">
  <em>Made with 💜 for the homebrew community</em>
</p>
