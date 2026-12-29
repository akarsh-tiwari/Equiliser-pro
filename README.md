<div align="center">

<img src="docs/assets/logo.png" alt="Equiliser Pro Logo" width="128" />

# Equiliser Pro

**Cross-Platform Studio Audio DSP & Adaptive AI Equalizer for Android, macOS, Windows & Safari**

[![Latest Release](https://img.shields.io/github/v/release/akarsh-tiwari/Equiliser-pro?style=flat-square&logo=github&color=FF7A2F)](https://github.com/akarsh-tiwari/Equiliser-pro/releases/latest)
[![Release Workflow](https://img.shields.io/github/actions/workflow/status/akarsh-tiwari/Equiliser-pro/release.yml?branch=main&style=flat-square&label=Release)](https://github.com/akarsh-tiwari/Equiliser-pro/actions/workflows/release.yml)
[![CI Status](https://img.shields.io/github/actions/workflow/status/akarsh-tiwari/Equiliser-pro/ci.yml?branch=main&style=flat-square&label=CI)](.github/workflows/ci.yml)
[![Platforms](https://img.shields.io/badge/platforms-Android%20%7C%20macOS%20%7C%20Windows%20%7C%20Safari-14B8A6?style=flat-square)](https://github.com/akarsh-tiwari/Equiliser-pro/releases/latest)
[![Core DSP](https://img.shields.io/badge/Core%20DSP-C%2B%2B20%20SIMD-00599C?style=flat-square&logo=cplusplus&logoColor=white)](core-dsp/)
[![License](https://img.shields.io/badge/license-Commercial-334155?style=flat-square)](PRIVACY_POLICY.md)

[Downloads](#-quick-downloads-v106) •
[Features](#-core-features-4-tab-studio-overview) •
[Showcase](#-feature-showcase) •
[Installation](#-installation--permissions-guide) •
[Architecture](#-architecture--tech-stack) •
[Build from Source](#-building-from-source--contributing)

</div>

---

## 📦 Quick Downloads (`v1.1.0`)

All release artifacts are built and published via GitHub Actions with SHA-256 checksums (`SHA256SUMS.txt`).

| Platform | Package | Target / Compatibility | Download |
|---|---|---|---|
| **Android** | `Equiliser-Pro-v1.1.0-release.apk` | Android 9+ (phones, foldables, tablets) | [Latest Release](https://github.com/akarsh-tiwari/Equiliser-pro/releases/latest) |
| **macOS** | `Equiliser-Pro-v1.1.0-macOS.dmg` | macOS 14.2+ (Apple Silicon / M1–M4 ready) | [Latest Release](https://github.com/akarsh-tiwari/Equiliser-pro/releases/latest) |
| **Windows** | `Equiliser-Setup-v1.1.0.exe` / `Equiliser.exe` / `Equiliser-v1.1.0.msi` | Windows 10 / 11 (x64) | [Latest Release](https://github.com/akarsh-tiwari/Equiliser-pro/releases/latest) |
| **Safari Extension** | `Equiliser-Pro-v1.1.0-Safari-Extension.zip` | Safari 17+ (Web Extension MV3 + Web Studio) | [Latest Release](https://github.com/akarsh-tiwari/Equiliser-pro/releases/latest) |

> **SHA-256 Verification:** Download `SHA256SUMS.txt` alongside your installer from the [latest release](https://github.com/akarsh-tiwari/Equiliser-pro/releases/latest) and verify integrity locally before installing:
> ```bash
> sha256sum -c SHA256SUMS.txt --ignore-missing
> ```

---

## 🎛️ Core Features (4-Tab Studio Overview)

### 1. EQ & Studio Mastering
- **10-band Graphic EQ + 16-band Parametric EQ** with selectable Linear / Minimum Phase filtering.
- **Dynamic EQ & Mid/Side EQ** for surgical resonance control and independent stereo imaging.
- **FIR Convolver, Sub-Harmonic Bass Synthesis & Multiband Compressor** with unity-gain RMS staging so audio never drops in loudness when DSP is enabled.
- **ITU-R BS.1770 LUFS Metering & True-Peak Limiter** (`-0.5 dBFS` soft-limiter safety ceiling).
- **A/B/C/D Instant Snapshots** and full **Undo/Redo** history for effortless critical listening.

### 2. Adaptive AI & Auto-Pilot
- **LiteRT v2.0 Offline Neural Engine** (`equiliser_audio_ai_v200.tflite` on Android; JS/Swift heuristic engines on desktop/web) predicting live acoustic properties and applying click-free, slew-rate-limited EQ + dynamics deltas.
- **Zero-Feel Continuous Calibration** with stability gating to prevent jarring preset hops between tracks.
- **Isolated Manual Presets (`.eqpro`)**, editable **`hearing_profile.json`**, and **`ai_rules.json`** so manual tuning never collides with Auto-Pilot learning.
- **AI Sound Prompt**, **Reference Match EQ** (LTAS spectral matching), and **HD Call Clarity** with automatic music preset restoration when calls end.

### 3. Headphones & Calibration
- **500+ AutoEq Headphone Profiles** with searchable catalog and **Bluetooth Auto-Preset** switching on connect/disconnect.
- **Target Curve Morphing**, **60-second L/R Ear Audiogram** wizard, and strictly opt-in **Mic Acoustic Calibration** sweeps.
- **Head-Tracked Spatial Audio & BS2B Crossfeed** for fatigue-free long listening sessions.
- **BT Codec & USB-C DAC Detection** with hardware route diagnostics and multi-device conflict awareness.

### 4. Visuals & Daily Modes
- **Self-Healing Live Visualizer** animating strictly on real audible PCM with true zero-battery idle suspension when silent.
- **Edge Glow Lighting** with studio presets:
  - **Studio Pulse** — Beat-reactive dual vertical rim light along the left and right edges that pulses with low-end bass energy and smoothly decays on pause.
  - **Obsidian Halo** — Ultra-clean, thin slate-to-cyan perimeter glow that breathes gently with overall track loudness for late-night listening.
- **Studio Obsidian Theme** — Flagship mastering-console palette (`#0B0D11` charcoal base, `#141820` cards, `#1E2430` borders, `#FF7A2F` amber-orange accent, `#14B8A6` teal meters & curves) alongside all existing themes.
- **Gaming Mode** (Footstep Boost / Gunshot Limiter), **Car / Metro / Bike** adaptive modes, **M4 Mac Zero-Battery Silence Gate**, **LAN Studio Remote**, **QR `.eqpro` Preset Sharing**, and battery-friendly **GitHub Release Update Notifications**.

---

## 📸 Feature Showcase

| Android EQ & Call Clarity | Live Visualizer Modes | Edge Glow Customizer | macOS Menu Bar Popover |
|---|---|---|---|
| ![Android EQ & Call Clarity](docs/assets/preview-android-eq-call.png) | ![Live Visualizer Modes](docs/assets/preview-visualizer-modes.png) | ![Edge Glow Customizer](docs/assets/preview-edge-customizer.png) | ![macOS Menu Bar Popover](docs/assets/preview-macos-menubar.png) |

---

## 🛠️ Installation & Permissions Guide

<details>
<summary><b>🤖 Android (9+)</b></summary>

1. Install the APK from the [latest release](https://github.com/akarsh-tiwari/Equiliser-pro/releases/latest) and allow installation from your browser or file manager.
2. **Permissions:**
   - **Notifications & Foreground Service (`mediaPlayback|mediaProjection`):** Keeps DSP processing alive in the background and during calls with quick status controls. Android 15/16 microphone access runs **only while foregrounded** during explicit opt-in calibration sweeps (no passive microphone FGS).
   - **Audio / Visualizer Access (`RECORD_AUDIO`):** Required by Android's `Visualizer` API to read real-time playback FFT energy for live meters, Edge Glow, and strictly opt-in calibration sweeps. Zero audio is saved.
   - **Display Over Other Apps *(Optional)*:** Needed only if you enable **Outside-App Edge Glow** or the Floating Mini Pill; keeping it off runs zero-notification In-App glow.
   - **Bluetooth / Phone State / Usage Access *(Optional)*:** Enables automatic AutoEq switching, HD Call Clarity, and Per-App EQ rules.
   - **External Automation (Tasker/Broadcasts) *(Opt-In, OFF by default)*:** Disabled unless you explicitly enable `externalAutomationEnabled` in settings.

</details>

<details>
<summary><b>🍎 macOS (14.2+ Apple Silicon / M1–M4)</b></summary>

1. Open the `.dmg` and drag **Equiliser DSP.app** into `/Applications`.
2. **Gatekeeper (first launch on ad-hoc builds):** Right-click **Equiliser DSP.app** → **Open** → **Open**, or run:
   ```bash
   xattr -cr "/Applications/Equiliser DSP.app"
   ```
3. **System Audio Permission:** Launch the app, click **Start System DSP**, and approve **Screen & System Audio Recording** in *System Settings → Privacy & Security*.
4. **Menu Bar & Login Item:** Enable **Keep Alive in Menu Bar** and **Launch at Login** in settings so the DSP agent stays running with near-zero idle power (silence gate suspends to `0.0%` CPU).

</details>

<details>
<summary><b>🪟 Windows (10 / 11 x64)</b></summary>

1. Run `Equiliser-Setup-v1.1.0.exe`, `Equiliser-v1.1.0.msi`, or the portable `Equiliser.exe`.
2. Equiliser uses the native **WASAPI loopback** engine (captures the shared Windows **endpoint output mix**, not per-app PCM interception) with a persistent System Tray controller, per-app session volume controls, and executable-triggered preset switching.
3. Optional `EquiliserProAPO.dll` uses cross-session `Global\EquiliserProApoShmV1` shared memory (with `Local\` fallback when non-elevated). `register_apo.ps1` registers the COM class; binding it to an endpoint's `FxProperties` requires a signed APO driver/INF package.

</details>

<details>
<summary><b>🧭 Safari (17+)</b></summary>

1. Unzip `Equiliser-Pro-v1.1.0-Safari-Extension.zip`.
2. Open **Safari → Settings → Advanced** and enable **Show features for web developers**.
4. **Runtime Note:** No precompiled `.wasm` binary is currently bundled in the Safari release zip; the extension runs the verified local JavaScript / Web Audio DSP fallback engine (`dsp_core.mjs`).

</details>

---

## 🏗️ Architecture & Tech Stack

```mermaid
flowchart TB
    Core["core-dsp (C++20 SIMD)<br/>PEQ • M/S • DynEQ • Convolver • LTAS • Limiter"]

    Core -.->|JNI Source (NDK build) + AudioFX| Android["Android (app/)<br/>Kotlin • Jetpack Compose • LiteRT v2"]
    Core -->|CoreAudio Tap + vDSP + optional dylib| macOS["macOS (macos/)<br/>Swift 6 • SwiftUI • HAL • AUv3"]
    Core -->|WASAPI Loopback Addon + APO| Windows["Windows (windows/)<br/>Electron • C++20 • MSI/NSIS"]
    Core -.->|JS/WebAudio Fallback (no .wasm bundled)| Safari["Safari (safari/)<br/>Web Extension MV3 • Web Audio API"]
```

```
Equiliser-pro/
├── core-dsp/       # Shared C++20 SIMD DSP engine (PEQ, M/S, DynEQ, Convolver, LTAS, Limiter)
├── app/            # Android — Kotlin, Jetpack Compose, Material 3, Android AudioFX (+ C++20 JNI source), LiteRT v2
├── macos/          # macOS   — Swift 6, SwiftUI, CoreAudio Process Tap, Accelerate vDSP, AUv3 source, HAL source
├── windows/        # Windows — Electron (npm), native C++20 WASAPI loopback addon, optional APO, auto-updater
├── safari/         # Safari  — Web Extension MV3, Web Audio API JS fallback (feature-flagged WASM bridge)
├── scripts/        # Version SSOT sync & cross-platform verification suite
└── .github/        # GitHub Actions CI & tagged release workflows with SHA-256 verification
```

> **Binary & Packaging Status (Honest Disclosure):**
> - **Android:** Active DSP uses Android AudioFX; `libequiliser_core_jni.so` C++20 source is included in `app/src/main/cpp/` and is not prebuilt under `app/src/main/jniLibs/`.
> - **macOS:** `install_m4_mac.sh` bundles `libequiliser_core.dylib` into `Contents/Frameworks/` when built (with `AccelerateDspKernel` fallback). Standalone signed AUv3 `.appex` packaging requires an Xcode App Extension target + signing profile, and live HAL driver parameter sync from the GUI requires an XPC/Mach IPC helper + Developer ID System Extension signing.
> - **Windows:** WASAPI loopback processes the shared endpoint mix (not per-app PCM interception).
> - **Safari:** No compiled `.wasm` binary is bundled in the release archive; `core_dsp_wasm_bridge.mjs` defaults to JS/WebAudio fallback mode (`DEFAULT_USE_CORE_DSP_WASM = false`).

---

## 🔧 Building from Source & Contributing

### Prerequisites
- **Common:** `python3` (3.12+), `cmake` & C++20 compiler, `node` (22+)
- **Android:** JDK 17+, Android SDK / NDK
- **macOS:** Xcode 15+ (macOS 14.2+)
- **Windows:** Visual Studio Build Tools (MSVC C++20), Node.js 22+

### Version Sync & Verification

The root **`VERSION`** file is the **single source of truth** across all four platforms, manifests, build scripts, and docs.

```bash
# 1. Sync version from root VERSION across Android, macOS, Windows, Safari & docs
python3 scripts/sync_version.py

# 2. Verify security, docs, core-dsp parity, and platform test suites
python3 scripts/verify_all.py

# 3. Platform-specific builds & tests
./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon   # Android
python3 macos/scripts/verify_macos_sources.py                     # macOS source check
cd windows && npm test && npm run build:prod                      # Windows
cd safari && node --test && node scripts/build_safari.mjs         # Safari
```

### Contribution Guidelines
- Do not hardcode credentials, API keys, or signing fallbacks—CI/release signing uses environment secrets (`SIGNING_KEYSTORE_BASE64` / `SIGNING_KEYSTORE_PATH`, `SIGNING_KEYSTORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`, with legacy `KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` compatibility in `app/build.gradle.kts`).
- Run `python3 scripts/verify_all.py` and keep `scripts/sync_version.py --check` green before opening a pull request.

---

## 🔒 Privacy & Security Summary

- **Local / RAM-Only Processing:** Real-time DSP, spectrum visualization, and ambient noise estimation run strictly locally in RAM. Zero audio files are recorded, saved, or transmitted.
- **Opt-In Microphone Calibration:** Microphone input is strictly user-initiated for brief acoustic calibration sweeps and never runs passively in the background.
- **Optional Encrypted Cloud Sync & Signed Releases:** Cloud preset sync is opt-in and AES-256-GCM encrypted (metadata-AAD binding is planned for a coordinated cross-platform **v3 envelope**); GitHub Releases include `SHA256SUMS.txt` integrity manifests and zero embedded telemetry or ad SDKs.

Read the full disclosure in [PRIVACY_POLICY.md](PRIVACY_POLICY.md).
