# Changelog

All notable changes to **Equiliser Pro** are documented in this file. The root `VERSION` file is the single source of truth across Android, macOS, Windows, and Safari.

## [1.1.2] - 2026-12-30

### Pro Live Mic Console & Real-Time Vocal DSP (Android)
- **Phase 1 — 12-Stage Vocal DSP & Low-Latency Engine (`LiveMicDspProcessor.kt`, `LiveMicEngine.kt`):** Added a zero-allocation `AudioRecord` → DSP → `AudioTrack` real-time vocal chain (4th-order HPF, soft-knee noise gate + 4-band stationary denoiser, 512-pt FFT Auto Feedback Destroyer with 6 dynamic notches + 4.5 Hz Hilbert SSB shift, dynamic 220 Hz de-mud suppressor, voice bass + sub-harmonic synthesizer, 5-band Vocal PEQ + treble air, split-band de-esser, auto-gain leveler + FET/optical compressor, tube presence exciter, stereo Velvet Hall reverb / damped echo / stereo widener, 25 ms raised-cosine mute/PTT ramp, and `-0.5 dBFS` lookahead brickwall limiter). Keeps `AudioManager.MODE_NORMAL` for full-bandwidth stereo A2DP routing and enforces a built-in phone speaker feedback safety guard (plus gain-capped test override and auto-mute on sudden disconnect).
- **Phase 2 — Foreground Service, Telemetry & Conflict Orchestration (`EquiliserApp.kt`, `EquiliserDspService.kt`, `EquiliserViewModel.kt`):** Integrated `LiveMicEngine` across app scope with automatic phone/VoIP call reclaim, opt-in `FOREGROUND_SERVICE_MICROPHONE` strictly gated to API 30+ while ON AIR with `RECORD_AUDIO` granted, dedicated Live Mic notification (`ID 4106`) with Mute/Unmute & Stop Mic actions, and live `BroadcastMeterSnapshot` / `SignalChainTelemetry` feeds.
- **Phase 3 — Pro Live Mic Console UI & Unit Tests (`ProLiveMicConsole.kt`, `EquiliserScreen.kt`, `AppIcons.kt`, `strings.xml`, `values-hi/strings.xml`):** Added the top Dual-Mode Switcher (`Music / EQ` vs `Pro Live Mic`), Hero Stage Deck (ON AIR, Push-To-Talk hold pad, Cough/Mute, Anti-Howl Reset, live LED meters), 8 industry vocal presets, collapsible Pro Vocal Rack, full English & Hindi strings, and unit test suites (`LiveMicPhase1Test`, `LiveMicPhase2Test`, `LiveMicDspProcessorTest`).

### Lifecycle, Audio Focus & Release Hygiene
- Preserved active Live Mic foreground notification (`4106`) across `MainActivity.onStart()`, abandoned `AudioFocus` on stream initialization failure and reset ON-AIR state cleanly on abnormal stream exit in `LiveMicEngine`, and stopped `EquiliserDspService` from killing active in-app Music EQ sessions when Live Mic stops.
- Removed/gitignored `public/assets/aistudio/` to keep CI clean, extended `scripts/sync_version.py` to keep the README `What's New` anchor synced, updated `windows/package-lock.json` to `1.1.2`, and refreshed `README.md` and `PRIVACY_POLICY.md` for `FOREGROUND_SERVICE_MICROPHONE`.

## [1.1.1] - 2026-12-30

### In-App Update Download, Verify & Install (Android)
- Added direct in-app APK updater (`InAppUpdateChecker.kt`, `UpdateNotificationHelper.kt`, `UpdateActionReceiver.kt`, `UpdateCheckerDialog.kt`) with `REQUEST_INSTALL_PACKAGES` and `FileProvider` `updates/` cache path.
- Enforces HTTPS + repository-scoped allowlist (`akarsh-tiwari/Equiliser-pro`), 250 MiB max size, live download progress notification & dialog bar with Cancel, mandatory SHA-256 verification (fail closed), `PackageManager.getPackageArchiveInfo` checks (package name, anti-downgrade, signing certificate match in release), unknown-sources settings prompt with auto-resume on `onResume()`, and startup cache cleanup.
- Fixed SemVer 2.0 numeric pre-release ordering (`alpha.10` > `alpha.2`) and stopped `EquiliserDspService.clearAllNotifications()` from wiping update notification `4105`.

