# Equiliser Pro — Privacy Policy & Cross-Platform Data Safety Disclosure

**Effective Date:** December 6, 2026  
**Identifiers:** `com.equiliser.dsp` (Android) · `com.equiliser.dsp.mac` (macOS) · `com.equiliser.dsp.windows` (Windows) · `com.equiliser.dsp.safari` (Safari)  
**Repository:** [akarsh-tiwari/Equiliser](https://github.com/akarsh-tiwari/Equiliser)

---

## 1. Zero Data Collection & Zero Network Access

Equiliser Pro is engineered across **macOS, Windows, Android, and Safari** as an **offline-first, privacy-respecting audio DSP engine**:

- **Zero Network Telemetry:** Android excludes `android.permission.INTERNET` and `ACCESS_NETWORK_STATE`; macOS, Windows, and Safari perform 100% of audio DSP, FFT visualization, and Smart Auto Preset classification locally in real-time RAM. No audio buffers, analytics, crash logs, or user data are ever sent to any server.
- **Zero Disk Audio Recording:** Equiliser Pro never writes captured system or call audio to disk.
- **Zero Third-Party Trackers or Ad SDKs:** No advertising libraries, analytics trackers, or external cloud SDKs are bundled on any platform.

## 2. macOS Privacy & System Audio Indicator Dot (`com.equiliser.dsp.mac`)

- **Why "System Audio Recording Only" Permission Is Requested (`NSAudioCaptureUsageDescription`):** Apple's native macOS 14.2+ **CoreAudio Process Tap** (`CATapDescription`) routes system playback through our 64-bit `vDSP` engine without forcing you to install third-party virtual audio drivers (such as BlackHole).
- **Zero Microphone Access:** Equiliser Pro intentionally omits `NSMicrophoneUsageDescription` and never activates or reads your microphone.
- **Why the macOS Status Bar Indicator Dot Appears:** The small indicator dot next to the macOS clock / Control Center is an automatic Apple system badge shown whenever a CoreAudio Process Tap is actively enhancing audio—it is **not** microphone recording. When playback pauses for **15 seconds**, Smart Auto-Idle Sleep automatically detaches the tap so the indicator dot disappears and CPU drops to `0.0%`.

## 3. How Android Permissions Are Used Locally On-Device

Every Android permission declared in `AndroidManifest.xml` exists strictly to drive local real-time audio processing and optional visualizers:

| Permission | Purpose | Stored / Shared Off-Device? |
|---|---|---|
| `MODIFY_AUDIO_SETTINGS` | Attaches Android's hardware `DynamicsProcessing`, `Equalizer`, and `LoudnessEnhancer` DSP stages to media & call sessions. | **No** |
| `RECORD_AUDIO` | Used **only** when you opt into the real-time visualizer or reactive edge glow to read transient FFT frequency magnitudes via `android.media.audiofx.Visualizer`. Zero microphone recording or audio file writing occurs. | **No** |
| `SYSTEM_ALERT_WINDOW` | Optional permission to render non-touch-blocking 4-sided reactive edge lighting above music apps during active playback (detaches automatically on pause). | **No** |
| `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Keeps active DSP filters alive during background media or VoIP playback when configured by the user. | **No** |
| `BLUETOOTH_CONNECT` | Reads the connected audio device name (e.g., headphone model) locally to auto-switch EQ profiles per device. | **No** |
| `RECEIVE_BOOT_COMPLETED` / `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Optional user controls to keep background DSP alive across reboots or Doze sleep. | **No** |

## 3. Call Clarity & Voice Communication Processing

When you explicitly enable **Call Clarity & Voice Boost Mode**, Equiliser Pro listens solely for system `AudioManager` communication mode transitions (`MODE_IN_COMMUNICATION` / `MODE_IN_CALL`) and applies real-time hardware `DynamicsProcessing` / `AudioEffect` EQ curves locally in memory. **Equiliser Pro never records, intercepts, stores, or transmits phone or VoIP call audio.**

## 4. Encrypted Local Storage (`AndroidKeyStore` AES-256-GCM)

All custom EQ presets, per-device profile mappings, and user preferences are stored locally in Android Jetpack DataStore encrypted with **AES-256-GCM** using a hardware-backed secret key stored inside the device's `AndroidKeyStore`.

---

## 5. Google Play Data Safety Form Summary

- **Does your app collect or share any required user data types?** **No**
- **Is all data encrypted in transit?** Not applicable (zero network access; no data leaves the device)
- **Can users request data deletion?** Users can clear app data or delete individual custom presets in-app at any time.
