#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MACOS_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
REPO_ROOT="$(cd "${MACOS_DIR}/.." && pwd)"
RELEASES_DIR="${REPO_ROOT}/releases"
BUNDLE_APP="${MACOS_DIR}/.build/bundle/Equiliser DSP.app"
DMG_STAGING="${MACOS_DIR}/.build/dmg_staging"
DMG_OUT="${RELEASES_DIR}/Equiliser-Pro-v1.0.4-macOS.dmg"

echo "==> Building stripped Release .app bundle for Equiliser Pro v1.0.4..."
EQUILISER_NO_LAUNCH=1 EQUILISER_SKIP_INSTALL=1 bash "${SCRIPT_DIR}/install_m4_mac.sh"

if [[ ! -d "${BUNDLE_APP}" ]]; then
  echo "ERROR: Expected built bundle at ${BUNDLE_APP}" >&2
  exit 1
fi

# Verify v1.0.4 metadata (build 5)
SHORT_VER="$(/usr/libexec/PlistBuddy -c "Print :CFBundleShortVersionString" "${BUNDLE_APP}/Contents/Info.plist")"
BUILD_VER="$(/usr/libexec/PlistBuddy -c "Print :CFBundleVersion" "${BUNDLE_APP}/Contents/Info.plist")"
if [[ "${SHORT_VER}" != "1.0.4" || "${BUILD_VER}" != "7" ]]; then
  echo "ERROR: Expected CFBundleShortVersionString=1.0.4 and CFBundleVersion=7, got ${SHORT_VER} (${BUILD_VER})" >&2
  exit 1
fi

# Verify privacy: zero microphone usage description in Info.plist
if /usr/libexec/PlistBuddy -c "Print :NSMicrophoneUsageDescription" "${BUNDLE_APP}/Contents/Info.plist" >/dev/null 2>&1; then
  echo "ERROR: NSMicrophoneUsageDescription must not be present in Info.plist" >&2
  exit 1
fi

codesign --verify --deep --strict "${BUNDLE_APP}"

mkdir -p "${RELEASES_DIR}"
rm -rf "${DMG_STAGING}" "${DMG_OUT}"
mkdir -p "${DMG_STAGING}"

cp -R "${BUNDLE_APP}" "${DMG_STAGING}/Equiliser DSP.app"
ln -s /Applications "${DMG_STAGING}/Applications"

if [[ -f "${MACOS_DIR}/Resources/GATEKEEPER_INSTRUCTIONS.txt" ]]; then
  cp "${MACOS_DIR}/Resources/GATEKEEPER_INSTRUCTIONS.txt" "${DMG_STAGING}/README - Gatekeeper & First Launch.txt"
fi

if [[ -f "${BUNDLE_APP}/Contents/Resources/AppIcon.icns" ]]; then
  cp "${BUNDLE_APP}/Contents/Resources/AppIcon.icns" "${DMG_STAGING}/.VolumeIcon.icns"
fi

echo "==> Creating compressed drag-to-Applications DMG at ${DMG_OUT}..."
hdiutil create \
  -volname "Equiliser Pro v1.0.4" \
  -srcfolder "${DMG_STAGING}" \
  -ov \
  -format UDZO \
  "${DMG_OUT}"

rm -rf "${DMG_STAGING}"
ls -lh "${DMG_OUT}"
echo "==> macOS v1.0.4 DMG ready: ${DMG_OUT}"
echo "==> Gatekeeper First-Open Note: Right-click -> Open (or System Settings -> Privacy & Security -> Open Anyway), or run:"
echo "    xattr -cr \"/Applications/Equiliser DSP.app\""
