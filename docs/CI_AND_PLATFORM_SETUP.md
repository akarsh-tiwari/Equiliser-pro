# Equiliser Pro — Cross-Platform CI & Build Setup Reference

This document preserves the verified CI/CD configuration, SDK compatibility rules, and DSP/testing guardrails established across Parts 0–2 so every future phase stays green across all 6 CI jobs on the first push.

## 1. Verified GitHub Actions Matrix (`.github/workflows/ci.yml`)

| Job | Runner | Toolchain | Gate |
| --- | --- | --- | --- |
| `verify` | `ubuntu-latest` | Python 3.12, Node 22 | `python3 scripts/sync_version.py --check` + `python3 scripts/verify_all.py` |
| `core-dsp` | `ubuntu-latest` | CMake, C++20 GCC/Clang | Builds `libequiliser_core` shared/static + runs all 19 CTest unit tests |
| `android` | `ubuntu-latest` | JDK 17 (Temurin), Gradle 8.13 | `./gradlew --no-daemon testDebugUnitTest assembleDebug` |
| `macos` | `macos-15` (arm64) | CMake + Accelerate, SwiftPM 5.9+, Python 3.12 | `build_core_dsp_mac.sh`, `verify_macos_sources.py`, `swift build`, `swift test` |
| `windows` | `windows-latest` | Node 22, Python 3.12, MSVC C++20 | `npm install`, `npm run build:native` (`node-gyp`), `npm run build:apo`, `npm test` (32 tests) |
| `safari` | `ubuntu-latest` | Node 22 | `node --test` (34 tests), `node safari/scripts/build_safari.mjs` |

## 2. Single-Source-of-Truth Versioning

- Root `VERSION` file (currently `1.1.1`) controls all 4 platforms, `core-dsp/CMakeLists.txt`, and `core-dsp/include/equiliser_core.h`.
- Run `python3 scripts/sync_version.py --check` before every commit/push.
- Never hardcode stale version strings (`1.0.2`, etc.) in manifests, plists, or test fixtures.

## 3. macOS 15 / Apple Silicon (Xcode 16+) Rules

1. **OS Workgroup Interop (`AUDIO_WORKGROUP`):**
   - `os_workgroup_join`, `os_workgroup_leave`, and `os_workgroup_join_token_s` are unavailable to Swift on macOS 15 SDK.
   - Always call `<os/workgroup.h>` through the pure C target `macos/Sources/CEquiliserAtomics/` (`EqWorkgroupToken`, `eq_workgroup_join`, `eq_workgroup_leave`) with `_Static_assert` checks on token size and alignment.
2. **SwiftPM Module Boundaries (`EquiliserCore` vs `EquiliserMac`):**
   - Keep shared DSP, models, and presets in `EquiliserCore`; keep AppKit/SwiftUI UI and app entrypoint in `EquiliserMac`.
   - Every `public struct` and `public class` in `EquiliserCore` must declare an explicit `public init(...)` because synthesized memberwise initializers are `internal`.
   - Avoid `@Observable` and `@State ` in macOS Swift files (`macos/scripts/verify_macos_sources.py` enforces CommandLineTools compatibility via `ObservableObject` / `@StateObject`).
3. **Real-Time Audio Thread Safety:**
   - Zero `malloc`, zero blocking `NSLock`, and zero Obj-C/ARC messaging inside `IOProc` or `AccelerateDspKernel.processStereoInPlace`.
   - Use C11 atomics (`CEquiliserAtomics`) and `os_unfair_lock_trylock` for parameter handoff.
4. **In-Place DSP Unit Tests:**
   - Because `processStereoInPlace` overwrites input buffers in-place, always re-zero silence input buffers before each loop iteration so prior IIR/limiter tails are never fed back as input.

## 4. Shared C++20 SIMD DSP Core (`core-dsp/`) Rules

- Compile cleanly with `-Wall -Wextra -Wpedantic -fno-exceptions -fno-rtti` on GCC, Clang (Linux/macOS), and `/W4 /permissive- /GR-` on MSVC.
- Zero heap allocations during `eq_core_process_planar_f64` / `eq_core_process_planar_f32` / interleaved calls; use lock-free triple buffers for parameter/IR/HRIR swaps.
- Windowed-sinc fractional-delay filters (such as parametric HRTF synthesis in `convolver_and_spatial.hpp`) must center their Hann window locally around each ear's delay (`tL`/`tR`), never at the global buffer midpoint.
- Keep `libequiliser_core` behind feature flags (`useCoreDspV2 = false` by default) on Android, macOS, Windows, and Safari until explicitly switched on.

## 5. Android, Windows & Safari CI Rules

- **Android:** Never put `android:debuggable="false"` in `AndroidManifest.xml`; configure debuggability via Gradle `buildTypes`. Keep NDK `externalNativeBuild` conditional in `app/build.gradle.kts` so CI builds without NDK preinstalled still succeed cleanly.
- **Windows:** Keep `windows/binding.gyp` C++20 clean for `node-gyp` on `windows-latest` and keep all 12 `node --test` suites passing.
- **Safari:** Keep Manifest V3 valid and all 18 `node --test` suites (including `core_dsp_wasm_bridge.test.mjs`) passing.

## 6. Pre-Push Checklist

Always run before pushing:
```bash
python3 scripts/sync_version.py --check
python3 scripts/verify_all.py
```
