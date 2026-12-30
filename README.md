<div align="center">

<img src="docs/assets/logo.png" alt="Equiliser Pro" width="112" />

# Equiliser Pro

**Studio audio DSP, adaptive EQ, and calibration for Android, macOS, Windows, and Safari.**

[![Release](https://img.shields.io/github/v/release/akarsh-tiwari/Equiliser-pro?style=flat-square&logo=github&color=FF7A2F)](https://github.com/akarsh-tiwari/Equiliser-pro/releases/latest)
[![CI](https://img.shields.io/github/actions/workflow/status/akarsh-tiwari/Equiliser-pro/ci.yml?branch=main&style=flat-square&label=CI)](.github/workflows/ci.yml)
[![Release Build](https://img.shields.io/github/actions/workflow/status/akarsh-tiwari/Equiliser-pro/release.yml?branch=main&style=flat-square&label=Release)](.github/workflows/release.yml)
[![Platforms](https://img.shields.io/badge/Android%20%7C%20macOS%20%7C%20Windows%20%7C%20Safari-14B8A6?style=flat-square)](https://github.com/akarsh-tiwari/Equiliser-pro/releases/latest)
[![Core DSP](https://img.shields.io/badge/core--dsp-C%2B%2B20%20SIMD-00599C?style=flat-square&logo=cplusplus&logoColor=white)](core-dsp/)
[![License](https://img.shields.io/badge/license-Commercial-334155?style=flat-square)](PRIVACY_POLICY.md)

[Downloads](#downloads) · [What's New](#whats-new-in-v112) · [Features](#features) · [Screenshots](#screenshots) · [Setup & Permissions](#setup-and-permissions) · [Architecture](#architecture) · [Build](#building-from-source)

</div>

---

## Downloads

Current release: **`v1.1.2`**. Every build is compiled in GitHub Actions and published alongside `SHA256SUMS.txt`.

| Platform | Artifact | Requirements | Link |
| --- | --- | --- | --- |
| Android | `Equiliser-Pro-v1.1.2-release.apk` | Android 9+ (phones, foldables, tablets) | [Releases](https://github.com/akarsh-tiwari/Equiliser-pro/releases/latest) |
| macOS | `Equiliser-Pro-v1.1.2-macOS.dmg` | macOS 14.2+ (Apple Silicon M1–M4) | [Releases](https://github.com/akarsh-tiwari/Equiliser-pro/releases/latest) |
| Windows | `Equiliser-Setup-v1.1.2.exe` · `Equiliser.exe` · `Equiliser-v1.1.2.msi` | Windows 10 / 11 (x64) | [Releases](https://github.com/akarsh-tiwari/Equiliser-pro/releases/latest) |
| Safari | `Equiliser-Pro-v1.1.2-Safari-Extension.zip` | Safari 17+ (Web Extension MV3 + Studio) | [Releases](https://github.com/akarsh-tiwari/Equiliser-pro/releases/latest) |

Verify downloaded installers locally before running them:

```bash
sha256sum -c SHA256SUMS.txt --ignore-missing
```

---

## What's New in `v1.1.2`

- **Pro Live Mic Console & Dual-Mode Switcher (Android):** Switch cleanly between **Music / EQ** and **Pro Live Mic** from the top dual-mode bar with isolated routing and automatic conflict handling so live vocals and music EQ never fight each other.
- **12-stage zero-allocation real-time vocal DSP:** Dedicated `LiveMicDspProcessor` running on `THREAD_PRIORITY_URGENT_AUDIO` with 4th-order Butterworth HPF, studio noise gate + 4-band stationary denoiser, **Auto Feedback Destroyer (AFD)** (512-pt FFT + 6 dynamic notches) with 4.5 Hz Hilbert SSB frequency shift, dynamic 220 Hz de-mud cut, voice bass & sub-harmonic synthesizer, 5-band Vocal PEQ + treble air, split-band de-esser, auto-gain leveler & FET/optical compressor, warm tube presence exciter, stereo Velvet Hall reverb / damped stage echo / stereo widener, click-free 25 ms cosine mute/PTT ramp, and a `-0.5 dBFS` lookahead brickwall limiter.
- **8 vocal presets, Push-To-Talk & hardware safety guards:** Full-bandwidth stereo A2DP routing (`MODE_NORMAL`, no BT SCO hijacking), explicit built-in phone speaker acoustic feedback safety guard (with gain-capped test override and auto-mute on sudden speaker disconnect), automatic call reclaim, 8 industry vocal presets, bilingual English/Hindi UI, and opt-in `microphone` foreground service with live **Mute / Unmute** and **Stop Mic** notification actions.
- **Lifecycle & audio-focus hardening:** Preserved active Live Mic foreground notifications when reopening the app, released `AudioFocus` on init failure, reset ON-AIR state cleanly on unexpected stream interruption, and kept active in-app Music EQ sessions alive when stopping Live Mic.

Full release history lives in [CHANGELOG.md](CHANGELOG.md).

---

## Features

### Equalizer & Mastering
- **10-band Graphic EQ and 16-band Parametric EQ** with selectable Minimum Phase or Linear Phase FFT filtering, per-band frequency/Q/gain drag, band locking, and graphic lock.
- **Dynamic EQ & 24-band Resonance Suppressor** to control harsh spikes and sibilance without flattening the rest of the mix.
- **Mid/Side EQ, Mono Sub-Bass & Stereo Width** for focused low end and controlled imaging.
- **FIR Convolver, Sub-Harmonic Virtual Bass, Analog Exciter & 3/4-band LR4 Multiband Compressor** with unity-gain RMS staging so volume doesn't dip when processing turns on.
- **BS.1770 LUFS Metering & Lookahead Limiter** with a `-0.5 dBFS` ceiling and optional loudness normalization.
- **Simple & Pro modes**, **A/B/C/D snapshots**, **hold-to-bypass A/B**, and full **Undo/Redo** history.

### Adaptive AI & Smart Switching
- **Offline LiteRT v2.0 Engine** (`equiliser_audio_ai_v200.tflite` on Android; lightweight heuristic engines on macOS, Windows, and Safari) supporting **Auto-Pilot**, **Hybrid AI**, and **Manual** modes.
- **Slew-rate-limited morphing & 3.0s stability gating** so transitions stay click-free and don't jump mid-song.
- **Isolated manual & AI profiles** (`.eqpro`, `hearing_profile.json`, `ai_rules.json`) so Auto-Pilot learning never overwrites your saved presets.
- **AI Sound Prompt**, **Reference Track Match EQ** (LTAS spectral curve matching), **Anti-Masking**, **Night Dialogue Boost**, and **HD Call Clarity** with automatic music restoration when a call ends.

### Headphones, Presets & Calibration
- **28 built-in studio, genre, gaming, podcast, and speaker presets** plus **Custom Preset CRUD** and pinned favorites.
- **825+ AutoEq headphone profiles** with instant search, category filters, and **Bluetooth / USB-C DAC auto-switching** on connect and disconnect.
- **Target Curve Morphing** (Harman 2019, IEF Neutral, Diffuse Field, B&K 5128, tilt, and bass shelf).
- **60-second L/R Ear Audiogram** wizard and strictly opt-in **5-second Mic Acoustic Calibration** sweeps.
- **Head-Tracked Spatial Audio**, **3D Orbit**, **BS2B Headphone Crossfeed**, **Karaoke / Vocal Remover**, and **hardware route diagnostics** (Dolby/OEM FX conflict detection and USB-C DAC sample-rate info).
- **AutoEq / Equalizer APO / Peace / Roon JSON** `.txt` import and export.

### Daily Modes, Visuals & Ecosystem
- **Gaming FPS Mode** (footstep boost and gunshot limiter), **Car / Road-Noise Mode**, **Metro Transit Mode**, and **Bike Wind-Noise HPF Mode**.
- **Ear Health Tracker** with WHO/NIOSH daily exposure dose estimation and an optional **Max-dB Safety Lock**.
- **Procedural Ambient Sound Mixer** (rain, brown noise, vinyl crackle) synced with the **Sleep Timer** and its smooth 15-second cosine fade-out.
- **Live PCM Visualizer & Edge Glow** with zero-battery idle suspension when playback stops, including **Studio Pulse** (beat-reactive dual rim) and **Obsidian Halo** (minimal perimeter glow).
- **Studio Obsidian Theme** (`#0B0D11` base, `#141820` cards, `#FF7A2F` accent, `#14B8A6` meters) alongside additional light, dark, and custom gradient palettes.
- **Per-App / Per-Domain EQ**, **Quick Settings Tile**, **Home Screen Widget**, **Wear OS control bridge** (`/eq/toggle`, `/eq/preset`), **Floating Mini EQ Pill**, **Global Hotkeys (macOS/Windows)**, and opt-in **Tasker / `eqpro://` automation**.
- **Preset Sharing & Sync:** `.eqpro` files, **QR codes (`EQQR2`)**, **Community Presets Hub** with offline queue sync, **LAN Studio Remote** (PIN-paired local WebSocket), **Silent Watch Party** (LAN PCM sync), and optional **AES-256-GCM encrypted Cloud Sync**.
- **Bilingual UI:** Full English and Hindi switching without restarting the app.
- **Update Alerts:** Battery-friendly periodic GitHub Releases checks using ETag caching, release-note summaries, and checksum verification (with direct in-app download & install on Android).

---

## Screenshots

| Android EQ & Call Clarity | Live Visualizer Modes | Edge Glow Customizer | macOS Menu Bar |
| :---: | :---: | :---: | :---: |
| ![Android EQ and Call Clarity](docs/assets/preview-android-eq-call.png) | ![Live Visualizer Modes](docs/assets/preview-visualizer-modes.png) | ![Edge Glow Customizer](docs/assets/preview-edge-customizer.png) | ![macOS Menu Bar](docs/assets/preview-macos-menubar.png) |

---

## Setup and Permissions

<details>
<summary><b>Android (9+)</b></summary>

1. Install `Equiliser-Pro-v1.1.2-release.apk` from [Releases](https://github.com/akarsh-tiwari/Equiliser-pro/releases/latest). Future releases can be downloaded and installed directly inside the app.
2. **Permissions (only what you use):**
   - **Notifications & Foreground Service (`mediaPlayback|mediaProjection|microphone`):** Keeps DSP active during background playback, calls, and Watch Party host capture. The `microphone` foreground service type is activated strictly when you tap **ON AIR** in **Pro Live Mic Mode** with `RECORD_AUDIO` granted — zero passive background microphone access.
   - **Install Unknown Apps (`REQUEST_INSTALL_PACKAGES`):** Used solely for user-initiated in-app updates fetched over HTTPS from `akarsh-tiwari/Equiliser-pro`, verified by SHA-256 and signing certificate before opening Android's package installer.
   - **Audio / Visualizer (`RECORD_AUDIO`, optional):** Reads live playback FFT energy for meters, Edge Glow, and foreground-only opt-in calibration sweeps. Nothing is recorded to disk.
   - **Display Over Other Apps (optional):** Needed only for outside-app Edge Glow and the Floating Mini Pill.
   - **Bluetooth / Phone State / Usage Access (optional):** Powers device auto-switching, HD Call Clarity, and Per-App EQ rules.
   - **External Automation (off by default):** Both Tasker broadcasts and `eqpro://action/...` deep links stay blocked unless `externalAutomationEnabled` is turned on in settings.

</details>

<details>
<summary><b>macOS (14.2+ Apple Silicon)</b></summary>

1. Open `Equiliser-Pro-v1.1.2-macOS.dmg` and drag **Equiliser DSP.app** to `/Applications`.
2. On first launch of ad-hoc signed builds, right-click the app → **Open** → **Open**, or run:
   ```bash
   xattr -cr "/Applications/Equiliser DSP.app"
   ```
3. Click **Start System DSP** and approve **System Audio Recording Only** in *System Settings → Privacy & Security → Screen & System Audio Recording*.
4. Optional **Keep Alive in Menu Bar** and **Launch at Login** keep the agent resident with automatic silence gating (`0.0%` CPU when idle).

</details>

<details>
<summary><b>Windows (10 / 11 x64)</b></summary>

1. Run `Equiliser-Setup-v1.1.2.exe`, `Equiliser-v1.1.2.msi`, or the portable `Equiliser.exe`.
2. Equiliser captures the shared **WASAPI loopback endpoint mix** locally in RAM, paired with a System Tray controller, per-app session volume controls, and executable-triggered preset switching.
3. Optional `EquiliserProAPO.dll` uses `Global\EquiliserProApoShmV1` shared memory (with `Local\` fallback when non-elevated). `register_apo.ps1` registers the COM class; binding to an endpoint's `FxProperties` requires a signed APO driver/INF package.

</details>

<details>
<summary><b>Safari (17+)</b></summary>

1. Unzip `Equiliser-Pro-v1.1.2-Safari-Extension.zip`.
2. Open **Safari → Settings → Advanced** and enable **Show features for web developers**, then load the extension or open the bundled offline Web Studio (`studio/index.html`).
3. No precompiled `.wasm` binary is bundled in the release archive; the extension runs the verified local JavaScript / Web Audio DSP fallback engine (`dsp_core.mjs`).

</details>

---

## Architecture

```mermaid
flowchart TB
    Core["core-dsp (C++20 SIMD)<br/>PEQ · M/S · DynEQ · Suppressor · Convolver · LTAS · Limiter"]

    Core -.->|"JNI source + Android AudioFX"| Android["Android (app/)<br/>Kotlin · Compose · LiteRT v2"]
    Core -->|"CoreAudio Tap · vDSP · optional dylib"| macOS["macOS (macos/)<br/>Swift · SwiftUI · AUv3 & HAL source"]
    Core -->|"WASAPI loopback addon · optional APO"| Windows["Windows (windows/)<br/>Electron · C++20 · NSIS/MSI"]
    Core -.->|"JS / Web Audio fallback"| Safari["Safari (safari/)<br/>MV3 Extension · Web Studio"]
```

```
Equiliser-pro/
├── core-dsp/       Shared C++20 SIMD DSP core, WAV IR loader, PEQ parser, and QA benchmarks
├── app/            Android app (Kotlin, Jetpack Compose, Material 3, AudioFX, LiteRT v2, JNI source)
├── macos/          macOS app & CoreAudio engine (Swift, SwiftUI, Accelerate vDSP, AUv3 & HAL driver source)
├── windows/        Windows desktop app (Electron, native C++20 WASAPI addon, optional APO, auto-updater)
├── safari/         Safari Web Extension MV3 and offline Web Studio
├── scripts/        Single-source version sync and cross-platform verification suite
└── .github/        CI and tagged release workflows with SHA-256 manifest generation
```

### Packaging Notes
- **Android:** Active processing runs through Android AudioFX; `libequiliser_core_jni.so` C++20 source lives in `app/src/main/cpp/` and is not prebuilt in `app/src/main/jniLibs/`.
- **macOS:** `install_m4_mac.sh` bundles `libequiliser_core.dylib` into `Contents/Frameworks/` when built (with `AccelerateDspKernel` fallback). Standalone signed AUv3 `.appex` bundles and live HAL `coreaudiod` IPC require an Xcode App Extension target and Developer ID System Extension signing.
- **Windows:** WASAPI loopback processes the shared endpoint mix rather than per-app PCM interception.
- **Safari:** `core_dsp_wasm_bridge.mjs` defaults to JS/WebAudio fallback (`DEFAULT_USE_CORE_DSP_WASM = false`); no compiled `.wasm` binary is shipped yet.

---

## Building from Source

### Prerequisites
- **Common:** Python 3.12+, CMake + C++20 compiler, Node.js 22+
- **Android:** JDK 17+, Android SDK (NDK optional)
- **macOS:** Xcode 15+ on macOS 14.2+
- **Windows:** Visual Studio Build Tools (MSVC C++20), Node.js 22+

The root `VERSION` file is the single source of truth across every platform, manifest, build script, and doc.

```bash
# Sync versions from VERSION and run cross-platform checks
python3 scripts/sync_version.py
python3 scripts/verify_all.py

# Individual platforms
cmake -S core-dsp -B core-dsp/build -DCMAKE_BUILD_TYPE=Release && cmake --build core-dsp/build && ctest --test-dir core-dsp/build
./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon
python3 macos/scripts/verify_macos_sources.py
cd windows && npm test && npm run build:prod
cd safari && node --test && node scripts/build_safari.mjs
```

Release signing always uses environment variables or GitHub Secrets (`SIGNING_KEYSTORE_BASE64` / `SIGNING_KEYSTORE_PATH`, `SIGNING_KEYSTORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`, with legacy `KEYSTORE_*` fallbacks in `app/build.gradle.kts`). Never commit keystores or hardcoded credentials.

---

## Privacy & Security

- **Local by default:** Real-time DSP, FFT visualization, and ambient noise estimation run strictly in RAM with zero audio recording to disk or cloud.
- **Zero telemetry or ads:** No analytics SDKs, ad libraries, or background tracking on any platform.
- **Opt-in network only:** GitHub Release update checks, Community Presets, LAN Studio Remote, and client-side AES-256-GCM Cloud Sync run only when enabled or triggered by the user.

See [PRIVACY_POLICY.md](PRIVACY_POLICY.md) for the complete platform-by-platform disclosure.
