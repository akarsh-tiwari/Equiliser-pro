#!/usr/bin/env python3
"""Version-agnostic verifier for Equiliser Pro security, parity, and platform test contracts."""

from pathlib import Path
import re
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[1]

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


def read_expected_version() -> str:
    version = read("VERSION").strip()
    require(re.match(r"^\d+\.\d+\.\d+$", version) is not None, f"Invalid root VERSION format: {version!r}")
    return version


def read_macos_build_number() -> str:
    xcconfig = read("macos/Resources/Version.xcconfig")
    match = re.search(r"CURRENT_PROJECT_VERSION\s*=\s*(\d+)", xcconfig)
    require(match is not None, "Missing CURRENT_PROJECT_VERSION in macos/Resources/Version.xcconfig")
    return match.group(1)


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


def verify_security_and_docs(expected_version: str) -> None:
    require((ROOT / "VERSION").is_file(), "Root VERSION file is missing")
    require((ROOT / "ROADMAP_V2.md").is_file(), "Root ROADMAP_V2.md file is missing")

    run_test(["python3", "scripts/sync_version.py", "--check"], ".")

    gradle = read("app/build.gradle.kts")
    for token in FORBIDDEN_SIGNING_TOKENS:
        require(token not in gradle, f"Hardcoded signing fallback token found in app/build.gradle.kts: {token}")

    for required_var in ("KEYSTORE_PATH", "KEYSTORE_PASSWORD", "KEY_ALIAS", "KEY_PASSWORD"):
        require(required_var in gradle, f"Missing strict signing env/property lookup {required_var} in app/build.gradle.kts")

    manifest = read("app/src/main/AndroidManifest.xml")
    manifest_no_comments = re.sub(r"<!--.*?-->", "", manifest, flags=re.DOTALL)
    require('android:debuggable="false"' not in manifest_no_comments, "AndroidManifest.xml must not hardcode android:debuggable=\"false\"")
    require("READ_EXTERNAL_STORAGE" not in manifest_no_comments, "AndroidManifest.xml must not request broad READ_EXTERNAL_STORAGE")
    if "REQUEST_INSTALL_PACKAGES" in manifest_no_comments:
        updater_kt = read("app/src/main/java/com/equiliser/dsp/update/InAppUpdateChecker.kt")
        file_paths_xml = read("app/src/main/res/xml/file_paths.xml")
        require("verifyDownloadedApkArchive" in updater_kt and "REPO_PATH_PREFIX" in updater_kt,
                "REQUEST_INSTALL_PACKAGES requires repo-scoped HTTPS + SHA-256 + signing cert verification in InAppUpdateChecker.kt")
        require("FileProvider" in updater_kt and 'path="updates/"' in file_paths_xml,
                "REQUEST_INSTALL_PACKAGES requires FileProvider apk_updates path in file_paths.xml")

    privacy = read("PRIVACY_POLICY.md")
    require("Opt-In Microphone Calibration" in privacy or "opt-in" in privacy.lower(), "PRIVACY_POLICY.md must disclose opt-in mic calibration")
    require("RAM-Only Ambient Noise" in privacy or "ram-only" in privacy.lower(), "PRIVACY_POLICY.md must disclose RAM-only ambient noise detection")
    require("Cloud Sync" in privacy and "AES-256-GCM" in privacy, "PRIVACY_POLICY.md must disclose optional AES-256-GCM cloud sync")
    require(not (ROOT / "releases" / "v1.0.1.md").exists(), "Legacy releases/v1.0.1.md must be removed")

    workflows_dir = ROOT / ".github" / "workflows"
    require((workflows_dir / "ci.yml").is_file(), ".github/workflows/ci.yml is missing")
    require((workflows_dir / "release.yml").is_file(), "Version-agnostic .github/workflows/release.yml is missing")
    require(not (workflows_dir / "release-v101.yml").exists(), "Legacy .github/workflows/release-v101.yml should be removed")
    ci_yml = read(".github/workflows/ci.yml")
    release_yml = read(".github/workflows/release.yml")
    notarize_sh = read("macos/scripts/notarize_mac.sh")
    require("equiliser_audio_qa_benchmarks" in ci_yml, "ci.yml must run equiliser_audio_qa_benchmarks")
    require("equiliser_audio_qa_benchmarks" in release_yml and "sha256sum -c SHA256SUMS.txt" in release_yml,
            "release.yml must run Audio QA gate and verify SHA256SUMS.txt")
    require("APPLE_NOTARY_KEY_BASE64" in release_yml and "APPLE_NOTARY_KEY_BASE64" in notarize_sh,
            "release.yml and notarize_mac.sh must consistently use APPLE_NOTARY_KEY_BASE64")
    require("APPLE_NOTARY_KEY_PATH:" not in release_yml,
            "release.yml must not pass mismatched APPLE_NOTARY_KEY_PATH secret")
    require("base64 --decode" in notarize_sh and 'if [[ ! -s "${TEMP_KEY_FILE}" ]]' in notarize_sh,
            "notarize_mac.sh must validate decoded APPLE_NOTARY_KEY_BASE64 key file")
    require(not (ROOT / "public" / "assets" / "aistudio").exists(),
            "Bloated public/assets/aistudio directory must not exist")
    for wf_path in sorted(workflows_dir.glob("*.yml")):
        wf_text = wf_path.read_text(encoding="utf-8")
        for token in FORBIDDEN_SIGNING_TOKENS:
            require(token not in wf_text, f"Hardcoded signing token found in {wf_path.name}: {token}")

    readme = read("README.md")
    for forbidden in FORBIDDEN_README_TOKENS:
        require(forbidden not in readme, f"Non-commercial phrasing found in README.md: {forbidden}")
    require(f"v{expected_version}" in readme or expected_version in readme, f"README.md does not reference {expected_version}")

    print("PASS Security audit, Play compliance, CI workflow & commercial README checks")


