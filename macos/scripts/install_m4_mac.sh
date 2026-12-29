#!/usr/bin/env bash
set -euo pipefail

# Native Apple Silicon release builder and bundle installer for Equiliser Pro.

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MACOS_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
REPO_ROOT="$(cd "${MACOS_DIR}/.." && pwd)"
APP_VERSION="$(tr -d '[:space:]' < "${REPO_ROOT}/VERSION")"

if [[ "$(uname -s)" != "Darwin" ]]; then
  echo "Error: install_m4_mac.sh requires macOS (Darwin) with Xcode Command Line Tools."
  exit 1
fi

if ! command -v swift >/dev/null 2>&1; then
  echo "Xcode Command Line Tools not found. Triggering 'xcode-select --install'..."
  xcode-select --install
  exit 1
fi

ARCH="$(uname -m)"
echo "==> Building Equiliser Pro v${APP_VERSION} for macOS (${ARCH} Release)..."
cd "${MACOS_DIR}"

if [[ "${ARCH}" == "arm64" ]]; then
  swift build -c release --arch arm64 -Xswiftc -O -Xswiftc -whole-module-optimization -Xswiftc -gnone -Xlinker -dead_strip
  BIN_DIR="$(swift build -c release --arch arm64 --show-bin-path)"
else
  swift build -c release -Xswiftc -O -Xswiftc -whole-module-optimization -Xswiftc -gnone -Xlinker -dead_strip
  BIN_DIR="$(swift build -c release --show-bin-path)"
fi

BIN_PATH="${BIN_DIR}/EquiliserMac"
if [[ ! -f "${BIN_PATH}" ]]; then
  echo "ERROR: Built EquiliserMac binary not found at ${BIN_PATH}" >&2
  exit 1
fi

APP_NAME="Equiliser DSP.app"
STAGE_DIR="${MACOS_DIR}/.build/bundle"
APP_BUNDLE="${STAGE_DIR}/${APP_NAME}"

rm -rf "${APP_BUNDLE}"
mkdir -p "${APP_BUNDLE}/Contents/MacOS"
mkdir -p "${APP_BUNDLE}/Contents/Frameworks"
mkdir -p "${APP_BUNDLE}/Contents/Resources"

cp "${BIN_PATH}" "${APP_BUNDLE}/Contents/MacOS/EquiliserMac"
strip -S -x "${APP_BUNDLE}/Contents/MacOS/EquiliserMac"
chmod 755 "${APP_BUNDLE}/Contents/MacOS/EquiliserMac"
cp "${MACOS_DIR}/Resources/Info.plist" "${APP_BUNDLE}/Contents/Info.plist"

# Bundle shared C++20 SIMD libequiliser_core.dylib into Contents/Frameworks and fix @rpath/install_name
CORE_DYLIB_SRC="${REPO_ROOT}/core-dsp/build/libequiliser_core.dylib"
if [[ ! -f "${CORE_DYLIB_SRC}" && -f "${SCRIPT_DIR}/build_core_dsp_mac.sh" ]]; then
  echo "==> Building libequiliser_core.dylib for bundling..."
  bash "${SCRIPT_DIR}/build_core_dsp_mac.sh" || echo "::warning::libequiliser_core.dylib build failed; falling back to AccelerateDspKernel"
fi
if [[ -f "${CORE_DYLIB_SRC}" ]]; then
  CORE_DYLIB_DEST="${APP_BUNDLE}/Contents/Frameworks/libequiliser_core.dylib"
  cp "${CORE_DYLIB_SRC}" "${CORE_DYLIB_DEST}"
  chmod 755 "${CORE_DYLIB_DEST}"
  if command -v install_name_tool >/dev/null 2>&1; then
    install_name_tool -id "@rpath/libequiliser_core.dylib" "${CORE_DYLIB_DEST}"
    if ! otool -l "${APP_BUNDLE}/Contents/MacOS/EquiliserMac" 2>/dev/null | grep -q "@executable_path/../Frameworks"; then
      install_name_tool -add_rpath "@executable_path/../Frameworks" "${APP_BUNDLE}/Contents/MacOS/EquiliserMac" || true
    fi
  fi
  echo "==> Bundled libequiliser_core.dylib into Contents/Frameworks/"
