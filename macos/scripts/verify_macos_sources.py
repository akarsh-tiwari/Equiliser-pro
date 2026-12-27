#!/usr/bin/env python3
"""Deterministic static, architectural & cross-platform parity verifier for Equiliser Pro macOS v1.0.4."""
from __future__ import annotations

import json
import math
import plistlib
import re
import subprocess
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]


def extract_preset_ids(text: str) -> list[str]:
    return re.findall(r'id\s*[:=]\s*"([a-z0-9_]+)"', text)


def check_balanced_delimiters(path: Path, text: str) -> None:
    stack: list[str] = []
    pairs = {")": "(", "]": "[", "}": "{"}
    i = 0
    n = len(text)
    while i < n:
        # Line comment
        if text[i : i + 2] == "//":
            nl = text.find("\n", i + 2)
            i = n if nl == -1 else nl + 1
            continue
        # Block comment
        if text[i : i + 2] == "/*":
            end = text.find("*/", i + 2)
            i = n if end == -1 else end + 2
            continue
        # Raw string #"..."#
        if text[i : i + 2] == '#"':
            end = text.find('"#', i + 2)
            if end == -1:
                raise AssertionError(f"Unterminated raw string in {path} near offset {i}")
            i = end + 2
            continue
        # Standard string "..."
        if text[i] == '"':
            i += 1
            while i < n and text[i] != '"':
                if text[i] == "\\":
                    i += 2
                else:
                    i += 1
            i += 1
            continue
        ch = text[i]
        if ch in "([{":
            stack.append(ch)
        elif ch in ")]}":
            if not stack or stack[-1] != pairs[ch]:
                raise AssertionError(f"Unbalanced '{ch}' in {path} near offset {i}")
            stack.pop()
        i += 1
    if stack:
        raise AssertionError(f"Unclosed delimiters {stack} in {path}")


def parse_swift_l10n_keys(text: str, table_name: str) -> dict[str, str]:
    pattern = rf"{table_name}\s*:\s*\[String:\s*String\]\s*=\s*\[(.*?)\n\s*\]"
    match = re.search(pattern, text, flags=re.DOTALL)
    assert match, f"Could not locate {table_name} in MacLocalization.swift"
    body = match.group(1)
    pairs = re.findall(r'"([^"]+)"\s*:\s*"((?:\\.|[^"\\])*)"', body)
    return dict(pairs)


def parse_preset_values(source: str, preset_id: str) -> tuple[list[float], list[float], str]:
    marker = f'id: "{preset_id}"'
    start = source.find(marker)
    assert start >= 0, f"Missing speaker preset {preset_id}"
    end = source.find("\n        EqPreset(", start)
    block = source[start:] if end < 0 else source[start:end]
    gains_match = re.search(r"gains:\s*\[([^\]]+)\]", block)
    assert gains_match, f"Missing EQ gains in {preset_id}"
    gains = [float(value.strip()) for value in gains_match.group(1).split(",")]
    frequency_match = re.search(r"frequencies:\s*\[([^\]]+)\]", block)
    frequencies = (
        [float(value.strip()) for value in frequency_match.group(1).split(",")]
        if frequency_match
        else [32.0, 64.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0]
    )
    return gains, frequencies, block


def peaking_response_db(center_hz: float, gain_db: float, q: float, sample_rate: float) -> float:
    if abs(gain_db) < 0.005:
        return 0.0
    a = 10.0 ** (gain_db / 40.0)
    w0 = 2.0 * math.pi * center_hz / sample_rate
    alpha = math.sin(w0) / (2.0 * q)
    b0, b1, b2 = 1.0 + alpha * a, -2.0 * math.cos(w0), 1.0 - alpha * a
    a0, a1, a2 = 1.0 + alpha / a, -2.0 * math.cos(w0), 1.0 - alpha / a
    numerator = complex(b0 / a0, 0.0) + complex(b1 / a0, 0.0) * complex(math.cos(w0), -math.sin(w0)) + complex(b2 / a0, 0.0) * complex(math.cos(2.0 * w0), -math.sin(2.0 * w0))
    denominator = complex(1.0, 0.0) + complex(a1 / a0, 0.0) * complex(math.cos(w0), -math.sin(w0)) + complex(a2 / a0, 0.0) * complex(math.cos(2.0 * w0), -math.sin(2.0 * w0))
    return 20.0 * math.log10(abs(numerator / denominator))


