#!/usr/bin/env python3
"""Version-agnostic verifier for Equiliser Pro security, parity, and platform test contracts."""

from pathlib import Path
import re
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[1]
EXPECTED_VERSION = "1.0.3"
EXPECTED_ANDROID_VERSION = "1.0.3"
EXPECTED_ANDROID_VERSION_CODE = 10
EXPECTED_MACOS_BUILD_NUMBER = 6

FORBIDDEN_SIGNING_TOKENS = (
    "EquiliserPro2026!",
    "equiliser_pro_key",
    "EQUILISER_STORE_PASS",
    "EQUILISER_KEY_PASS",
)

FORBIDDEN_README_TOKENS = (
    "100% Free & Open Source",
    "Open-Source Verifiable",
)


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


def verify_security_and_docs() -> None:
    gradle = read("app/build.gradle.kts")
    for token in FORBIDDEN_SIGNING_TOKENS:
        require(token not in gradle, f"Hardcoded signing fallback token found in app/build.gradle.kts: {token}")

    for required_var in ("KEYSTORE_PATH", "KEYSTORE_PASSWORD", "KEY_ALIAS", "KEY_PASSWORD"):
        require(required_var in gradle, f"Missing strict signing env/property lookup {required_var} in app/build.gradle.kts")

    workflows_dir = ROOT / ".github" / "workflows"
    require((workflows_dir / "release.yml").is_file(), "Version-agnostic .github/workflows/release.yml is missing")
    require(not (workflows_dir / "release-v101.yml").exists(), "Legacy .github/workflows/release-v101.yml should be removed")
    for wf_path in sorted(workflows_dir.glob("*.yml")):
        wf_text = wf_path.read_text(encoding="utf-8")
        for token in FORBIDDEN_SIGNING_TOKENS:
            require(token not in wf_text, f"Hardcoded signing token found in {wf_path.name}: {token}")

    readme = read("README.md")
    for forbidden in FORBIDDEN_README_TOKENS:
        require(forbidden not in readme, f"Non-commercial phrasing found in README.md: {forbidden}")
    require(f"v{EXPECTED_ANDROID_VERSION}" in readme or EXPECTED_ANDROID_VERSION in readme, f"README.md does not reference Android {EXPECTED_ANDROID_VERSION}")
    require(f"v{EXPECTED_VERSION}" in readme or EXPECTED_VERSION in readme, f"README.md does not reference {EXPECTED_VERSION}")

    print("PASS Security audit, CI workflow & commercial README checks")


def verify_android() -> None:
    gradle = read("app/build.gradle.kts")
    proguard = read("app/proguard-rules.pro")
    models = read("app/src/main/java/com/equiliser/dsp/model/DspModels.kt")
    tuning = read("app/src/main/java/com/equiliser/dsp/audio/DspTuning.kt")
    biquad = read("app/src/main/java/com/equiliser/dsp/audio/BiquadMath.kt")
    service = read("app/src/main/java/com/equiliser/dsp/service/EquiliserDspService.kt")
    engine = read("app/src/main/java/com/equiliser/dsp/audio/DspEngineManager.kt")
    presets = read("app/src/main/java/com/equiliser/dsp/preset/BuiltInPresets.kt")

    require(
        re.search(rf"\bversionCode\s*=\s*{EXPECTED_ANDROID_VERSION_CODE}\b", gradle) is not None,
        f"Android versionCode must be {EXPECTED_ANDROID_VERSION_CODE}",
    )
    require(
        f'versionName = "{EXPECTED_ANDROID_VERSION}"' in gradle,
        f'Android versionName must be "{EXPECTED_ANDROID_VERSION}"',
    )
    require("-optimizationpasses" in proguard and "-keep " in proguard, "Android R8 rules are missing")
    require(re.search(r"GAIN_RAMP_DURATION_MS\s*=\s*450L", models) is not None, "Android 450ms gain ramp is missing")
    require(
        re.search(r"AUTO_PRESET_STABILITY_MS\s*=\s*3_000L", tuning) is not None,
        "Android 3.0s Auto Mode stability gate is missing",
    )
    require("LIMITER_THRESHOLD_DBFS = -0.5f" in models, "Android -0.5 dBFS Volume Guard ceiling is missing")
    require("perceptualMidbandGainDb" in biquad, "Android unity-gain perceptual midband staging is missing")
    require("OnModeChangedListener" in service, "Android AudioManager.OnModeChangedListener call priority detection is missing")
    require(
        "preCallMusicSnapshot" in engine and "detectVoiceCallActive" in engine,
        "Android DspEngineManager call clarity activation/restoration is missing",
    )
    require(
        (ROOT / "app/src/main/assets/equiliser_audio_ai_v103.tflite").is_file(),
        "Android LiteRT v1.0.3 offline model asset is missing",
    )
    require("LiteRtAudioClassifier" in read("app/src/main/java/com/equiliser/dsp/EquiliserApp.kt"), "Android LiteRT AI adaptive integration missing")

    for speaker_id in ("speaker_unified", "speaker_home_theater", "speaker_party", "speaker_small_clarity"):
        require(f'id = "{speaker_id}"' in presets, f"Android speaker preset {speaker_id} is missing")

    print(f"PASS Android v{EXPECTED_ANDROID_VERSION} source checks")