else
  echo "::warning::libequiliser_core.dylib not found; app will use built-in AccelerateDspKernel fallback"
fi

# Bundle English (en) & Hindi (hi) localization resources, Community fallback JSON & Gatekeeper guide
for LPROJ in en.lproj hi.lproj; do
  if [[ -d "${MACOS_DIR}/Resources/${LPROJ}" ]]; then
    cp -R "${MACOS_DIR}/Resources/${LPROJ}" "${APP_BUNDLE}/Contents/Resources/${LPROJ}"
  fi
done
if [[ -f "${MACOS_DIR}/Resources/community_presets.json" ]]; then
  cp "${MACOS_DIR}/Resources/community_presets.json" "${APP_BUNDLE}/Contents/Resources/community_presets.json"
fi
if [[ -f "${MACOS_DIR}/Resources/GATEKEEPER_INSTRUCTIONS.txt" ]]; then
  cp "${MACOS_DIR}/Resources/GATEKEEPER_INSTRUCTIONS.txt" "${APP_BUNDLE}/Contents/Resources/GATEKEEPER_INSTRUCTIONS.txt"
fi

# NOTE: Swift Package Manager cannot produce a signed sandboxed .appex AUv3 extension bundle with
# entitlements (requires an Xcode App Extension target + provisioning profile). We stage AUv3Info.plist
# as reference metadata only until an Xcode .appex target is built and embedded under Contents/PlugIns/.
if [[ -f "${MACOS_DIR}/Resources/AUv3Info.plist" ]]; then
  cp "${MACOS_DIR}/Resources/AUv3Info.plist" "${APP_BUNDLE}/Contents/Resources/AUv3Info.plist"
fi
AUV3_APPEX="${MACOS_DIR}/.build/auv3/EquiliserAUv3.appex"
if [[ -d "${AUV3_APPEX}" ]]; then
  mkdir -p "${APP_BUNDLE}/Contents/PlugIns"
  cp -R "${AUV3_APPEX}" "${APP_BUNDLE}/Contents/PlugIns/EquiliserAUv3.appex"
fi
HAL_DRIVER_BUNDLE="${MACOS_DIR}/.build/hal_driver/EquiliserVirtualAudio.driver"
if [[ -d "${HAL_DRIVER_BUNDLE}" ]]; then
  mkdir -p "${APP_BUNDLE}/Contents/Resources/Drivers"
  cp -R "${HAL_DRIVER_BUNDLE}" "${APP_BUNDLE}/Contents/Resources/Drivers/EquiliserVirtualAudio.driver"
fi

if [[ -f "${MACOS_DIR}/Resources/AppIcon.icns" ]]; then
  cp "${MACOS_DIR}/Resources/AppIcon.icns" "${APP_BUNDLE}/Contents/Resources/AppIcon.icns"
else
  ICON_SRC="${REPO_ROOT}/docs/assets/logo.png"
  [[ -f "${ICON_SRC}" ]] || ICON_SRC="${REPO_ROOT}/docs/assets/app-icon.png"
  if [[ -f "${ICON_SRC}" ]] && command -v sips >/dev/null 2>&1 && command -v iconutil >/dev/null 2>&1; then
    ICONSET_DIR="${STAGE_DIR}/AppIcon.iconset"
    rm -rf "${ICONSET_DIR}"
    mkdir -p "${ICONSET_DIR}"
    sips -z 16 16     "${ICON_SRC}" --out "${ICONSET_DIR}/icon_16x16.png"      >/dev/null
    sips -z 32 32     "${ICON_SRC}" --out "${ICONSET_DIR}/icon_16x16@2x.png"   >/dev/null
    sips -z 32 32     "${ICON_SRC}" --out "${ICONSET_DIR}/icon_32x32.png"      >/dev/null
    sips -z 64 64     "${ICON_SRC}" --out "${ICONSET_DIR}/icon_32x32@2x.png"   >/dev/null
    sips -z 128 128   "${ICON_SRC}" --out "${ICONSET_DIR}/icon_128x128.png"    >/dev/null
    sips -z 256 256   "${ICON_SRC}" --out "${ICONSET_DIR}/icon_128x128@2x.png" >/dev/null
    sips -z 256 256   "${ICON_SRC}" --out "${ICONSET_DIR}/icon_256x256.png"    >/dev/null
    sips -z 512 512   "${ICON_SRC}" --out "${ICONSET_DIR}/icon_256x256@2x.png" >/dev/null
    sips -z 512 512   "${ICON_SRC}" --out "${ICONSET_DIR}/icon_512x512.png"    >/dev/null
    sips -z 1024 1024 "${ICON_SRC}" --out "${ICONSET_DIR}/icon_512x512@2x.png" >/dev/null
    iconutil -c icns "${ICONSET_DIR}" -o "${APP_BUNDLE}/Contents/Resources/AppIcon.icns"
    rm -rf "${ICONSET_DIR}"
  fi
