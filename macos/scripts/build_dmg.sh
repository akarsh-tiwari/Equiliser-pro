#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MACOS_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
REPO_ROOT="$(cd "${MACOS_DIR}/.." && pwd)"
RELEASES_DIR="${REPO_ROOT}/releases"
BUNDLE_APP="${MACOS_DIR}/.build/bundle/Equiliser DSP.app"
DMG_STAGING="${MACOS_DIR}/.build/dmg_staging"

EXPECTED_VER="$(tr -d '[:space:]' < "${REPO_ROOT}/VERSION")"
EXPECTED_BUILD="$(grep -E '^CURRENT_PROJECT_VERSION[[:space:]]*=' "${MACOS_DIR}/Resources/Version.xcconfig" | awk -F'=' '{print $2}' | tr -d '[:space:]')"
DMG_OUT="${RELEASES_DIR}/Equiliser-Pro-v${EXPECTED_VER}-macOS.dmg"

echo "==> Building stripped Release .app bundle for Equiliser Pro v${EXPECTED_VER}..."
EQUILISER_NO_LAUNCH=1 EQUILISER_SKIP_INSTALL=1 bash "${SCRIPT_DIR}/install_m4_mac.sh"

if [[ ! -d "${BUNDLE_APP}" ]]; then
  echo "ERROR: Expected built bundle at ${BUNDLE_APP}" >&2
  exit 1
fi

# Verify synced version & build metadata from VERSION and Version.xcconfig
SHORT_VER="$(/usr/libexec/PlistBuddy -c "Print :CFBundleShortVersionString" "${BUNDLE_APP}/Contents/Info.plist")"
BUILD_VER="$(/usr/libexec/PlistBuddy -c "Print :CFBundleVersion" "${BUNDLE_APP}/Contents/Info.plist")"
if [[ "${SHORT_VER}" != "${EXPECTED_VER}" || "${BUILD_VER}" != "${EXPECTED_BUILD}" ]]; then
  echo "ERROR: Expected CFBundleShortVersionString=${EXPECTED_VER} and CFBundleVersion=${EXPECTED_BUILD}, got ${SHORT_VER} (${BUILD_VER})" >&2
  exit 1
fi

# Verify privacy: NSMicrophoneUsageDescription (if present) must explicitly scope usage to opt-in calibration
if MIC_DESC="$(/usr/libexec/PlistBuddy -c "Print :NSMicrophoneUsageDescription" "${BUNDLE_APP}/Contents/Info.plist" 2>/dev/null)"; then
  MIC_LOWER="$(printf '%s' "${MIC_DESC}" | tr '[:upper:]' '[:lower:]')"
  if [[ "${MIC_LOWER}" != *"opt-in"* || "${MIC_LOWER}" != *"calibration"* ]]; then
    echo "ERROR: NSMicrophoneUsageDescription must explicitly scope usage to opt-in acoustic calibration" >&2
    exit 1
  fi
fi

# Verify bundled libequiliser_core.dylib install_name/rpath & signature when present
BUNDLED_DYLIB="${BUNDLE_APP}/Contents/Frameworks/libequiliser_core.dylib"
if [[ -f "${BUNDLED_DYLIB}" ]]; then
  DYLIB_ID="$(otool -D "${BUNDLED_DYLIB}" | tail -n 1 | tr -d '[:space:]')"
  echo "==> Verified bundled core DSP dylib: ${BUNDLED_DYLIB} (id=${DYLIB_ID})"
  if [[ "${DYLIB_ID}" != "@rpath/libequiliser_core.dylib" ]]; then
    install_name_tool -id "@rpath/libequiliser_core.dylib" "${BUNDLED_DYLIB}"
    if [[ -n "${APPLE_SIGNING_IDENTITY:-}" ]]; then
      codesign --force --options runtime --timestamp --sign "${APPLE_SIGNING_IDENTITY}" "${BUNDLED_DYLIB}"
      codesign --force --deep --options runtime --timestamp --sign "${APPLE_SIGNING_IDENTITY}" "${BUNDLE_APP}"
    else
      codesign --force --sign - "${BUNDLED_DYLIB}"
      codesign --force --deep --sign - "${BUNDLE_APP}"
    fi
  fi
  codesign --verify --strict "${BUNDLED_DYLIB}"
fi

codesign --verify --deep --strict "${BUNDLE_APP}"

mkdir -p "${RELEASES_DIR}"
rm -rf "${DMG_STAGING}" "${DMG_OUT}"
mkdir -p "${DMG_STAGING}"

cp -R "${BUNDLE_APP}" "${DMG_STAGING}/Equiliser DSP.app"
ln -s /Applications "${DMG_STAGING}/Applications"

HAL_DRIVER_BUNDLE="${MACOS_DIR}/.build/hal_driver/EquiliserVirtualAudio.driver"
if [[ -d "${HAL_DRIVER_BUNDLE}" ]]; then
  mkdir -p "${DMG_STAGING}/Optional CoreAudio HAL Driver"
  cp -R "${HAL_DRIVER_BUNDLE}" "${DMG_STAGING}/Optional CoreAudio HAL Driver/EquiliserVirtualAudio.driver"
fi

if [[ -f "${MACOS_DIR}/Resources/GATEKEEPER_INSTRUCTIONS.txt" ]]; then
  cp "${MACOS_DIR}/Resources/GATEKEEPER_INSTRUCTIONS.txt" "${DMG_STAGING}/README - Gatekeeper & First Launch.txt"
fi

if [[ -f "${BUNDLE_APP}/Contents/Resources/AppIcon.icns" ]]; then
  cp "${BUNDLE_APP}/Contents/Resources/AppIcon.icns" "${DMG_STAGING}/.VolumeIcon.icns"
fi

echo "==> Creating compressed drag-to-Applications DMG at ${DMG_OUT}..."
hdiutil create \
  -volname "Equiliser Pro v${EXPECTED_VER}" \
  -srcfolder "${DMG_STAGING}" \
  -ov \
  -format UDZO \
  "${DMG_OUT}"

rm -rf "${DMG_STAGING}"

if [[ -n "${APPLE_SIGNING_IDENTITY:-}" ]]; then
  echo "==> Signing DMG with Developer ID (${APPLE_SIGNING_IDENTITY})..."
  codesign --force --timestamp --sign "${APPLE_SIGNING_IDENTITY}" "${DMG_OUT}"
  bash "${SCRIPT_DIR}/notarize_mac.sh" "${DMG_OUT}"
fi

ls -lh "${DMG_OUT}"
echo "==> macOS v${EXPECTED_VER} DMG ready: ${DMG_OUT}"
if [[ -z "${APPLE_SIGNING_IDENTITY:-}" ]]; then
  echo "==> Ad-hoc build Gatekeeper Note: Right-click -> Open (or run xattr -cr \"/Applications/Equiliser DSP.app\")."
else
  echo "==> Developer ID signed & notarization-ready build (zero Gatekeeper warning)."
fi