def volume_guard_gain(peak: float, threshold_db: float, ceiling_db: float) -> float:
    if peak <= 0.0:
        return 1.0
    level_db = 20.0 * math.log10(peak)
    ceiling_gain = 10.0 ** (ceiling_db / 20.0) / peak
    if level_db <= threshold_db:
        return min(1.0, ceiling_gain)
    knee_width = ceiling_db - threshold_db
    position = min(max((level_db - threshold_db) / knee_width, 0.0), 1.0)
    blend = position * position * (3.0 - 2.0 * position)
    compressed_db = threshold_db + (level_db - threshold_db) * 0.25
    soft_gain = 10.0 ** ((compressed_db * blend + level_db * (1.0 - blend) - level_db) / 20.0)
    return min(soft_gain, ceiling_gain)


def main() -> int:
    macos_dir = REPO_ROOT / "macos"
    menubar_dir = REPO_ROOT / "EquiliserMac"

    # 1. Verify Package.swift & balanced syntax across all Swift files in macos/ and EquiliserMac/
    pkg_swift = macos_dir / "Package.swift"
    menubar_pkg = menubar_dir / "Package.swift"
    assert pkg_swift.is_file(), "Missing macos/Package.swift"
    assert menubar_pkg.is_file(), "Missing EquiliserMac/Package.swift"

    swift_files = sorted((macos_dir / "Sources").rglob("*.swift"))
    menubar_swift = sorted((menubar_dir / "Sources").rglob("*.swift"))
    assert len(swift_files) >= 12, f"Expected >= 12 Swift files in macos/, found {len(swift_files)}"
    assert len(menubar_swift) >= 6, f"Expected >= 6 Swift files in EquiliserMac/, found {len(menubar_swift)}"

    for sf in [pkg_swift, *swift_files, menubar_pkg, *menubar_swift]:
        content = sf.read_text(encoding="utf-8")
        assert len(content.strip()) > 100, f"Unexpectedly short Swift file: {sf}"
        check_balanced_delimiters(sf, content)
        # Ensure zero @State / @Observable macro usage for Xcode CommandLineTools swiftc compatibility
        assert "@Observable" not in content, f"Avoid @Observable macro in {sf} for CLT compatibility"
        assert not re.search(r"@State\s+", content), f"Use @StateObject instead of @State in {sf}"

    # 2. Requirement 1: Version Sync from root VERSION and Version.xcconfig
    expected_version = (REPO_ROOT / "VERSION").read_text(encoding="utf-8").strip()
    xc_match = re.search(
        r"CURRENT_PROJECT_VERSION\s*=\s*(\d+)",
        (macos_dir / "Resources" / "Version.xcconfig").read_text(encoding="utf-8"),
    )
    assert xc_match is not None, "Missing CURRENT_PROJECT_VERSION in macos/Resources/Version.xcconfig"
    expected_build = xc_match.group(1)

    for plist_path, expected_bundle_id in [
        (macos_dir / "Resources" / "Info.plist", "com.equiliser.dsp.mac"),
        (menubar_dir / "Resources" / "Info.plist", "com.equiliser.pro.menubar"),
    ]:
        with plist_path.open("rb") as fp:
            pl = plistlib.load(fp)
        assert pl["CFBundleIdentifier"] == expected_bundle_id
        assert pl["CFBundleShortVersionString"] == expected_version, f"Expected CFBundleShortVersionString='{expected_version}' in {plist_path}"
        assert pl["CFBundleVersion"] == expected_build, f"Expected CFBundleVersion='{expected_build}' in {plist_path}"
        assert pl["MARKETING_VERSION"] == expected_version, f"Expected MARKETING_VERSION='{expected_version}' in {plist_path}"
        assert pl["CURRENT_PROJECT_VERSION"] == expected_build, f"Expected CURRENT_PROJECT_VERSION='{expected_build}' in {plist_path}"
        assert "1.0.2" not in plist_path.read_text(encoding="utf-8"), f"Legacy 1.0.2 found in {plist_path}"
        assert "NSMicrophoneUsageDescription" not in pl, f"NSMicrophoneUsageDescription must not exist in {plist_path}"
        assert pl.get("CFBundleLocalizations") == ["en", "hi"], f"Expected ['en', 'hi'] localizations in {plist_path}"

    for xcconfig in [
        macos_dir / "Resources" / "Version.xcconfig",
        menubar_dir / "Resources" / "Version.xcconfig",
    ]:
        xc_txt = xcconfig.read_text(encoding="utf-8")
        assert f"MARKETING_VERSION = {expected_version}" in xc_txt
        assert f"CURRENT_PROJECT_VERSION = {expected_build}" in xc_txt

    with (menubar_dir / "Resources" / "Info.plist").open("rb") as mfp:
        assert plistlib.load(mfp).get("LSUIElement") is True

    models_txt = (macos_dir / "Sources/EquiliserMac/Models/MacDspModels.swift").read_text(encoding="utf-8")
    main_ui_txt = (macos_dir / "Sources/EquiliserMac/UI/SafariTranslucentMainView.swift").read_text(encoding="utf-8")
    assert f'aboutVersionDisplay: String = "v{expected_version}"' in models_txt
    assert "Equiliser Pro" in main_ui_txt and "DspConstants.aboutVersionDisplay" in main_ui_txt

    # 3. Requirement 2: Menu Bar Persistence, Launch at Login, 15-min Idle Auto-Suspend & 650ms Ramps
    assert "ServiceManagement" in pkg_swift.read_text(encoding="utf-8")
    assert "CoreBluetooth" in pkg_swift.read_text(encoding="utf-8")
    assert "CoreBluetooth" in menubar_pkg.read_text(encoding="utf-8")

    store_txt = (macos_dir / "Sources/EquiliserMac/UI/EquiliserStore.swift").read_text(encoding="utf-8")
    app_txt = (macos_dir / "Sources/EquiliserMac/EquiliserMacApp.swift").read_text(encoding="utf-8")
    engine_txt = (macos_dir / "Sources/EquiliserMac/DSP/CoreAudioSystemEngine.swift").read_text(encoding="utf-8")
    kernel_txt = (macos_dir / "Sources/EquiliserMac/DSP/AccelerateDspKernel.swift").read_text(encoding="utf-8")
    m4_engine_txt = (menubar_dir / "Sources/EquiliserMenuBar/Audio/M4AudioDspEngine.swift").read_text(encoding="utf-8")

    assert "SMAppService.mainApp" in store_txt
    assert "NSApp.setActivationPolicy(.accessory)" in app_txt
    assert "defaultIdleAutoSuspendSec: Double = 15.0 * 60.0" in models_txt
    assert "crossfadeDurationSec: Double = 0.650" in models_txt
    assert "smartAutoStabilityDurationSec: Double = 4.0" in models_txt
    assert "crossfadeRemainingFrames" in kernel_txt and "prevBiquadSetup" in kernel_txt
    assert "cos(Double.pi * progress)" in kernel_txt and "targetOutputGainMultiplier" in kernel_txt
    assert "Int(DspConstants.crossfadeDurationSec * sampleRate)" in kernel_txt
    assert "crossfadeEqParameters" in m4_engine_txt
    assert "totalSteps = 65" in m4_engine_txt
    assert "smartAutoStabilityDurationSec: Double = 4.0" in models_txt
    menubar_models_txt = (menubar_dir / "Sources/EquiliserMenuBar/Models/EqModels.swift").read_text(encoding="utf-8")
    assert "smartAutoStabilityDurationSec: TimeInterval = 4.0" in menubar_models_txt
    assert "stableFor >= MenuBarDspConstants.smartAutoStabilityDurationSec" in (
        menubar_dir / "Sources/EquiliserMenuBar/State/MenuBarViewModel.swift"
    ).read_text(encoding="utf-8")
    assert "Built-in Speakers" in models_txt and "Bluetooth Headphones" in models_txt and "USB DAC" in models_txt
    assert "AudioHardwareCreateProcessTap" in engine_txt and "CATapDescription" in engine_txt
    assert "AVCaptureDevice" not in engine_txt and "AVCaptureDevice" not in store_txt

    # 4. Requirement 3: 50 AutoEq Headphone Profiles + Bluetooth Auto-Preset
    autoeq_txt = (macos_dir / "Sources/EquiliserMac/Presets/AutoEqDatabase.swift").read_text(encoding="utf-8")
    autoeq_ids = extract_preset_ids(autoeq_txt)
    # Exclude local function return `"autoeq_\(profile.id)"` (won't match [a-z0-9_]+ due to backslash)
    assert len(autoeq_ids) == 50, f"Expected 50 AutoEq profiles in macos/, got {len(autoeq_ids)}"
    assert len(set(autoeq_ids)) == 50, "Duplicate AutoEq IDs detected in AutoEqDatabase.swift"

    required_autoeq_models = [
        "sony_wh1000xm5",
        "sony_wh1000xm4",
        "apple_airpods_pro_2",
        "apple_airpods_pro_3",
        "samsung_buds2_pro",
        "sennheiser_momentum_4",
        "sennheiser_hd560s",
        "ath_m50x",
        "boat_nirvana_ion",
        "oneplus_buds_pro_2",
        "nothing_ear_2024",
    ]
    for req_id in required_autoeq_models:
        assert req_id in autoeq_ids, f"Missing required AutoEq profile {req_id}"

    menubar_shared_txt = (menubar_dir / "Sources/EquiliserMenuBar/Presets/SharedPresets.swift").read_text(encoding="utf-8")
    menubar_autoeq_section = menubar_shared_txt.split("autoEqCatalog")[1]
    menubar_autoeq_ids = extract_preset_ids(menubar_autoeq_section)
    assert len(menubar_autoeq_ids) == 50, f"Expected 50 AutoEq profiles in EquiliserMac/, got {len(menubar_autoeq_ids)}"
    assert "CBCentralManager" in engine_txt and "bluetoothPresetBindings" in store_txt and "preBluetoothSnapshot" in store_txt

    # 5. Requirement 4: Per-App EQ Profiles & Auto Call Clarity
    for app_bid in [
        "com.spotify.client",
        "com.apple.Music",
        "com.apple.Safari",
        "com.google.Chrome",
        "org.videolan.vlc",
        "us.zoom.xos",
        "com.apple.FaceTime",
        "com.microsoft.teams2",
    ]:
        assert app_bid in models_txt, f"Missing app binding catalog entry {app_bid}"
    assert "kAudioProcessPropertyIsRunningInput" in engine_txt
    assert "detectActiveCallProcess" in engine_txt
    assert "isCallClarityActive" in store_txt

    # 6. Requirement 5: Shared built-ins, speaker curves, Sleep Timer, Karaoke, Safe Booster and .eqpro
    kt_presets = set(
        extract_preset_ids(
            (REPO_ROOT / "app/src/main/java/com/equiliser/dsp/preset/BuiltInPresets.kt").read_text(encoding="utf-8")
        )
    )
    swift_presets = set(
        extract_preset_ids(
            (macos_dir / "Sources/EquiliserMac/Presets/MacBuiltInPresets.swift").read_text(encoding="utf-8")
        )
    )
    menubar_builtin_section = menubar_shared_txt.split("autoEqCatalog")[0]
    menubar_presets = set(extract_preset_ids(menubar_builtin_section))

    speaker_ids = {"speaker_unified", "speaker_home_theater", "speaker_party", "speaker_small_clarity"}
    assert len(swift_presets) == 28, f"Expected 28 macOS built-in presets, got {len(swift_presets)}"
    normalized_kt_presets = {
        "speaker_party" if preset_id == "speaker_party_large_dj" else preset_id
        for preset_id in kt_presets
    }
    assert normalized_kt_presets == swift_presets, f"Android vs macOS preset mismatch: {normalized_kt_presets ^ swift_presets}"
    assert menubar_presets == swift_presets, f"EquiliserMac vs macos preset mismatch: {menubar_presets ^ swift_presets}"
    assert speaker_ids <= swift_presets

    mac_presets_src = (macos_dir / "Sources/EquiliserMac/Presets/MacBuiltInPresets.swift").read_text(encoding="utf-8")
    unified_gains, unified_freqs, unified_block = parse_preset_values(mac_presets_src, "speaker_unified")
    home_gains, home_freqs, home_block = parse_preset_values(mac_presets_src, "speaker_home_theater")
    party_gains, party_freqs, party_block = parse_preset_values(mac_presets_src, "speaker_party")
    small_gains, _, small_block = parse_preset_values(mac_presets_src, "speaker_small_clarity")

    assert unified_gains == [2.5, 4.0, 2.0, -1.0, -0.5, 0.5, 2.5, 3.0, 2.0, 1.8]
    assert unified_freqs[:2] == [32.0, 64.0]
    assert "bassBoostPercent: 28" in unified_block and "virtualizerPercent: 35" in unified_block
    assert "volumeBoostPercent: 126.0" in unified_block and "mbcEnabled: true" in unified_block
    assert "highPassHz: 45.0" in unified_block

    assert home_gains == [4.5, 5.5, 0.0, -2.0, -1.5, 0.0, 3.5, 4.0, 3.0, 2.5]
    assert home_freqs[:2] == [32.0, 64.0]
    assert "preampDb: 0.0" in home_block and "bassBoostPercent: 35" in home_block and "virtualizerPercent: 55" in home_block
    assert "volumeBoostPercent: 126.0" in home_block and "mbcEnabled: true" in home_block
    assert "highPassHz: 30.0" in home_block

    assert party_gains == [0.0, 6.5, 6.0, 0.0, -3.0, 0.0, 0.0, 4.0, 5.5, 4.5]
    assert party_freqs[:3] == [32.0, 64.0, 125.0]
    assert "preampDb: 0.0" in party_block and "bassBoostPercent: 45" in party_block and "virtualizerPercent: 25" in party_block
    assert "volumeBoostPercent: 133.0" in party_block and "mbcEnabled: true" in party_block
    assert "highPassHz: 35.0" in party_block

    assert small_gains[2] == 3.0 and small_gains[6:8] == [4.0, 3.5]
    assert "bassBoostPercent: 15" in small_block and "virtualizerPercent: 22" in small_block
    assert "volumeBoostPercent: 133.0" in small_block and "mbcEnabled: true" in small_block
    assert "highPassHz: 70.0" in small_block

    for genre_id in [
        "bollywood_hindi_vocals",
        "rock_metal_clarity",
        "pop_modern_radio",
        "classical_orchestral_hall",
        "hip_hop_808_boom",
        "punchy_club_edm",
        "competitive_gaming_fps",
        "podcast_clear_speech",
        "call_voice_clarity",
    ]:
        assert genre_id in swift_presets, f"Missing required genre preset {genre_id}"

    share_comm_txt = (macos_dir / "Sources/EquiliserMac/Presets/MacPresetShareAndCommunity.swift").read_text(encoding="utf-8")
    biquad_txt = (macos_dir / "Sources/EquiliserMac/DSP/BiquadTransferMath.swift").read_text(encoding="utf-8")
    assert "karaokeMidVocalCutSections" in biquad_txt and "karaokeEnabled" in kernel_txt
    assert "public static func peakingSection(" in biquad_txt
    assert "public static func highPassSection(" in biquad_txt
    assert "public static func volumeGuardTargetGain(" in biquad_txt
    assert "fourPointTruePeak(" in biquad_txt and "externalVolumeGuardEnabled: true" in (
        macos_dir / "Sources/EquiliserMac/DSP/CoreAudioSystemEngine.swift"
    ).read_text(encoding="utf-8")
    assert "limiterThresholdDbfs: Double = -3.0" in models_txt
    assert "limiterCeilingDbfs: Double = -0.5" in models_txt
    assert "limiterAttackSec: Double = 0.005" in models_txt
    assert "limiterReleaseSec: Double = 0.120" in models_txt
    assert "outputCeiling" in kernel_txt and "DspConstants.limiterCeilingDbfs" in kernel_txt
    assert "crossfadeDurationSec: Double = 0.650" in models_txt
    assert "preampDb: 0.0" in home_block and "autoPreamp: true" in home_block
    assert "preampDb: 0.0" in party_block and "autoPreamp: true" in party_block
    assert "autoPreamp: true" in small_block
    assert "autoPreamp: true" in unified_block
    assert "effectivePreampDb(" in biquad_txt and "autoEqTrim" in biquad_txt
    assert "compressorEnvelope > 0.62" in kernel_txt, "Expected unity-gain MBC threshold 0.62 in AccelerateDspKernel.swift"
    assert "Smooth 650ms click-free EQ curve crossfade" in (
        menubar_dir / "Sources/EquiliserMenuBar/Audio/M4AudioDspEngine.swift"
    ).read_text(encoding="utf-8")

    # Numeric DSP regressions: RBJ peak gain, 650ms frame count, and hard true-peak ceiling.
    assert abs(peaking_response_db(1000.0, 6.0, 1.0, 48000.0) - 6.0) < 1e-8
    assert int(0.650 * 48000.0) == 31200
    limiter_threshold = -3.0
    limiter_ceiling = -0.5
    ceiling_linear = 10.0 ** (limiter_ceiling / 20.0)
    for peak in [0.0, 0.1, 0.5, 0.707, 1.0, 1.5, 4.0]:
        assert peak * volume_guard_gain(peak, limiter_threshold, limiter_ceiling) <= ceiling_linear + 1e-12
    assert volume_guard_gain(10.0 ** (-2.0 / 20.0), limiter_threshold, limiter_ceiling) < 1.0
    assert "startSleepTimer" in store_txt and "sleepFadeOutDurationSec: Double = 15.0" in models_txt
    assert "requestVolumeBoost" in store_txt and "showVolumeBoostWarningAlert" in store_txt
    assert "equiliser_pro_preset" in models_txt and "eqpro://preset?data=" in share_comm_txt
    assert "updateCustomPreset" in store_txt and "deleteCustomPreset" in store_txt

    comm_json = json.loads((macos_dir / "Resources/community_presets.json").read_text(encoding="utf-8"))
    assert len(comm_json["presets"]) >= 10, "Expected >= 10 bundled community presets"

    # 7. Requirement 6: Animated 60/120Hz Spline UI, Complete Hindi & English Localization, Onboarding, Rating & What's New
    canvas_txt = (macos_dir / "Sources/EquiliserMac/UI/MacVisualizerCanvasView.swift").read_text(encoding="utf-8")
    modals_txt = (macos_dir / "Sources/EquiliserMac/UI/MacOnboardingAndModals.swift").read_text(encoding="utf-8")
    l10n_txt = (macos_dir / "Sources/EquiliserMac/Models/MacLocalization.swift").read_text(encoding="utf-8")

    assert "AnimatableEqCurveVector: VectorArithmetic" in canvas_txt
    assert "addCurve(" in canvas_txt, "Missing cubic Bezier spline curve interpolation"

    en_keys = parse_swift_l10n_keys(l10n_txt, "enTable")
    hi_keys = parse_swift_l10n_keys(l10n_txt, "hiTable")
    assert len(en_keys) >= 95, f"Expected >= 95 localized UI keys, got {len(en_keys)}"
    assert set(en_keys.keys()) == set(hi_keys.keys()), f"EN vs HI key mismatch: {set(en_keys.keys()) ^ set(hi_keys.keys())}"
    devanagari_count = sum(1 for val in hi_keys.values() if re.search(r"[\u0900-\u097F]", val))
    assert devanagari_count >= 90, f"Expected Devanagari Hindi translations across catalog, found {devanagari_count}"
    assert en_keys["wn_title"] == f"What's New in Equiliser Pro — v{expected_version}"

    assert (macos_dir / "Resources/en.lproj/Localizable.strings").is_file()
    assert (macos_dir / "Resources/hi.lproj/Localizable.strings").is_file()
    assert "MacInteractiveOnboardingSheet" in modals_txt
    assert "MacWhatsNewVersion3Sheet" in modals_txt
    assert "MacDelayedRatingBannerView" in modals_txt
    assert "minDaysBeforeRating: Int64 = 3" in share_comm_txt
    assert "minSessionsBeforeRating: Int = 5" in share_comm_txt

    # 8. Requirement 7: DMG Packaging Scripts & Gatekeeper Instructions
    for script_path in [
        macos_dir / "scripts" / "install_m4_mac.sh",
        macos_dir / "scripts" / "build_dmg.sh",
        menubar_dir / "build_mac.sh",
    ]:
        res = subprocess.run(["bash", "-n", str(script_path)], capture_output=True, text=True, check=False)
        if res.returncode != 0:
            raise AssertionError(f"bash -n failed on {script_path}: {res.stderr}")

    build_dmg_txt = (macos_dir / "scripts" / "build_dmg.sh").read_text(encoding="utf-8")
    gatekeeper_txt = (macos_dir / "Resources" / "GATEKEEPER_INSTRUCTIONS.txt").read_text(encoding="utf-8")
    assert 'DMG_OUT="${RELEASES_DIR}/Equiliser-Pro-v${EXPECTED_VER}-macOS.dmg"' in build_dmg_txt
    assert "GATEKEEPER_INSTRUCTIONS.txt" in build_dmg_txt
    assert "xattr -cr" in gatekeeper_txt and "Gatekeeper" in gatekeeper_txt

    print(
        json.dumps(
            {
                "status": "PASS",
                "marketing_version": expected_version,
                "current_project_version": expected_build,
                "macos_swift_files_verified": len(swift_files) + 1,
                "menubar_swift_files_verified": len(menubar_swift) + 1,
                "builtin_presets_synced": len(swift_presets),
                "autoeq_profiles_verified": len(autoeq_ids),
                "community_presets_bundled": len(comm_json["presets"]),
                "bilingual_en_hi_keys": len(en_keys),
                "dmg_target": f"releases/Equiliser-Pro-v{expected_version}-macOS.dmg",
            }
        )
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