fi

for TMPL_ICON in MenuBarIconTemplate.png MenuBarIconTemplate@2x.png; do
  if [[ -f "${MACOS_DIR}/Resources/${TMPL_ICON}" ]]; then
    cp "${MACOS_DIR}/Resources/${TMPL_ICON}" "${APP_BUNDLE}/Contents/Resources/${TMPL_ICON}"
  fi
done

SIGN_ID="${APPLE_SIGNING_IDENTITY:-}"
# Sign nested Mach-O libraries/plugins inside-out before signing the outer .app bundle.
if [[ -f "${APP_BUNDLE}/Contents/Frameworks/libequiliser_core.dylib" ]]; then
  if [[ -n "${SIGN_ID}" ]]; then
    codesign --force --options runtime --timestamp --sign "${SIGN_ID}" "${APP_BUNDLE}/Contents/Frameworks/libequiliser_core.dylib"
  else
    codesign --force --sign - "${APP_BUNDLE}/Contents/Frameworks/libequiliser_core.dylib"
  fi
fi
if [[ -d "${APP_BUNDLE}/Contents/PlugIns/EquiliserAUv3.appex" ]]; then
  if [[ -n "${SIGN_ID}" ]]; then
    codesign --force --options runtime --timestamp --sign "${SIGN_ID}" "${APP_BUNDLE}/Contents/PlugIns/EquiliserAUv3.appex"
  else
    codesign --force --sign - "${APP_BUNDLE}/Contents/PlugIns/EquiliserAUv3.appex"
  fi
fi
if [[ -n "${SIGN_ID}" ]]; then
  echo "==> Signing Release .app with Developer ID (${SIGN_ID}, Hardened Runtime)..."
  codesign --force --deep --options runtime --timestamp --sign "${SIGN_ID}" "${APP_BUNDLE}"
else
  echo "==> APPLE_SIGNING_IDENTITY not set; applying ad-hoc signature..."
  codesign --force --deep --sign - "${APP_BUNDLE}"
fi
codesign --verify --deep --strict "${APP_BUNDLE}"

if [[ "${EQUILISER_SKIP_INSTALL:-0}" == "1" ]]; then
  echo "==> Built & signed Release bundle at: ${APP_BUNDLE}"
  exit 0
fi

pkill -x EquiliserMac >/dev/null 2>&1 || true

INSTALL_TARGET="/Applications/${APP_NAME}"
if [[ -w "/Applications" ]]; then
  rm -rf "${INSTALL_TARGET}"
  cp -R "${APP_BUNDLE}" "${INSTALL_TARGET}"
  xattr -cr "${INSTALL_TARGET}" >/dev/null 2>&1 || true
  touch "${INSTALL_TARGET}"
  echo "==> Installed Equiliser Pro v${APP_VERSION} to: ${INSTALL_TARGET}"
else
  USER_APPS="${HOME}/Applications"
  mkdir -p "${USER_APPS}"
  INSTALL_TARGET="${USER_APPS}/${APP_NAME}"
  rm -rf "${INSTALL_TARGET}"
  cp -R "${APP_BUNDLE}" "${INSTALL_TARGET}"
  xattr -cr "${INSTALL_TARGET}" >/dev/null 2>&1 || true
  echo "==> Installed Equiliser Pro v${APP_VERSION} to: ${INSTALL_TARGET}"
fi

if [[ "${EQUILISER_NO_LAUNCH:-0}" != "1" ]]; then
  echo "==> Launching Equiliser Pro v${APP_VERSION}..."
  open "${INSTALL_TARGET}"
fi