def verify_android(expected_version: str) -> None:
    gradle = read("app/build.gradle.kts")
    proguard = read("app/proguard-rules.pro")
    models = read("app/src/main/java/com/equiliser/dsp/model/DspModels.kt")
    tuning = read("app/src/main/java/com/equiliser/dsp/audio/DspTuning.kt")
    biquad = read("app/src/main/java/com/equiliser/dsp/audio/BiquadMath.kt")
    service = read("app/src/main/java/com/equiliser/dsp/service/EquiliserDspService.kt")
    engine = read("app/src/main/java/com/equiliser/dsp/audio/DspEngineManager.kt")
    presets = read("app/src/main/java/com/equiliser/dsp/preset/BuiltInPresets.kt")

    vc_match = re.search(r"\bversionCode\s*=\s*(\d+)\b", gradle)
    require(vc_match is not None and int(vc_match.group(1)) >= 11, "Android versionCode must be >= 11")
    require(
        f'versionName = "{expected_version}"' in gradle,
        f'Android versionName must be "{expected_version}"',
    )
    require("-optimizationpasses" in proguard and "-keep " in proguard, "Android R8 rules are missing")
    require("@com.google.gson.annotations.SerializedName" in proguard and "com.equiliser.dsp.model.**" in proguard,
            "Android R8 keep rules must preserve Gson @SerializedName and com.equiliser.dsp.model.**")
    repo_kt = read("app/src/main/java/com/equiliser/dsp/data/EquiliserRepository.kt")
    require("prefs[Keys.SHADOW_BACKUP_JSON] =" not in repo_kt,
            "EquiliserRepository.kt must not write plaintext SHADOW_BACKUP_JSON backup")
    require("externalAutomationEnabled: Boolean = false" in models,
            "externalAutomationEnabled must default to false (opt-in)")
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
        (ROOT / "app/src/main/assets/equiliser_audio_ai_v200.tflite").is_file(),
        "Android LiteRT v2.0 multi-head offline audio AI model asset is missing",
    )
    require("LiteRtAudioClassifier" in read("app/src/main/java/com/equiliser/dsp/EquiliserApp.kt"), "Android LiteRT AI adaptive integration missing")
    for rel in (
        "app/src/main/java/com/equiliser/dsp/audio/AiProfileIsolationStore.kt",
        "app/src/main/java/com/equiliser/dsp/audio/StudioAiAudioModules.kt",
        "app/src/main/java/com/equiliser/dsp/audio/dsp/eq/EqStageProcessor.kt",
        "app/src/main/java/com/equiliser/dsp/audio/dsp/dynamics/DynamicsStageProcessor.kt",
        "app/src/main/java/com/equiliser/dsp/audio/dsp/spatial/SpatialStageProcessor.kt",
        "app/src/main/java/com/equiliser/dsp/audio/dsp/ai/AiRuntimeCoordinator.kt",
        "app/src/main/java/com/equiliser/dsp/audio/dsp/telemetry/BroadcastTelemetryEngine.kt",
        "app/src/main/java/com/equiliser/dsp/ui/components/BroadcastMetersAndSignalHud.kt",
        "app/src/main/java/com/equiliser/dsp/ui/tabs/EqTab.kt",
        "app/src/main/java/com/equiliser/dsp/ui/tabs/FxSpatialTab.kt",
        "app/src/main/java/com/equiliser/dsp/ui/tabs/PresetsAutoEqTab.kt",
        "app/src/main/java/com/equiliser/dsp/ui/tabs/VisualsAutoTab.kt",
        "macos/Sources/EquiliserCore/DSP/MacLiteRtV2AutoPilot.swift",
        "macos/Sources/EquiliserCore/DSP/MacBroadcastTelemetryAndConsole.swift",
        "macos/Sources/EquiliserCore/DSP/MacHeadphoneCalibrationSuite.swift",
        "macos/Sources/EquiliserCore/DSP/MacHeadTrackingAndHardware.swift",
        "macos/Sources/EquiliserCore/Presets/AutoEqCatalogData.swift",
        "macos/Sources/EquiliserMac/UI/MacStudioTabsAndMetersView.swift",
        "windows/src/shared/litert-v2-autopilot.mjs",
        "windows/src/shared/autoeq-catalog-500.mjs",
        "windows/src/shared/calibration-suite.mjs",
        "safari/shared/litert_v2_autopilot.mjs",
        "safari/shared/autoeq_catalog_500.mjs",
        "safari/shared/calibration_suite.mjs",
        "app/src/main/java/com/equiliser/dsp/preset/AutoEqCatalogData.kt",
        "app/src/main/java/com/equiliser/dsp/audio/calibration/TargetCurveMorphEngine.kt",
        "app/src/main/java/com/equiliser/dsp/audio/calibration/AudiogramCalibrationEngine.kt",
        "app/src/main/java/com/equiliser/dsp/audio/calibration/MicAcousticCalibrationEngine.kt",
        "app/src/main/java/com/equiliser/dsp/audio/calibration/HeadTrackingSpatialController.kt",
        "app/src/main/java/com/equiliser/dsp/audio/calibration/AudioDiagnosticEngine.kt",
        "app/src/main/java/com/equiliser/dsp/audio/calibration/HardwareAudioLockController.kt",
        "app/src/main/java/com/equiliser/dsp/ui/components/Part5CalibrationSheets.kt",
        "app/src/main/java/com/equiliser/dsp/update/InAppUpdateChecker.kt",
        "app/src/main/java/com/equiliser/dsp/ui/components/UpdateCheckerDialog.kt",
        "app/src/test/java/com/equiliser/dsp/update/InAppUpdateCheckerTest.kt",
    ):
        require((ROOT / rel).is_file(), f"Missing Part 3/4/5/7 modular studio module: {rel}")

    dialogs = read("app/src/main/java/com/equiliser/dsp/ui/components/PermissionAndPrivacyDialogs.kt")
    require("UsageStatsRationaleDialog" in dialogs and "BatteryOptimizationRationaleDialog" in dialogs,
            "Android Play-policy rationale dialogs for PACKAGE_USAGE_STATS and battery exemption are missing")

    for speaker_id in ("speaker_unified", "speaker_home_theater", "speaker_party", "speaker_small_clarity"):
        require(f'id = "{speaker_id}"' in presets, f"Android speaker preset {speaker_id} is missing")

    print(f"PASS Android v{expected_version} source checks")


