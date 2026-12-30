# Equiliser Pro — V2 Engineering Roadmap (v1.0.6+)

This document locks the sequenced delivery plan across all 4 platforms (**Android**, **macOS**, **Windows**, **Safari**) so every phase ships cleanly with green CI/CD.

---

## Released — `v1.1.1` In-App Update Installer, Security Hardening & Core DSP / Platform Fixes
- **Android Direct In-App Updater:** Notification with **Download & Install** action, live download progress bar + cancel, repo-scoped HTTPS allowlist (`akarsh-tiwari/Equiliser-pro`), mandatory SHA-256 + `PackageInfo` + signing-certificate verification, `FileProvider` handoff to Android's system Package Installer, and old-APK cache cleanup.
- **Security & Parity Fixes:** Deep-link `externalAutomationEnabled` guard, 5 MiB import cap, LAN Studio IP/rate-limit/auth-timeout hardening, Windows main-process-only `pendingUpdateInfo` IPC + `RESTORE_BACKUP` + `rmsDbfs` AI/Ear Health mapping, Safari `isoGainsDb` + sender validation + URL allowlist, `core-dsp` NaN/SR/nonlinear/anti-phase fixes, and macOS Ear Health/AI/RT/HAL/calibration fixes.

## Released — `v1.0.6` Cross-Platform Wiring, `core-dsp` Parity & Asset Hardening
- Regenerated macOS `AppIcon.appiconset` and `AppIcon.icns` from `docs/assets/logo.png`, synced `safari/extension/` prebuilt bundle, and unified all repo/release links under `akarsh-tiwari/Equiliser-pro`.
- Completed end-to-end wiring for 16-band Pro PEQ + Phase Mode, Studio FX (Dynamic EQ, 24-band Suppressor, Mid/Side EQ, FIR Convolver, BS2B Crossfeed), LiteRT v2.0 Auto-Pilot, Part 6 Ecosystem (Gaming/Car/Metro/Bike, Ear Health, Ambient Mixer, LAN Studio, QR `.eqpro`, Watch Party NTP sync, AES-256-GCM Cloud Sync), and Studio Obsidian theme parity across Android, macOS, Windows, and Safari.

## Released — `v1.0.5` Branding, Themes & Edge Glow Refresh
- New official circular headphone/equalizer studio emblem deployed across Android (adaptive + mipmaps + Android 12+ SplashScreen), macOS (`AppIcon.appiconset`, `AppIcon.icns`, monochrome Menu Bar template), Windows (`icon.ico` multi-size + `icon.png`), and Safari (`16`–`512 px` manifest icons).
- Added **Studio Obsidian** mastering-console theme (`#0B0D11` / `#141820` / `#1E2430`, `#FF7A2F` amber-orange, `#14B8A6` teal) and two battery-friendly Edge Glow presets: **Studio Pulse** (beat-reactive dual rim) and **Obsidian Halo** (minimal slate-to-cyan breathe).
- Rewrote `README.md` and added `CHANGELOG.md` matching the in-app "What's New" highlights with zero stale download references.

---

## Part 0 — CI/CD Stabilization, Version SSOT & Roadmap Lock (Completed)
- Separate branch/PR CI (`.github/workflows/ci.yml`) from tagged releases (`.github/workflows/release.yml`), upgrade all GitHub Actions (`@v4`/`@v5`/`@v2`) and modern runners (`ubuntu-latest`, `macos-15`, `windows-latest`), and generate `SHA256SUMS.txt` on tagged releases.
- Fix platform CI blockers across Android (`AndroidManifest.xml` debuggable flag, conditional signing), macOS (Swift 6 strict concurrency compliance, dynamic build scripts), Windows (MSVC C++20 `wasapi_dsp.cc` + `node-gyp`/Electron rebuild), and Safari (`build_safari.mjs` + dynamic version verification).
- Establish root `VERSION` (`1.1.1`) + `scripts/sync_version.py` as single version source of truth and ignore binary build outputs under `releases/`.

---

## Part 1 — Parametric DSP Core & Audio Engine Parity
- **1A — Filter & Dynamics Core:** Expand parametric filter topologies (peaking, low/high shelf, high/low-pass, notch) with lock-free coefficient ramping, true-peak oversampled lookahead limiter, and unified unity-gain preamp math across Android, macOS vDSP, Windows WASAPI C++, and Safari WebAudio.
- **1B — Spatial & Per-Channel Processing:** Add L/R channel balance, mono downmix, crossfeed for headphones, and improved 3D/Orbit spatializer phase stability.
- **1C — Automated DSP Regression Suite:** Add cross-platform impulse/frequency-response verification tests ensuring identical magnitude curves across all 4 engines.

---

## Part 2 — Real-Time Acoustic AI & Adaptive Personalization
- Upgrade on-device acoustic scene classification (LiteRT on Android, Accelerate/CoreAudio on macOS, WASAPI FFT on Windows, WebAudio Analyser on Safari) with lower CPU overhead and faster silence gating.
- Add user-tunable adaptation strength, per-genre learned EQ offset editing, and one-tap undo/reset with transparent confidence telemetry.

---

## Part 3 — Hardware Profiles, AutoEQ & Smart Routing
- Expand AutoEQ database search/filtering and add custom `GraphicEQ` / Parametric EQ `.txt` import/export across all platforms.
- Improve Bluetooth/USB-DAC/speaker auto-profile binding with instant revert on disconnect and multi-device conflict detection (Dolby/OEM FX awareness on Android, CoreAudio aggregate tap recovery on macOS, WASAPI endpoint change hooks on Windows).

---

## Part 4 — Per-App / Per-Tab Audio Mixing & Call Clarity
- Refine per-app EQ, mute, and volume rules (Android Foreground/MediaSession awareness, macOS CoreAudio per-process taps, Windows WASAPI per-session audio routing, Safari per-domain rules).
- Harden Auto Call Clarity (VoIP/browser call detection, 1–4 kHz speech intelligibility boost, instant music preset restoration when calls end).

---

## Part 5 — Studio UX, Responsive Visualizers & Accessibility
- Polish high-frame-rate interactive spline EQ editors (touch/drag Q & gain handles, double-tap reset, keyboard shortcuts).
- Optimize spectrum/waveform/edge-lighting visualizers for battery efficiency (adaptive frame throttling on idle/minimized windows) and complete full EN/HI localization parity with high-contrast accessibility checks.

---

## Part 6 — Preset Ecosystem, Cloud-Optional Sync & Diagnostics
- Standardize `.eqpro` v2 schema and `eqpro://` deep-link sharing with integrity validation and backwards compatibility for v1 backups.
- Add offline community preset catalog caching, exportable local diagnostic bundles (device route, sample rate, DSP status — zero audio recording), and crash recovery reporting.

---

## Part 7 — Release Hardening, Signing & Distribution Automation
- Add reproducible signed release automation across Play Store AAB / GitHub APK (Android), notarization-ready `.dmg` (macOS arm64), signed NSIS/MSI/portable packages (Windows), and signed Safari Web Extension packaging.
- Final performance, memory, battery idle-suspend, and security/privacy audit prior to V2 release tagging.