def verify_macos() -> None:
    for directory in ("EquiliserMac", "macos"):
        xcconfig = read(f"{directory}/Resources/Version.xcconfig")
        info_plist = read(f"{directory}/Resources/Info.plist")
        sources = "\n".join(
            path.read_text(encoding="utf-8")
            for path in sorted((ROOT / directory / "Sources").rglob("*.swift"))
        )

        require(f"MARKETING_VERSION = {EXPECTED_VERSION}" in xcconfig, f"{directory} marketing version is not {EXPECTED_VERSION}")
        require(f"CURRENT_PROJECT_VERSION = {EXPECTED_MACOS_BUILD_NUMBER}" in xcconfig, f"{directory} build number is not {EXPECTED_MACOS_BUILD_NUMBER}")
        require(f"<string>{EXPECTED_VERSION}</string>" in info_plist, f"{directory} Info.plist lacks {EXPECTED_VERSION}")
        require("MenuBarExtra(" in sources, f"{directory} Menu Bar app integration is missing")
        for speaker_id in ("speaker_unified", "speaker_home_theater", "speaker_party", "speaker_small_clarity"):
            require(speaker_id in sources, f"{directory} missing speaker preset {speaker_id}")

    run_test(["python3", "macos/scripts/verify_macos_sources.py"], ".")
    print(f"PASS macOS v{EXPECTED_VERSION} source checks (EquiliserMac and macos)")


def verify_windows() -> None:
    package = read("windows/package.json")
    wasapi = read("windows/native/wasapi_dsp.cc")
    require(re.search(rf'"version"\s*:\s*"{re.escape(EXPECTED_VERSION)}"', package) is not None, f'Windows package version must be "{EXPECTED_VERSION}"')
    require("mbcEnabled" in wasapi, "Windows native WASAPI DSP missing mbcEnabled support")
    print(f"PASS Windows v{EXPECTED_VERSION} source checks")
    run_test(["node", "--test"], "windows")


def verify_safari() -> None:
    for rel in ("safari/manifest.json", "safari/extension/manifest.json"):
        manifest = read(rel)
        require(re.search(rf'"version"\s*:\s*"{re.escape(EXPECTED_VERSION)}"', manifest) is not None, f'{rel} version must be "{EXPECTED_VERSION}"')
    print(f"PASS Safari v{EXPECTED_VERSION} manifest checks")
    run_test(["node", "--test"], "safari")


def main() -> int:
    try:
        verify_security_and_docs()
        verify_android()
        verify_macos()
        verify_windows()
        verify_safari()
    except (AssertionError, OSError) as error:
        print(f"FAIL: {error}", file=sys.stderr)
        return 1

    print(f"PASS All Equiliser Pro v{EXPECTED_VERSION} cross-platform checks")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