def verify_macos(expected_version: str, expected_build_number: str) -> None:
    require(not (ROOT / "EquiliserMac" / "Package.swift").exists(), "Duplicate EquiliserMac/Package.swift must stay consolidated into macos/")
    xcconfig = read("macos/Resources/Version.xcconfig")
    info_plist = read("macos/Resources/Info.plist")
    sources = "\n".join(
        path.read_text(encoding="utf-8")
        for path in sorted((ROOT / "macos" / "Sources").rglob("*.swift"))
    )

    require(f"MARKETING_VERSION = {expected_version}" in xcconfig, f"macos marketing version is not {expected_version}")
    require(f"CURRENT_PROJECT_VERSION = {expected_build_number}" in xcconfig, f"macos build number is not {expected_build_number}")
    require(f"<string>{expected_version}</string>" in info_plist, f"macos Info.plist lacks {expected_version}")
    require("MenuBarExtra(" in sources, "macos Menu Bar app integration is missing")
    for speaker_id in ("speaker_unified", "speaker_home_theater", "speaker_party", "speaker_small_clarity"):
        require(speaker_id in sources, f"macos missing speaker preset {speaker_id}")

    install_sh = read("macos/scripts/install_m4_mac.sh")
    require("libequiliser_core.dylib" in install_sh and "Contents/Frameworks" in install_sh and "@rpath/libequiliser_core.dylib" in install_sh,
            "macos/scripts/install_m4_mac.sh must bundle libequiliser_core.dylib into Contents/Frameworks with @rpath install_name")
    run_test(["python3", "macos/scripts/verify_macos_sources.py"], ".")
    print(f"PASS macOS v{expected_version} unified package source checks")


