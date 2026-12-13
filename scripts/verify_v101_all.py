#!/usr/bin/env python3
"""Verify the Equiliser Pro v1.0.1 source contracts and platform tests."""

from pathlib import Path
import re
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[1]


def read(relative_path: str) -> str:
    path = ROOT / relative_path
    if not path.is_file():
        raise AssertionError(f"Required file is missing: {relative_path}")
    return path.read_text(encoding="utf-8")


def require(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)


def run_test(command: list[str], cwd: str) -> None:
    print(f"==> {' '.join(command)} ({cwd})", flush=True)
    result = subprocess.run(
        command,
        cwd=ROOT / cwd,
        check=False,
        text=True,
        capture_output=True,
    )
    if result.stdout:
        print(result.stdout, end="")
    if result.stderr:
        print(result.stderr, end="", file=sys.stderr)
    require(result.returncode == 0, f"{' '.join(command)} failed in {cwd}")


def verify_android() -> None:
    gradle = read("app/build.gradle.kts")
    proguard = read("app/proguard-rules.pro")
    models = read("app/src/main/java/com/equiliser/dsp/model/DspModels.kt")
    tuning = read("app/src/main/java/com/equiliser/dsp/audio/DspTuning.kt")
    presets = read("app/src/main/java/com/equiliser/dsp/preset/BuiltInPresets.kt")
    require(re.search(r"\bversionCode\s*=\s*8\b", gradle) is not None, "Android versionCode must be 8")
    require('versionName = "1.0.1"' in gradle, 'Android versionName must be "1.0.1"')
    require("-optimizationpasses" in proguard and "-keep " in proguard, "Android R8 rules are missing")
    require(re.search(r"GAIN_RAMP_DURATION_MS\s*=\s*450L", models) is not None, "Android 450ms gain ramp is missing")
    require(
        re.search(r"AUTO_PRESET_STABILITY_MS\s*=\s*3_000L", tuning) is not None,
        "Android 3.0s Auto Mode stability gate is missing",
    )
    require("LIMITER_THRESHOLD_DBFS = -0.5f" in models, "Android -0.5 dBFS Volume Guard ceiling is missing")
    require("Home Theater" in presets, "Android Home Theater preset is missing")
    require("Party Speaker" in presets, "Android Party Speaker preset is missing")
    require(
        'id = "speaker_small_clarity"' in presets and "Speaker Clarity" in presets,
        "Android Small Speaker Clarity preset is missing",
    )
    print("PASS Android v1.0.1 source checks")


def verify_macos() -> None:
    for directory in ("EquiliserMac", "macos"):
        xcconfig = read(f"{directory}/Resources/Version.xcconfig")
        info_plist = read(f"{directory}/Resources/Info.plist")
        sources = "\n".join(
            path.read_text(encoding="utf-8")
            for path in sorted((ROOT / directory / "Sources").rglob("*.swift"))
        )

        require("MARKETING_VERSION = 1.0.1" in xcconfig, f"{directory} marketing version is not 1.0.1")
        require("<string>1.0.1</string>" in info_plist, f"{directory} Info.plist lacks the 1.0.1 version tag")
        require("crossfadeDurationSec: Double = 0.650" in sources, f"{directory} 650ms DSP ramp is missing")
        require("MenuBarExtra(" in sources, f"{directory} Menu Bar app integration is missing")
        require(
            "Home Theater" in sources and "Party Speaker" in sources and "Small Speaker Clarity" in sources,
            f"{directory} speaker presets are incomplete",
        )

        if directory == "EquiliserMac":
            require("smartAutoStabilityDurationSec: TimeInterval = 4.0" in sources, "EquiliserMac 4.0s Smart Auto gate is missing")
            require(
                "persistConfig()" in sources and "dspEngine.applyConfig(config" in sources,
                "EquiliserMac background DSP persistence is missing",
            )
            require(
                "configureDynamicsUnit(limiterEnabled:" in sources
                and "limiterEnabled: Bool = true" in sources
                and "Volume Guard (-0.5 dBFS true peak)" in sources,
                "EquiliserMac Volume Guard limiter is missing",
            )
        else:
            require("smartAutoStabilityDurationSec: Double = 4.0" in sources, "macOS 4.0s Smart Auto gate is missing")
            require(
                "applicationShouldTerminateAfterLastWindowClosed" in sources and "persistAndSync" in sources,
                "macOS Menu Bar background persistence is missing",
            )
            require("outputGainRampTotalFrames" in sources, "macOS sample-buffer ramp implementation is missing")
            require("limiterCeilingDbfs: Double = -0.5" in sources, "macOS -0.5 dBFS limiter ceiling is missing")
            require("limiterAttackSec: Double = 0.005" in sources, "macOS limiter attack configuration is missing")

    print("PASS macOS source checks (EquiliserMac and macos)")


def verify_windows() -> None:
    package = read("windows/package.json")
    require(re.search(r'"version"\s*:\s*"1\.0\.1"', package) is not None, 'Windows package version must be "1.0.1"')
    print("PASS Windows package version")
    run_test(["node", "--test"], "windows")


def verify_safari() -> None:
    manifest = read("safari/manifest.json")
    require(re.search(r'"version"\s*:\s*"1\.0\.1"', manifest) is not None, 'Safari manifest version must be "1.0.1"')
    print("PASS Safari manifest version")
    run_test(["node", "--test"], "safari")


def main() -> int:
    try:
        verify_android()
        verify_macos()
        verify_windows()
        verify_safari()
    except (AssertionError, OSError) as error:
        print(f"FAIL: {error}", file=sys.stderr)
        return 1

    print("PASS All Equiliser Pro v1.0.1 checks")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