### Security, Core DSP & Cross-Platform Fixes
- **Android:** Guarded `eqpro://action/...` deep links with `externalAutomationEnabled`, capped document imports at 5 MiB, fixed `orbitJob` & `setSleepFadeAttenuationDb` to honor Ear Health Lock + Daily Modes + Morph trim, recreated `coreDspBridge` on `resumeSession()`, fixed `clearEndedCallNotification` FGS re-promotion, stopped `ambientSoundMixer` on DSP off, fixed JNI `frameCount * 2` overflow & null arrays in `nativeSetProPeq`, synchronized `CommunityPresetRepository` queue, fixed `WearableControlListenerService` cold-start & JSON escaping, fixed Cloud Sync & Community backend false success banners, added mutual exclusion for Gaming/Car/Bike modes, fixed Simple Mode & `.eqpro` import with `proPeqEnabled`, and added the 7 missing Hindi update strings + new updater strings.
- **Shared `core-dsp`:** Made `clampDouble` & `makeFilter` reject `NaN`/`Inf`, sanitized all float fields in `eq_core_set_params()`, skipped unnecessary `rebuildLinearPhaseKernel()` rebuilds in `EQ_PHASE_LINEAR_FFT`, fixed 8 kHz `MultibandCompressorLR4` inverted clamp, bounded `CONSOLE_PUNCH` & `SubHarmonicVirtualBass` nonlinear terms, sample-rate compensated DC blockers & Dynamic EQ smoothing, switched `DynamicEqProcessor` detector to `StereoBiquadD` `max(|L|, |R|)` (no anti-phase cancellation), scaled `itdSamples` cap with `kHrirLen`, reset `lastTruePeakDbfs_`/`lastGrDb_` in `resetTail()`, and used `size_t` for interleaved indices.
- **macOS:** Hardened `CEquiliserCoreBridge.c` (`pthread_mutex_t`, removed untrusted relative `dlopen` paths in release, allowed mono IRs), fixed `MacCalibrationAudioRunner` mic validation & fake fallback, fixed `EquiliserHALDriver` hog-mode TOCTOU & null/selector checks, fixed `AccelerateDspKernel` room-tap wrap overflow & stereo balance center unity gain, fixed `CoreAudioSystemEngine` adaptive offsets & `rebindProcessTapIfNeeded`, enforced Ear Health Lock in `EquiliserStore`, stopped skipping Ear Health/AI when per-app switch is off, fixed `MacSparkleUpdater` interval/XML escaping/real date, capped PBKDF2 iterations in `MacPowerModesAndEcosystem`, and aligned `GATEKEEPER_INSTRUCTIONS.txt` + `Version.xcconfig` (`14.2+`).
- **Windows:** `equiliser:install-verified-update` now uses main-process `pendingUpdateInfo.installer` only; restricted URL allowlist to `akarsh-tiwari/Equiliser-pro`; added 300 MiB download cap; validated `shell.openExternal`; fixed LAN `RESTORE_BACKUP` (`parsed.backup`), added `LanStudioServer` auth timeout / connection cap / `rxBuf` cap / PIN lockout; mapped `rmsDbfs`/`peakDbfs` to AI AutoPilot & Ear Health; passed full `exciterMode` (`0..3`); defaulted `useCoreDspV2` to `false`.
- **Safari:** Fixed `iso10GainsDb` → `isoGainsDb` in `content_dsp.js`, validated `sender` on privileged `background.js` messages, added repo-scoped URL allowlist & fetch timeout in `update_checker.mjs` and popup `href` sanitization, added explicit MV3 `content_security_policy` in `manifest.json`, and revoked object URLs in `studio.src.js`.
- **CI & Docs:** Added `core-dsp/**` trigger and `build:apo` to `build-windows.yml`, added `build_core_dsp_mac.sh` before `swift test` in `release.yml`, auto-synced README Downloads anchor in `sync_version.py`, and deduplicated CHANGELOG.

## [1.1.0] - 2026-12-30