def verify_windows(expected_version: str) -> None:
    package = read("windows/package.json")
    wasapi = read("windows/native/wasapi_dsp.cc")
    binding = read("windows/binding.gyp")
    require(re.search(rf'"version"\s*:\s*"{re.escape(expected_version)}"', package) is not None, f'Windows package version must be "{expected_version}"')
    require("mbcEnabled" in wasapi, "Windows native WASAPI DSP missing mbcEnabled support")
    for key in (
        "phaseMode",
        "LINEAR_PHASE_FFT",
        "suppressor24BandDepthPercent",
        "firConvolverWetPercent",
        "analogExciterEnabled",
        "analogExciterDrivePercent",
        "useCoreDspV2",
        "Global\\\\EquiliserProApoShmV1",
        "Local\\\\EquiliserProApoShmV1",
    ):
        require(key in wasapi, f"Windows wasapi_dsp.cc missing JS<->C++ parity key/token: {key}")
    apo_h = read("windows/native/apo/equiliser_apo.h")
    apo_cpp = read("windows/native/apo/equiliser_apo.cpp")
    require("Global\\\\EquiliserProApoShmV1" in apo_h and "Local\\\\EquiliserProApoShmV1" in apo_h,
            "equiliser_apo.h must define Global\\ with Local\\ fallback shared-memory names")
    require("kEquiliserApoShmLocalName" in apo_cpp,
            "equiliser_apo.cpp must fall back to Local\\ shared-memory name when Global\\ is unavailable")
    require("/std:c++20" in binding, "Windows binding.gyp must enable MSVC /std:c++20")
    for rel in (
        "windows/native/apo/equiliser_apo.h",
        "windows/native/apo/equiliser_apo.cpp",
        "windows/native/apo/equiliser_apo.def",
        "windows/native/apo/CMakeLists.txt",
        "windows/native/apo/equiliser_apo_test.cpp",
        "windows/native/apo/register_apo.ps1",
        "windows/src/main/auto-updater.mjs",
        "windows/test/part7-apo-updater.test.mjs",
    ):
        require((ROOT / rel).is_file(), f"Missing Part 7 Windows APO / Auto-Updater file: {rel}")
    print(f"PASS Windows v{expected_version} source checks")
    run_test(["node", "--test"], "windows")


def verify_safari(expected_version: str) -> None:
    for rel in ("safari/manifest.json", "safari/extension/manifest.json"):
        manifest = read(rel)
        require(re.search(rf'"version"\s*:\s*"{re.escape(expected_version)}"', manifest) is not None, f'{rel} version must be "{expected_version}"')
    for html_rel in ("safari/src/popup.html", "safari/extension/popup.html", "safari/studio/index.html"):
        html = read(html_rel)
        require("Content-Security-Policy" in html and "form-action 'none'" in html,
                f"{html_rel} must declare a strict Content-Security-Policy with form-action 'none'")
    print(f"PASS Safari v{expected_version} manifest & CSP checks")
    run_test(["node", "--test"], "safari")


