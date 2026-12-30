#!/usr/bin/env python3
"""Single-source-of-truth version synchronizer for Equiliser Pro across all 4 platforms.

Reads the canonical semantic version from the repository root `VERSION` file and
synchronizes Android, macOS (Studio + Menu Bar), Windows, Safari, and README
version metadata.

Usage:
    python3 scripts/sync_version.py           # Apply VERSION to all platform files
    python3 scripts/sync_version.py --check   # Verify all files match VERSION (CI gate)
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path
import plistlib
import re
import sys


ROOT = Path(__file__).resolve().parents[1]
SEMVER_RE = re.compile(r"^\d+\.\d+\.\d+$")
ANY_SEMVER_PATTERN = r"\d+\.\d+\.\d+"


def read_canonical_version() -> str:
    version_file = ROOT / "VERSION"
    if not version_file.is_file():
        raise FileNotFoundError(f"Missing root VERSION file at {version_file}")
    version = version_file.read_text(encoding="utf-8").strip()
    if not SEMVER_RE.match(version):
        raise ValueError(f"VERSION must be X.Y.Z semver, got: {version!r}")
    return version


def update_text_file(
    rel_path: str,
    replacements: list[tuple[str, str]],
    *,
    check_only: bool,
    changed: list[str],
) -> None:
    path = ROOT / rel_path
    if not path.is_file():
        return
    original = path.read_text(encoding="utf-8")
    updated = original
    for pattern, repl in replacements:
        updated = re.sub(pattern, repl, updated)
    if updated != original:
        changed.append(rel_path)
        if not check_only:
            path.write_text(updated, encoding="utf-8")


def update_plist_file(
    rel_path: str,
    version: str,
    *,
    check_only: bool,
    changed: list[str],
) -> None:
    path = ROOT / rel_path
    if not path.is_file():
        return
    original = path.read_text(encoding="utf-8")
    with path.open("rb") as fp:
        data = plistlib.load(fp)
    needs_update = (
        data.get("CFBundleShortVersionString") != version
        or data.get("MARKETING_VERSION") != version
    )
    if not needs_update:
        return
    updated = original
    for key in ("CFBundleShortVersionString", "MARKETING_VERSION"):
        updated = re.sub(
            rf"(<key>{key}</key>\s*<string>){ANY_SEMVER_PATTERN}(</string>)",
            rf"\g<1>{version}\g<2>",
            updated,
        )
    if updated != original:
        changed.append(rel_path)
        if not check_only:
            path.write_text(updated, encoding="utf-8")


def update_json_file(
    rel_path: str,
    mutator,
    *,
    check_only: bool,
    changed: list[str],
) -> None:
    path = ROOT / rel_path
    if not path.is_file():
        return
    original = path.read_text(encoding="utf-8")
    data = json.loads(original)
    before = json.dumps(data, sort_keys=True, ensure_ascii=False)
    mutator(data)
    after = json.dumps(data, sort_keys=True, ensure_ascii=False)
    if before != after:
        changed.append(rel_path)
        if not check_only:
            path.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


def sync_all(version: str, *, check_only: bool) -> list[str]:
    changed: list[str] = []

    # 1. Android Gradle & localization strings
    update_text_file(
        "app/build.gradle.kts",
        [
            (rf'(versionName\s*=\s*"){ANY_SEMVER_PATTERN}(")', rf"\g<1>{version}\g<2>"),
            (rf'(versionName\s*\?:\s*"){ANY_SEMVER_PATTERN}(")', rf"\g<1>{version}\g<2>"),
        ],
        check_only=check_only,
        changed=changed,
    )
    for rel in (
        "app/src/main/res/values/strings.xml",
        "app/src/main/res/values-hi/strings.xml",
    ):
        update_text_file(
            rel,
            [(rf"(v){ANY_SEMVER_PATTERN}", rf"\g<1>{version}")],
            check_only=check_only,
            changed=changed,
        )

    # 2. Unified macOS Studio & Menu Bar xcconfig + Info.plist + localization + Swift version constants
    update_text_file(
        "macos/Resources/Version.xcconfig",
        [
            (rf"(MARKETING_VERSION\s*=\s*){ANY_SEMVER_PATTERN}", rf"\g<1>{version}"),
            (rf"(v){ANY_SEMVER_PATTERN}( Build Configuration)", rf"\g<1>{version}\g<2>"),
        ],
        check_only=check_only,
        changed=changed,
    )

    update_plist_file("macos/Resources/Info.plist", version, check_only=check_only, changed=changed)
    update_plist_file("macos/Resources/AUv3Info.plist", version, check_only=check_only, changed=changed)
    update_plist_file("macos/Drivers/EquiliserVirtualAudioDriver/Info.plist", version, check_only=check_only, changed=changed)
    update_text_file(
        "macos/Drivers/EquiliserVirtualAudioDriver/CMakeLists.txt",
        [(rf"(project\(EquiliserVirtualAudio\s+VERSION\s+){ANY_SEMVER_PATTERN}", rf"\g<1>{version}")],
        check_only=check_only,
        changed=changed,
    )

    for rel in (
        "macos/Resources/en.lproj/Localizable.strings",
        "macos/Resources/hi.lproj/Localizable.strings",
        "macos/Resources/GATEKEEPER_INSTRUCTIONS.txt",
    ):
        update_text_file(
            rel,
            [
                (rf"(v){ANY_SEMVER_PATTERN}", rf"\g<1>{version}"),
                (rf"(संस्करण\s+){ANY_SEMVER_PATTERN}", rf"\g<1>{version}"),
            ],
            check_only=check_only,
            changed=changed,
        )

    update_text_file(
        "macos/Sources/EquiliserCore/Models/MacDspModels.swift",
        [
            (rf'(appMarketingVersion:\s*String\s*=\s*"){ANY_SEMVER_PATTERN}(")', rf"\g<1>{version}\g<2>"),
            (rf'(aboutVersionDisplay:\s*String\s*=\s*"v){ANY_SEMVER_PATTERN}(")', rf"\g<1>{version}\g<2>"),
        ],
        check_only=check_only,
        changed=changed,
    )
    update_text_file(
        "macos/Sources/EquiliserCore/Models/MacLocalization.swift",
        [
            (rf"(v){ANY_SEMVER_PATTERN}", rf"\g<1>{version}"),
            (rf"(VERSION\s+){ANY_SEMVER_PATTERN}", rf"\g<1>{version}"),
            (rf"(संस्करण\s+){ANY_SEMVER_PATTERN}", rf"\g<1>{version}"),
        ],
        check_only=check_only,
        changed=changed,
    )
    for rel in (
        "macos/Sources/EquiliserMac/EquiliserMacApp.swift",
        "macos/Sources/EquiliserMac/UI/EquiliserStore.swift",
        "macos/Sources/EquiliserMac/UI/SafariTranslucentMainView.swift",
        "macos/Sources/EquiliserMac/UI/MacOnboardingAndModals.swift",
        "macos/Sources/EquiliserCore/Presets/MacPresetShareAndCommunity.swift",
    ):
        update_text_file(
            rel,
            [(rf"(v){ANY_SEMVER_PATTERN}", rf"\g<1>{version}")],
            check_only=check_only,
            changed=changed,
        )

    # 3. Windows Electron package.json, lockfile, shared constants, i18n, HTML
    def mutate_windows_pkg(pkg: dict) -> None:
        pkg["version"] = version
        build = pkg.get("build")
        if isinstance(build, dict):
            if isinstance(build.get("nsis"), dict):
                build["nsis"]["artifactName"] = f"Equiliser-Setup-v{version}.exe"
            if isinstance(build.get("msi"), dict):
                build["msi"]["artifactName"] = f"Equiliser-v{version}.msi"

    update_json_file("windows/package.json", mutate_windows_pkg, check_only=check_only, changed=changed)

    if not check_only:
        def mutate_windows_lock(lock: dict) -> None:
            lock["version"] = version
            packages = lock.get("packages")
            if isinstance(packages, dict) and isinstance(packages.get(""), dict):
                packages[""]["version"] = version

        update_json_file("windows/package-lock.json", mutate_windows_lock, check_only=False, changed=changed)

    update_text_file(
        "windows/src/shared/safari-dsp-core.mjs",
        [
            (rf'(APP_VERSION_SEMVER\s*=\s*"){ANY_SEMVER_PATTERN}(")', rf"\g<1>{version}\g<2>"),
            (rf'(APP_VERSION_LABEL\s*=\s*"Version\s+){ANY_SEMVER_PATTERN}(")', rf"\g<1>{version}\g<2>"),
        ],
        check_only=check_only,
        changed=changed,
    )
    update_text_file(
        "windows/src/shared/i18n.mjs",
        [(rf'(version_label:\s*"Version\s+){ANY_SEMVER_PATTERN}(")', rf"\g<1>{version}\g<2>")],
        check_only=check_only,
        changed=changed,
    )
    update_text_file(
        "windows/src/renderer/index.html",
        [
            (rf"(Equiliser Pro v){ANY_SEMVER_PATTERN}", rf"\g<1>{version}"),
            (rf"(Version\s+){ANY_SEMVER_PATTERN}", rf"\g<1>{version}"),
        ],
        check_only=check_only,
        changed=changed,
    )
    update_text_file(
        "windows/native/apo/CMakeLists.txt",
        [(rf"(project\(EquiliserProAPO\s+VERSION\s+){ANY_SEMVER_PATTERN}", rf"\g<1>{version}")],
        check_only=check_only,
        changed=changed,
    )
    major, minor, patch = version.split(".")
    update_text_file(
        "core-dsp/CMakeLists.txt",
        [(rf"(project\(equiliser_core\s+VERSION\s+){ANY_SEMVER_PATTERN}", rf"\g<1>{version}")],
        check_only=check_only,
        changed=changed,
    )
    update_text_file(
        "core-dsp/include/equiliser_core.h",
        [
            (r"(#define\s+EQ_CORE_VERSION_MAJOR\s+)\d+", rf"\g<1>{major}"),
            (r"(#define\s+EQ_CORE_VERSION_MINOR\s+)\d+", rf"\g<1>{minor}"),
            (r"(#define\s+EQ_CORE_VERSION_PATCH\s+)\d+", rf"\g<1>{patch}"),
        ],
        check_only=check_only,
        changed=changed,
    )
    update_text_file(
        "core-dsp/src/equiliser_core.cpp",
        [(rf'(kVersionString\s*=\s*"){ANY_SEMVER_PATTERN}(")', rf"\g<1>{version}\g<2>")],
        check_only=check_only,
        changed=changed,
    )
    update_text_file(
        "windows/src/main/auto-updater.mjs",
        [(rf'(this\.currentVersion\s*=\s*String\(currentVersion\s*\|\|\s*"){ANY_SEMVER_PATTERN}("\))', rf"\g<1>{version}\g<2>")],
        check_only=check_only,
        changed=changed,
    )
    update_text_file(
        "windows/src/shared/calibration-suite.mjs",
        [(rf"(Equiliser Pro v){ANY_SEMVER_PATTERN}", rf"\g<1>{version}")],
        check_only=check_only,
        changed=changed,
    )

    # 4. Safari manifest, extension manifest, shared constants, i18n, popup HTML
    def mutate_safari_manifest(manifest: dict) -> None:
        manifest["version"] = version
        if isinstance(manifest.get("description"), str):
            manifest["description"] = re.sub(
                rf"(Equiliser Pro v){ANY_SEMVER_PATTERN}",
                rf"\g<1>{version}",
                manifest["description"],
            )
        action = manifest.get("action")
        if isinstance(action, dict) and isinstance(action.get("default_title"), str):
            action["default_title"] = re.sub(
                rf"(Equiliser Pro v){ANY_SEMVER_PATTERN}",
                rf"\g<1>{version}",
                action["default_title"],
            )

    for rel in ("safari/manifest.json", "safari/extension/manifest.json"):
        update_json_file(rel, mutate_safari_manifest, check_only=check_only, changed=changed)

    update_text_file(
        "safari/shared/dsp_core.mjs",
        [
            (rf'(APP_VERSION_STRING\s*=\s*"){ANY_SEMVER_PATTERN}(")', rf"\g<1>{version}\g<2>"),
            (rf'(APP_VERSION_LABEL\s*=\s*"v){ANY_SEMVER_PATTERN}(")', rf"\g<1>{version}\g<2>"),
        ],
        check_only=check_only,
        changed=changed,
    )
    update_text_file(
        "safari/shared/calibration_suite.mjs",
        [(rf"(Equiliser Pro v){ANY_SEMVER_PATTERN}", rf"\g<1>{version}")],
        check_only=check_only,
        changed=changed,
    )
    update_text_file(
        "safari/src/background.js",
        [(rf'(return\s+"){ANY_SEMVER_PATTERN}(";)', rf"\g<1>{version}\g<2>")],
        check_only=check_only,
        changed=changed,
    )
    update_text_file(
        "safari/shared/i18n.mjs",
        [(rf"(v){ANY_SEMVER_PATTERN}", rf"\g<1>{version}")],
        check_only=check_only,
        changed=changed,
    )
    for rel in ("safari/src/popup.html", "safari/extension/popup.html"):
        update_text_file(
            rel,
            [(rf"(v){ANY_SEMVER_PATTERN}", rf"\g<1>{version}")],
            check_only=check_only,
            changed=changed,
        )

    # 5. Root README.md release links, Downloads anchor & badges + PRIVACY_POLICY.md version header
    anchor_ver = version.replace(".", "")
    update_text_file(
        "README.md",
        [
            (rf"(v){ANY_SEMVER_PATTERN}", rf"\g<1>{version}"),
            (r"(#-quick-downloads-v)\d+", rf"\g<1>{anchor_ver}"),
            (r"(#whats-new-in-v)\d+", rf"\g<1>{anchor_ver}"),
        ],
        check_only=check_only,
        changed=changed,
    )
    update_text_file(
        "PRIVACY_POLICY.md",
        [(rf"(\*\*Version:\*\*\s+`){ANY_SEMVER_PATTERN}(`)", rf"\g<1>{version}\g<2>")],
        check_only=check_only,
        changed=changed,
    )

    return changed


def main() -> int:
    parser = argparse.ArgumentParser(description="Sync Equiliser Pro version from root VERSION file.")
    parser.add_argument(
        "--check",
        action="store_true",
        help="Verify all platform version files match VERSION without modifying files.",
    )
    args = parser.parse_args()

    version = read_canonical_version()
    changed = sync_all(version, check_only=args.check)

    if args.check:
        if changed:
            print(f"VERSION DRIFT detected (expected {version}):", file=sys.stderr)
            for item in changed:
                print(f"  - {item}", file=sys.stderr)
            print("Run `python3 scripts/sync_version.py` to synchronize.", file=sys.stderr)
            return 1
        print(f"PASS All platform version files match VERSION ({version})")
        return 0

    if changed:
        print(f"Synced VERSION {version} across {len(changed)} file(s):")
        for item in changed:
            print(f"  - {item}")
    else:
        print(f"All platform files already match VERSION ({version})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
