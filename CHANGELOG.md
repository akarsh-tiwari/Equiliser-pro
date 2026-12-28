# Changelog

All notable changes to **Equiliser Pro** are documented in this file. The root `VERSION` file is the single source of truth across Android, macOS, Windows, and Safari.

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