def verify_core_dsp(expected_version: str) -> None:
    required_files = [
        "core-dsp/CMakeLists.txt",
        "core-dsp/include/equiliser_core.h",
        "core-dsp/src/simd_math.hpp",
        "core-dsp/src/peq_and_ms.hpp",
        "core-dsp/src/dynamic_eq_and_suppressor.hpp",
        "core-dsp/src/convolver_and_spatial.hpp",
        "core-dsp/src/dynamics_and_color.hpp",
        "core-dsp/src/ltas_match_eq.hpp",
        "core-dsp/src/peq_parser.cpp",
        "core-dsp/src/equiliser_core.cpp",
        "core-dsp/tests/test_equiliser_core.cpp",
        "core-dsp/tests/test_audio_qa_benchmarks.cpp",
        "core-dsp/wasm/equiliser_core_wasm.cpp",
        "core-dsp/wasm/build_wasm.sh",
        "app/src/main/cpp/CMakeLists.txt",
        "app/src/main/cpp/equiliser_core_jni.cpp",
        "app/src/main/java/com/equiliser/dsp/audio/CoreDspNativeBridge.kt",
        "macos/Sources/CEquiliserCoreBridge/include/CEquiliserCoreBridge.h",
        "macos/Sources/CEquiliserCoreBridge/CEquiliserCoreBridge.c",
        "macos/Sources/EquiliserCore/DSP/CoreDspBridge.swift",
        "macos/scripts/build_core_dsp_mac.sh",
        "safari/shared/core_dsp_wasm_bridge.mjs",
    ]
    for rel in required_files:
        require((ROOT / rel).is_file(), f"Missing Part 2 core-dsp / bridge file: {rel}")

    cmake = read("core-dsp/CMakeLists.txt")
    require(f"VERSION {expected_version}" in cmake, f"core-dsp/CMakeLists.txt version must match {expected_version}")

    header = read("core-dsp/include/equiliser_core.h")
    for symbol in (
        "eq_core_create",
        "eq_core_destroy",
        "eq_core_set_params",
        "eq_core_process_planar_f32",
        "eq_core_process_planar_f64",
        "eq_core_parse_peq_text",
        "eq_core_export_apo_text",
        "eq_core_load_ir_wav",
        "eq_core_ltas_compute_match_eq",
        "eq_core_load_hrtf_ir",
        "eq_core_get_telemetry",
    ):
        require(symbol in header, f"Missing C-ABI symbol {symbol} in core-dsp/include/equiliser_core.h")

    # Enforce -fno-exceptions compatibility across core-dsp C++ sources (required for Windows N-API / WASM)
    for src_path in sorted((ROOT / "core-dsp" / "src").glob("*")):
        text = src_path.read_text(encoding="utf-8")
        # Strip comments and string/character literals before static delimiter/exception checks
        stripped = re.sub(r"//.*?$|/\*.*?\*/", "", text, flags=re.MULTILINE | re.DOTALL)
        stripped = re.sub(r'"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'', "", stripped)
        require(re.search(r"\bthrow\b|\bcatch\s*\(", stripped) is None,
                f"C++ exception keyword found in {src_path.name}; core-dsp must remain -fno-exceptions clean")
        require(stripped.count("{") == stripped.count("}"), f"Unbalanced braces in {src_path.name}")
        require(stripped.count("(") == stripped.count(")"), f"Unbalanced parentheses in {src_path.name}")

    # Verify Windows binding.gyp and wasapi_dsp.cc link core-dsp behind feature flag
    binding = read("windows/binding.gyp")
    wasapi = read("windows/native/wasapi_dsp.cc")
    require("../core-dsp/src/equiliser_core.cpp" in binding, "windows/binding.gyp missing core-dsp source")
    require("g_useCoreDspV2" in wasapi and "eq_core_process_interleaved_f32" in wasapi,
            "windows/native/wasapi_dsp.cc missing feature-flagged libequiliser_core bridge")

    print(f"PASS Shared C++20 SIMD core-dsp v{expected_version} & 4-platform bridge checks")


def main() -> int:
    try:
        expected_version = read_expected_version()
        expected_macos_build = read_macos_build_number()
        verify_security_and_docs(expected_version)
        verify_core_dsp(expected_version)
        verify_android(expected_version)
        verify_macos(expected_version, expected_macos_build)
        verify_windows(expected_version)
        verify_safari(expected_version)
    except (AssertionError, OSError) as error:
        print(f"FAIL: {error}", file=sys.stderr)
        return 1

    print(f"PASS All Equiliser Pro v{expected_version} cross-platform checks")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
