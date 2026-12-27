<div align="center">

![Equiliser Pro Banner](docs/assets/hero-banner.png)
<img src="docs/assets/app-icon.png" alt="Equiliser Pro Icon" width="84" />

# Equiliser Pro — 4-Platform Audiophile DSP Suite (Android v1.0.5)

**Equiliser Pro v1.0.5 for Android 9+, and v1.0.5 for macOS, Windows, and Safari.**

[![macOS Silicon](https://img.shields.io/badge/macOS%2014.2%2B-CoreAudio%20Process%20Tap%20vDSP-7C4DFF?style=flat-square&logo=apple&logoColor=white)](https://github.com/akarsh-tiwari/Equiliser-pro/releases/download/v1.0.5/Equiliser-Pro-v1.0.5-macOS.dmg)
[![Windows 10/11](https://img.shields.io/badge/Windows%2010%2F11-WASAPI%2064--Bit%20DSP%20%2B%20Tray-0078D4?style=flat-square&logo=windows&logoColor=white)](windows/package.json)
[![Android](https://img.shields.io/badge/Android-v1.0.5%20(9%2B)-00E676?style=flat-square&logo=android&logoColor=white)](https://github.com/akarsh-tiwari/Equiliser-pro/releases/download/v1.0.5/Equiliser-Pro-v1.0.5-release.apk)
[![Safari](https://img.shields.io/badge/Safari-MV3%20WebAudio%20DSP-00E5FF?style=flat-square&logo=safari&logoColor=white)](https://github.com/akarsh-tiwari/Equiliser-pro/releases/download/v1.0.5/Equiliser-Pro-v1.0.5-Safari-Extension.zip)
[![Privacy](https://img.shields.io/badge/Privacy-100%25%20Offline%20%7C%20Zero%20Mic-00E676?style=flat-square)](PRIVACY_POLICY.md)

</div>

---

## Android v1.0.5 Highlights (Latest)

- **AI Auto-Pilot (LiteRT v2.0 Multi-Head Neural Brain):** 100% offline quantized multi-head model (`equiliser_audio_ai_v200.tflite`, ~1.09 MB) predicting 8 live audio properties and continuous Parametric EQ + Dynamics + Transient delta vectors with slew-rate-limited zero-feel morphing, 3-mode profile isolation (`hearing_profile.json`, `*.eqpro`, `ai_rules.json`), multi-instrument anti-masking, RNNoise/DeepFilterNet call denoising, stem-aware Night/Cinema EQ, offline AI Sound Prompt synthesis, opt-in RAM-only ambient noise compensation, and 100 ms track/album smart memory.
- **Upgraded Smart Auto (DSP Feature Engine):** De-biased Mel/MFCC, spectral centroid, ZCR & dynamic range matching with confidence-weighted smooth curve morphing (`AdaptiveCurveBlender`).
- **Personalized EMA Learning:** Adapts to your preferred EQ balance over time using exponential moving average profiles persisted locally (`AdaptivePersonalizationEngine`).
- **Strict Real-PCM Visualizer & True Zero-Wakeup Sleep:** Visualizer and 4-Sided Edge Glow now animate strictly on real audible PCM by default (`IDLE • ZERO BATTERY` when silent). Includes an optional **DRM / Offload Pulse Fallback** toggle in the Visualizer **Tune** panel, automatic fallback to Global Session `0` if a stale player session is silent, and 4s background silence release even when Edge Overlay is enabled.

## Equiliser Pro v1.0.5 Highlights (All 4 Platforms)

- **Unity-Gain Earphone Loudness & Makeup Gain (All 4 Platforms):** Re-calibrated RMS-aware gain staging maintains `>= 0 dB` perceived loudness vs. bypass on earphones and headphones, paired with a safe Makeup Gain / Loudness Boost and transparent **-0.5 dBFS** true-peak soft-limiter protection.
- **Android Call Priority Service + HD Voice Clarity:** High-priority foreground DSP stays continuously active during cellular and VoIP calls (`MODE_IN_CALL` / `MODE_IN_COMMUNICATION`), automatically switching to a dedicated **HD Call Clarity** profile (1–4 kHz vocal presence lift, gentle low-cut, zero heavy bass/reverb) and seamlessly restoring your music preset when the call ends.
- **Full-DSP Speaker Presets (All 4 Platforms):** Upgraded **Speaker (Unified)**, **Home Theater**, **Party Speaker**, and **Small Speaker Clarity** presets now include and persist full DSP chains—EQ bands, **Bass Boost**, **Makeup/Loudness Gain**, **Virtualizer/Spatial**, **Compressor/Dynamics**, **Preamp**, and **Rumble Protection**.
- **Hardened Release Security:** Strict secret-only Android release signing via `KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` with zero embedded credentials or fallbacks.
- Matte Carbon (`#161618` / `#0F0F11`) surfaces with Vermilion Orange (`#FF5522` / `#FF3B00`) accents, a smooth 10-band EQ spline, and draggable rotary master knobs.
- Click-free **650ms** (macOS) / **450ms** (Android, Windows, Safari) smooth DSP ramping for EQ, gain, and preset changes.
- **4.0-second** (macOS) / **3.0-second** (Android, Windows, Safari) Smart Auto Mode stability gate to avoid rapid preset switching.
- Persistent background DSP, including macOS Menu Bar operation and Windows System Tray.
- 50 built-in AutoEq headphone presets, Per-App / Per-Site EQ profiles, Bluetooth Auto-Preset, Sleep Timer with Fade-Out, Karaoke / Vocal Remover, Community Hub, Wear OS Bridge, `.eqpro` sharing, and Hindi / English UI switcher.

## Four-Platform Feature Parity

| Capability | macOS (`macos/`) | Windows (`windows/`) | Android (`app/`) | Safari (`safari/`) |
|---|---|---|---|---|
| **System / media DSP** | CoreAudio Process Tap and vDSP | Native WASAPI C++ Addon | Android 9+ `DynamicsProcessing` + `AudioFX` fallback | MV3 WebAudio DSP |
| **10-band EQ and presets** | Yes | Yes | Yes | Yes |
| **Unity-gain earphone loudness** | RMS-balanced unity + Makeup Gain | RMS-balanced unity + Makeup Gain | RMS-balanced unity + Makeup Gain | RMS-balanced unity + Makeup Gain |
| **Full-DSP Speaker presets** | Speaker, Home Theater, Party Speaker, Small Speaker Clarity | Speaker, Home Theater, Party Speaker, Small Speaker Clarity | Speaker, Home Theater, Party Speaker, Small Speaker Clarity | Speaker, Home Theater, Party Speaker, Small Speaker Clarity |
| **Smart Auto & Call Clarity** | 4.0s Smart Auto + Auto Call Clarity | 3.0s Smart Auto + Call Clarity | 3.0s Smart Auto + Call Priority HD Voice | 3.0s Smart Auto + WebRTC Call Clarity |
| **Headphone profiles** | 50 built-in AutoEq presets | 50 built-in AutoEq presets | 50 built-in AutoEq presets | 50 built-in AutoEq presets |
| **v1.0.5 DSP safety** | 650ms ramps, -0.5 dBFS Volume Guard | 450ms ramps, -0.5 dBFS Volume Guard | 450ms ramps, -0.5 dBFS Volume Guard | 450ms ramps, -0.5 dBFS Volume Guard |
| **Visual experience** | Animated interface and visualizers | Matte Carbon + Vermilion Orange controls | Matte Carbon + Vermilion Orange interface, widgets, Quick Settings Tile | Animated popup and Web Studio |

## Direct Downloads & Installation

### macOS (Apple Silicon, macOS 14.2+)

- **Download:** [Equiliser-Pro-v1.0.5-macOS.dmg](https://github.com/akarsh-tiwari/Equiliser-pro/releases/download/v1.0.5/Equiliser-Pro-v1.0.5-macOS.dmg)
- Open the DMG and drag **Equiliser DSP.app** into **Applications**.
- **If Gatekeeper blocks the first launch:** Control-click (right-click) **Equiliser DSP.app** in `/Applications`, choose **Open**, then choose **Open** again in the confirmation dialog. If macOS still blocks it, open **System Settings → Privacy & Security**, scroll to **Security**, and choose **Open Anyway** for Equiliser DSP.
- **Terminal Gatekeeper bypass:** after copying the app to `/Applications`, run:
  ```bash
  xattr -cr "/Applications/Equiliser DSP.app"
  ```
- To enable audio processing, launch Equiliser Pro and choose **Start System DSP**. Approve **System Audio Recording Only** under **System Settings → Privacy & Security → Screen & System Audio Recording** when prompted.

### Android (Android 9 through 17+ and future Android versions)

- **Download:** [Equiliser-Pro-v1.0.5-release.apk](https://github.com/akarsh-tiwari/Equiliser-pro/releases/download/v1.0.5/Equiliser-Pro-v1.0.5-release.apk)
- Open the APK on your device and allow installation from your browser or file manager when prompted.

### Safari (Safari 17+)

- **Download:** [Equiliser-Pro-v1.0.5-Safari-Extension.zip](https://github.com/akarsh-tiwari/Equiliser-pro/releases/download/v1.0.5/Equiliser-Pro-v1.0.5-Safari-Extension.zip)
- Unzip the package. In Safari, open **Settings → Advanced** and enable **Show features for web developers**. Under **Develop**, allow unsigned extensions (or convert `extension/` with `xcrun safari-web-extension-converter`).
- Enable **Equiliser Pro** in **Safari → Settings → Extensions**, or open `studio/index.html` directly in Safari.

### Windows 10/11 (x64 / arm64)

Windows installers are built on the Windows CI runner. [Download the Equiliser Pro v1.0.5 release](https://github.com/akarsh-tiwari/Equiliser-pro/releases/tag/v1.0.5) for `Equiliser-Setup-v1.0.5.exe`, `Equiliser.exe`, and `Equiliser-v1.0.5.msi`.

---

## Privacy & macOS Status Bar Indicator Dot FAQ

- **Does Equiliser record my microphone or save audio?** **Never.** Equiliser Pro declares zero microphone permission on macOS (`NSMicrophoneUsageDescription` is omitted), writes zero audio files to disk, and sends zero telemetry. DSP runs locally in real-time RAM.
- **Why does a small indicator dot appear next to the macOS clock / Control Center?** macOS displays a system status badge while an app uses **CoreAudio Process Tap** to enhance system audio. It is not microphone recording. See [PRIVACY_POLICY.md](PRIVACY_POLICY.md) for the full disclosure.

## Why Every Permission Is Requested (Complete Transparency)

| Permission | Platform | Exact Technical Reason |
|---|---|---|
| **System Audio Recording Only** (CoreAudio Process Tap) | macOS | Required by Apple's driverless audio architecture to read the digital audio stream leaving apps (Spotify, Safari, YouTube), apply 10-band EQ/DSP in real time, and route it to your speakers/headphones. Zero audio is written to disk. |
| **Bluetooth / Nearby Devices** | macOS & Android | Used strictly to detect when your headphones/earbuds (e.g., Sony XM5, AirPods, boAt, OnePlus Buds) connect or disconnect so the matching **AutoEq / Bluetooth Auto-Preset** applies automatically. |
| **Notifications & Foreground Service (`mediaPlayback`)** | Android | Required by Android OS to keep the high-priority DSP audio engine alive in the background and during voice calls without being killed when you lock your screen or close the UI, and to show Quick Controls / Call Clarity / Sleep Timer status. |
| **Usage Access / Active Audio Session Detection** *(Optional)* | Android / Desktop | Used locally on-device to see which app is currently playing audio (e.g., switching to Bass Boost on Spotify, Footsteps on BGMI, or HD Call Clarity during a phone/Zoom call) for **Per-App EQ & Auto Call Clarity**. |
| **Ignore Battery Optimizations** *(Optional)* | Android | Prevents aggressive OEM battery savers (Xiaomi, Samsung, Motorola, Realme) from shutting down background EQ audio processing. |

## 100% Privacy & Zero Data Theft Guarantee (Offline-First Architecture)

- **Zero Data Collection:** Equiliser Pro collects **ZERO** personal data, **ZERO** telemetry, **ZERO** analytics, and **ZERO** audio recordings.
- **100% Offline DSP Engine:** All audio processing happens locally on your device's CPU/DSP in real time. No audio packets, keystrokes, app lists, or device identifiers are ever transmitted to any server.
- **Self-Contained Commercial Build:** Engineered with zero third-party ad SDKs, zero behavioral trackers, and zero hidden background network calls. See [PRIVACY_POLICY.md](PRIVACY_POLICY.md) for full details.

## Comparison: Why Equiliser Pro v1.0.5 Stands Ahead

| Feature | Equiliser Pro v1.0.5 | Wavelet | Boom 3D | eqMac | FxSound |
|---|---|---|---|---|---|
| **Commercial Licensing** | **Commercial License** (All Pro Features Included — 10-band EQ, 50+ AutoEq & full DSP suite) | Freemium (Pro features paid) | Paid license / subscription | Freemium (eqMac Pro paid) | Limited (Windows-only) |
| **Driverless macOS Architecture** | **Native CoreAudio Process Tap** (no kexts, no virtual driver reboot) | N/A (Android only) | Virtual audio driver install | Virtual audio driver install | N/A (Windows only) |
| **True Cross-Platform Suite** | **macOS, Windows (WASAPI C++), Android (9–17+), Safari** + portable `.eqpro` sharing | Android only | macOS & Windows | macOS only | Windows only |
| **Smart Automation & Extras** | **Unity-Gain Earphone DSP**, Call Priority HD Voice, Full-DSP Speaker Presets, Smart Auto Mode, Bluetooth Auto-Preset, Per-App/Per-Site EQ, 50+ built-in AutoEq profiles, Karaoke/Vocal Remover, Safety-Limited Volume Booster, Sleep Timer, Hindi + English UI | AutoEq + basic EQ | 3D surround & presets | Basic EQ & spatial (Pro) | Presets & basic EQ |

## Feature Showcase

| Android Call Clarity & Preview | 5 Core + 3 Studio Visualizers | Edge Glow Customizer | macOS Menu Bar Popover |
|---|---|---|---|
| ![Android](docs/assets/preview-android-eq-call.png) | ![Visualizers](docs/assets/preview-visualizer-modes.png) | ![Edge Glow](docs/assets/preview-edge-customizer.png) | ![macOS](docs/assets/preview-macos-menubar.png) |

## Developer Verification Commands

```bash
# Cross-platform source checks and Windows/Safari Node tests
python3 scripts/verify_all.py

# macOS release bundle + .dmg (run on macOS)
./macos/scripts/build_dmg.sh
python3 macos/scripts/verify_macos_sources.py

# Android unit tests & signed release APK (requires KEYSTORE_PATH, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD)
./gradlew :app:testDebugUnitTest :app:assembleRelease --no-daemon

# Windows DSP tests and production bundle
cd windows && npm test && npm run build:prod

# Safari DSP tests and extension archive
cd safari && node --test && node scripts/build_safari.mjs
```
