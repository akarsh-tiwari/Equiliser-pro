# Equiliser Pro — Privacy Policy & Cross-Platform Data Safety Disclosure

**Effective Date:** December 30, 2026  
**Version:** `1.1.6`  
**Identifiers:** `com.equiliser.dsp` (Android) · `com.equiliser.dsp.mac` (macOS) · `com.equiliser.dsp.windows` (Windows) · `com.equiliser.dsp.safari` (Safari)  
**Repository:** [akarsh-tiwari/Equiliser-pro](https://github.com/akarsh-tiwari/Equiliser-pro)

---

## 1. Offline-First DSP & Zero Telemetry

Equiliser Pro is engineered across **macOS, Windows, Android, and Safari** as an **offline-first, privacy-respecting audio DSP engine**:

- **Zero Ad SDKs, Trackers, or Analytics:** No advertising libraries, behavioral analytics, crash-reporting trackers, or hidden background telemetry are bundled on any platform.
- **100% On-Device Audio Processing:** All parametric EQ, multiband compression, spatial virtualization, FFT visualization, Smart Auto Preset classification, and Neural Sound EQ run locally in volatile memory (RAM).
- **Zero Audio Recording to Disk or Cloud:** Equiliser Pro never records, saves, encodes, or transmits microphone audio, system playback audio, or phone/VoIP call audio.

---

## 2. Opt-In Microphone Calibration & RAM-Only Ambient Noise Detection

Microphone access is **strictly opt-in** and never activated without an explicit user action:

- **Opt-In Acoustic Room / Headphone Calibration:** When you explicitly launch the Acoustic Calibration wizard (Android `RECORD_AUDIO` or macOS `NSMicrophoneUsageDescription`), Equiliser Pro captures a short local logarithmic sweep strictly in volatile RAM to compute a corrective parametric EQ curve. Raw samples are discarded immediately after calculation and are **never written to storage or transmitted over any network**.
- **RAM-Only Ambient Noise Detection:** When you explicitly enable Adaptive Ambient Noise Compensation, Equiliser Pro measures transient acoustic noise floor energy (RMS / FFT magnitudes) strictly in volatile RAM to adjust loudness compensation in real time. Zero voice speech is recorded, transcribed, stored, or uploaded.
- **Graceful Degradation:** Declining microphone permission disables only live FFT/mic-based calibration and ambient noise sensing; all core 64-bit DSP, EQ presets, AutoEQ profiles, and synthetic reactive visuals continue operating normally.

---

## 3. Optional Network Features & Encrypted Cloud Sync

Network permissions (`INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`) are used **strictly on explicit user request** for optional utility features:

1. **Optional Encrypted Cloud Sync (AES-256-GCM):** If you explicitly configure a cloud sync backend (GitHub Gist, WebDAV, or custom HTTPS endpoint) and supply a passphrase, your EQ presets and settings are encrypted client-side with **AES-256-GCM** (PBKDF2-derived key, v2 envelope AAD `"equiliser-pro-sync-v2"`) before upload. Credentials are stored locally inside hardware-backed `AndroidKeyStore` / OS keychain. If unconfigured, zero sync traffic occurs. *(Roadmap note: metadata-AAD binding for envelope headers is planned as a coordinated cross-platform **v3 envelope** upgrade so Android, macOS, Windows, and Safari maintain 100% cross-platform decryption compatibility.)*
2. **Community Presets Hub:** Fetches public community preset catalogs over HTTPS only when you browse or refresh the Community tab (with local offline fallback cache).
3. **LAN Studio Remote Control:** Optional local-Wi-Fi WebSocket bridge between your own devices on your private LAN (`ACCESS_WIFI_STATE` / `CHANGE_WIFI_MULTICAST_STATE`). No external relay servers are used.
4. **In-App Update Checker & Desktop Auto-Updaters:**
   - **Android:** Queries the official GitHub Releases JSON API (`https://api.github.com/repos/akarsh-tiwari/Equiliser-pro/releases/latest`) and `SHA256SUMS.txt` only when enabled or when you tap **Check Updates**. Users can download verified APKs directly inside the app (`REQUEST_INSTALL_PACKAGES` + `FileProvider`), strictly scoped to HTTPS on `akarsh-tiwari/Equiliser-pro` with mandatory SHA-256 checksum, package-name, anti-downgrade, and signing-certificate verification before invoking Android's system Package Installer. Zero Dynamic Code Loading and zero silent background installs.
   - **macOS (Sparkle) & Windows (NSIS/MSI):** Optional update checks against official GitHub Releases with mandatory SHA-256 checksum verification before launching any installer.

---

## 4. Platform-Specific Audio Driver & Permission Disclosures

### 4.1 macOS (`com.equiliser.dsp.mac`)

- **CoreAudio Process Tap (`NSAudioCaptureUsageDescription`) & HAL Virtual Audio Driver (`EquiliserVirtualAudio.driver`):** Processes system audio playback locally in real time without uploading audio buffers. When playback pauses, the M4 silence-gate idles DSP processing to near `0.0%` CPU and detaches inactive taps.
- **Opt-In Microphone (`NSMicrophoneUsageDescription`):** Used exclusively when you explicitly run Room/Headphone Microphone Calibration or RAM-only Ambient Noise Detection.
- **AUv3 Audio Unit (`EquiliserAUv3`):** Runs inside sandboxed macOS DAWs/hosts with zero network access and real-time-safe in-memory processing.

### 4.2 Windows (`com.equiliser.dsp.windows`)

- **WASAPI Loopback Engine:** Captures the shared Windows **endpoint output mix** locally in RAM (not per-app PCM interception) with zero disk recording or telemetry. Per-app controls manage session volume and executable-based preset switching.
- **Optional Windows Audio Processing Object (`EquiliserProAPO.dll`):** Uses lock-free `Global\EquiliserProApoShmV1` shared memory (with `Local\` fallback when non-elevated) and zero telemetry. Endpoint `FxProperties` binding requires a signed APO driver/INF package.

### 4.3 Safari (`com.equiliser.dsp.safari`)

- **Local Web Audio Engine (JS Fallback):** Processes media locally in browser RAM (`dsp_core.mjs`); no compiled `.wasm` binary is currently bundled in the release zip.
- **Standalone Studio (`studio/index.html`):** Runs strictly offline (`connect-src 'none'`) with zero microphone access and zero network requests.
- **Safari Extension:** Microphone calibration is strictly opt-in (5s local sweep only); GitHub Release update checks and optional AES-256-GCM cloud sync run only when enabled or triggered by the user.

### 4.4 Android (`com.equiliser.dsp`) — Optional Permissions & Graceful Degradation

Every Android permission declared in `AndroidManifest.xml` exists strictly for local DSP or explicitly opt-in features:

| Permission | Required? | Purpose & Graceful Degradation When Denied | Off-Device? |
|---|---|---|---|
| `MODIFY_AUDIO_SETTINGS` | Core | Attaches hardware `DynamicsProcessing`, `Equalizer`, and `LoudnessEnhancer` DSP stages to local media/call sessions. | **No** |
| `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Core | Keeps active DSP filters alive during background media or VoIP playback (`mediaPlayback|mediaProjection` FGS types). | **No** |
| `FOREGROUND_SERVICE_MICROPHONE` | Strictly Optional | Activated solely when the user explicitly taps **ON AIR** in **Pro Live Mic Mode** with `RECORD_AUDIO` granted for RAM-only real-time vocal passthrough with zero recording, disk storage, or upload. Never activated passively in the background. | **No** |
| `RECORD_AUDIO` | Optional | Live FFT visualization, opt-in Mic Calibration sweep (**foregrounded only**), and RAM-only Ambient Noise Detection. **When denied:** core DSP works normally with synthetic beat-reactive fallback visuals. | **No** |
| `SYSTEM_ALERT_WINDOW` | Strictly Optional | Non-touch-blocking Outside-App Edge Glow and optional Floating Mini EQ Pill. Requested only after an explicit rationale dialog. **When denied:** gracefully degrades to in-app Edge Glow and in-app controls. | **No** |
| `PACKAGE_USAGE_STATS` | Strictly Optional | Automatic Per-App EQ preset switching based on the active foreground media/game app. Requested only after an explicit rationale dialog. **When denied:** gracefully degrades to manual preset selection and active audio-session detection. | **No** |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Strictly Optional | Helps prevent aggressive OEM Doze termination when Permanent Background Mode is enabled. Requested only after an explicit rationale dialog. **When denied:** gracefully degrades to the standard `mediaPlayback` foreground service. | **No** |
| `BLUETOOTH_CONNECT` | Optional | Reads locally connected audio device names to auto-switch per-device EQ profiles. | **No** |
| `READ_PHONE_STATE` | Optional | Detects active cellular/VoIP call state for Call Clarity EQ switching with zero call recording. | **No** |
| `INTERNET` / `ACCESS_NETWORK_STATE` | Optional | Used strictly when user invokes Community Presets, optional encrypted Cloud Sync, or In-App Update Checker. | Optional user-initiated HTTPS only |

---

## 5. Call Clarity & Voice Communication Processing

When you explicitly enable **Call Clarity & Voice Boost Mode**, Equiliser Pro observes system `AudioManager` communication mode transitions (`MODE_IN_COMMUNICATION` / `MODE_IN_CALL`) and applies real-time hardware EQ curves locally in memory. **Equiliser Pro never records, intercepts, stores, or transmits phone or VoIP call audio.**

---

## 6. Local Encryption at Rest

Custom EQ presets, per-device profile mappings, and optional user-supplied cloud sync tokens are encrypted locally with **AES-256-GCM** using a hardware-backed key in `AndroidKeyStore` (Android) or OS-protected local storage. No plaintext shadow backup (`SHADOW_BACKUP_JSON`) is written to DataStore preferences. External automation broadcasts (`TaskerAutomationReceiver`) are disabled by default (`externalAutomationEnabled = false`) and strictly opt-in.

---

## 7. Google Play Data Safety Form Summary

- **Does your app collect or share user data with third parties?** **No** (zero telemetry, zero ad SDKs, zero analytics).
- **Optional user-initiated data sync:** Users may optionally back up encrypted EQ presets (client-side AES-256-GCM) to their own chosen GitHub Gist or WebDAV server; no developer-operated user data server collects personal data.
- **Is optional network traffic encrypted in transit?** **Yes** (HTTPS/TLS enforced for GitHub Releases, Community Presets, and Cloud Sync endpoints).
- **Can users delete their data?** Users can delete individual presets, revoke cloud sync credentials, or clear app data at any time.
