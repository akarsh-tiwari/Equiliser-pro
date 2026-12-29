# Changelog

All notable changes to **Equiliser Pro** are documented in this file. The root `VERSION` file is the single source of truth across Android, macOS, Windows, and Safari.

## [1.0.6] - 2026-12-28

### Batch 4 — Cross-Platform Parity, Packaging, Security Accuracy & CI Fixes
- **Windows (`windows/`):** Aligned JS ↔ C++ parameter keys/ranges in `wasapi_dsp.cc` and `main.mjs` (`phaseMode` string/numeric handling, `suppressor24BandDepthPercent` → `resonanceDepth`, `firConvolverWetPercent` → `firConvolverWet`, `analogExciterEnabled`/`analogExciterDrivePercent` → `exciterMode`/`exciterDrive`, `useCoreDspV2`, and `preampDb` clamp parity). Exposed `core-dsp` bridge methods on `WasapiBridge`. Updated APO shared memory to `Global\EquiliserProApoShmV1` (with `Local\` fallback when non-elevated), hardened `register_apo.ps1` with elevation and `regsvr32` exit-code checks, and clarified WASAPI loopback (endpoint mix) behavior.
- **macOS & CI (`macos/`, `.github/workflows/release.yml`):** Updated `install_m4_mac.sh` and `build_dmg.sh` to bundle/verify `libequiliser_core.dylib` under `Contents/Frameworks/` with `@rpath` install name and inside-out signing; fixed `release.yml` notarization secret mismatch (`APPLE_NOTARY_KEY_BASE64`) and validated base64 decoding in `notarize_mac.sh`; aligned AUv3 version metadata (`0x00010006` / `65542`) and documented `.appex` and HAL `coreaudiod` IPC signing requirements honestly.
- **Safari (`safari/`):** Added strict CSP to `safari/studio/index.html`, tightened `form-action 'none'` in popup CSP, corrected stale preset/AutoEQ/privacy copy, and clearly documented JS/WebAudio fallback mode (no `.wasm` binary bundled).
- **Docs & Verifier (`README.md`, `PRIVACY_POLICY.md`, `scripts/verify_all.py`):** Synced documentation with verified runtime behavior across all 4 platforms (including no plaintext shadow backup, Android 15/16 FGS types, opt-in foreground mic calibration, `externalAutomationEnabled` opt-in default, and planned v3 metadata-AAD cloud sync envelope). Added static parity/security checks to `scripts/verify_all.py`.

### Cross-Platform Parity, Wiring & Asset Fixes
- **macOS AppIcon Regeneration:** Regenerated all 10 PNG sizes in `macos/Resources/AppIcon.appiconset/` and rebuilt `macos/Resources/AppIcon.icns` from `docs/assets/logo.png` with opaque orange/teal emblem and macOS squircle alpha framing.
- **Full `core-dsp` & WASM C-ABI Parity:** Exported 16-band Pro PEQ (Minimum/Linear Phase), Dynamic EQ, Mid/Side EQ, FIR Convolver WAV/IR loader, LTAS Reference Match EQ, and custom HRTF IR bindings across WASM, Android JNI, macOS Swift/C bridge, Windows WASAPI + APO shared memory seqlock, and Safari Web Audio bridge.
- **End-to-End Feature Wiring (Android, macOS, Windows, Safari):** Wired Studio FX controls (Dynamic EQ, 24-band Suppressor, Mid/Side EQ, FIR Convolver, BS2B Crossfeed), 16-band PEQ + Phase Mode, LiteRT v2.0 Auto-Pilot + isolated `.eqpro`/`hearing_profile.json`/`ai_rules.json` editors, Stem-Aware Cinema + opt-in RAM-only Metro/Bike adaptive modes, live `AudioPlaybackCapture` + NTP clock sync for Silent Watch Party, Part 6 Ecosystem UI (Gaming, Car/Metro/Bike, Ear Health, Ambient Mixer, LAN Studio, QR `.eqpro`, Encrypted Cloud Sync), and the **Studio Obsidian** theme across all 4 platforms.
- **Single-Source Version & Release Hygiene:** Eliminated `1.0.5` version drift across `core-dsp`, auto-updater/background fallbacks, calibration headers, CI branch triggers, docs, and rebuilt `safari/extension/` to match `1.0.6`.

## [1.0.5] - 2026-12-27

### Branding & Visuals
- Introduced the new official **Equiliser Pro** circular headphone/equalizer studio emblem across Android (adaptive icon, round/square mipmaps, and Android 12+ SplashScreen asset), macOS (`AppIcon.appiconset`, `AppIcon.icns`, and monochrome Menu Bar template icon), Windows (multi-size `icon.ico` and `icon.png`), and Safari Web Extension (`16`–`512 px` icons wired into `manifest.json`).
- Added the **Studio Obsidian** theme (`#0B0D11` matte charcoal base, `#141820` elevated cards, `#1E2430` borders, `#FF7A2F` amber-orange primary accent, `#14B8A6` teal meters and EQ curves).
- Added **Studio Pulse** (beat-reactive dual left/right rim Edge Glow) and **Obsidian Halo** (minimal slate-to-cyan breathing perimeter glow) with zero-battery idle pause.
- Rewrote `README.md` with the new hero logo, `v1.0.5` download table, 4-tab studio overview, OS setup/permissions guide, architecture summary, and SHA-256 verification notes.

### Core Platform & Audio Suite (`v1.0.5`)
- **Studio Category Tabs & Interactive Graph:** Dedicated EQ, FX & Spatial, Presets, and Visuals tabs with direct curve drag and A/B/C/D snapshots.
- **Offline Neural Sound EQ (LiteRT v2.0):** Auto-Pilot, Hybrid AI, and Manual modes with click-free curve morphing and isolated `.eqpro`, `hearing_profile.json`, and `ai_rules.json` stores.
- **500+ AutoEq & Calibration Suite:** Target Curve Morph, 60s L/R Ear Audiogram, opt-in mic sweep calibration, Head-Tracked Spatial Audio / BS2B Crossfeed, and hardware diagnostics.
- **Daily Modes & Release Alerts:** Gaming FPS & Car HUD modes, self-healing PCM visualizer, first-run Spotlight Quick Guide, and battery-friendly GitHub Release update notifications.