### Batch 1 — Android Crash Safety, Security & Asset Cleanup
- **R8 Full Mode + Gson Keep Rules (`app/proguard-rules.pro`):** Added explicit `-keep` and enum `values()`/`valueOf()` rules for all Gson-serialized classes and enums outside `model.**`/`community.**`.
- **Android 15/16 (`targetSdk = 36`) FGS & Mic Compliance:** Blocked forbidden `BOOT_COMPLETED` `mediaPlayback` FGS starts on API 35+, removed `LOCKED_BOOT_COMPLETED`, eliminated illegal background `startService()` fallbacks, passed `fromBackgroundReceiver = true` from Tasker/Wearable callers, and gated opt-in ambient noise `AudioRecord(MIC)` polling strictly to foreground UI (`uiVisibleFlow && screenInteractiveFlow`).
- **Runtime Integrity & KeyStore Encryption:** Enabled real constant-time SHA-256 certificate verification in `RuntimeIntegrityGuard` (debug-safe, 10s dynamic hook/debugger TTL), removed silent plaintext fallback in `EncryptedPreferenceVault` (fail-closed), and purged plaintext `persisted_dsp_shadow_v5` shadow backups from `EquiliserRepository`.
- **Community & Cloud Sync Security:** Prevented Bearer token leakage to `raw.githubusercontent.com`, hardened `validateHttpsEndpoint()` against SSRF bypasses (CGNAT, `0.0.0.0`, IPv6 loopback/mapped/ULA, non-canonical IPv4, userinfo, metadata hosts, DNS resolution at request time), disabled redirects, capped HTTP reads at 1 MiB, isolated credentials per backend, URL-encoded `presetId`, fixed engagement double-counting, and raised minimum PBKDF2 iterations to `100_000`.
- **Manifest Tightening & Cleanup:** Moved internal alarm and widget tap actions to unexported `InternalAlarmReceiver` / `WidgetActionReceiver`, defaulted `externalAutomationEnabled = false` (opt-in), and removed 50 unused screenshots (~29 MB) from `public/assets/aistudio/`.

### Batch 2 — Android Features, Wiring & Resource Leaks
- **16-Band Pro PEQ:** Fixed band index clamping, undo/redo snapshots, band locks, console slots, and `PRO_PEQ_SHORT_LABELS` across `EquiliserViewModel` and `EqualizerBandsSection`.
- **Watch Party & `MediaProjection`:** Enforced API 34+ `FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION` ordering, `MediaProjection.Callback`, `STATE_INITIALIZED` checks, and full socket/track/recorder cleanup.
- **Head Tracking & Floating Mini Pill:** Made `recenter()` thread-safe with deferred capture and NaN/Inf guards; split Floating Mini Pill out of the 60 Hz FFT loop into `pillOverlayJob` with render caching and dynamic `WindowMetrics`/inset drag clamping across rotation.
- **Wiring, Races & Leaks:** Wired `attachGlobalMix`, removed dead synthetic visualizer switch, aligned Cloud Sync passphrase UI check to `>= 8`, fixed `TaskerCommandParser` URI parsing, eliminated cold-start DataStore races, fixed leaks/timeouts/rate limits in `LiteRtAudioClassifier`, `QrEqProCodec`, `LanStudioProtocol`, `InAppUpdateChecker`, `UpdateCheckWorker`, and `CrashReporter`, and hardened all 6 calibration/power engines. Added `Batch2FixesTest.kt`.

### Batch 3 — Shared C++20 SIMD `core-dsp` Audio Engine Fixes
- Fixed swapped **BS2B crossfeed** `gLo`/`gHi` coefficients, reset state, and HRIR preservation across sample-rate changes.
- Added zero-allocation O(1) monotonic-deque **lookahead limiter** peak-hold window (`resetTail()` preserves LUFS history).
- Fixed **`TripleBuffer::peekLatest()`** data race using an atomic seqlock snapshot (acquire/release fences).
- Eliminated **`eq_core_set_sample_rate` / `eq_core_reset`** races via lock-free atomic staging applied on RT block boundaries.
- Hardened **WAV IR parser** against 32-bit overflow, added Blackman-windowed **sinc resampling** for sample-rate mismatches, and phase-aligned convolver **dry/wet delay**.
- Fixed **silence-gate tail drain** (`outPeak` check + `drainAndResetTails()`) and **24-band resonance suppressor** low-frequency bin collapse (sample-rate-aware 1024/2048/4096-pt pre-allocated FFTs). Added 7 targeted regression tests (ASan+UBSan clean).

### Batch 4 — Windows, macOS, Safari, CI & Documentation Parity
- Fixed Windows JS↔C++ parameter mismatches, `Global\`/`Local\` APO shared-memory fallback, elevated `register_apo.ps1` checks, and loopback endpoint-mix labels.
- Fixed macOS `libequiliser_core.dylib` `@rpath` bundling and inside-out signing, `.github/workflows/release.yml` ↔ `notarize_mac.sh` `APPLE_NOTARY_KEY_BASE64` handling, and AUv3 metadata (`0x00010006` / `65542`).
- Tightened Safari CSP (`form-action 'none'`), synced privacy copy, and clearly documented JS/WebAudio fallback mode (no `.wasm` binary bundled).
- Aligned `README.md`, `PRIVACY_POLICY.md`, and `scripts/verify_all.py` with Batch 1–4 runtime behavior.

## [1.0.6] - 2026-12-28

### Batch 4 — Cross-Platform Parity, Packaging & CI Fixes (1.0.6 baseline)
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
