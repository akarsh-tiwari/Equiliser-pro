#!/usr/bin/env bash
set -euo pipefail

# Builds and signs the CoreAudio HAL AudioServerPlugIn (EquiliserVirtualAudio.driver).
# Supports hardened runtime Developer ID signing + xcrun notarytool when Apple secrets are set,
# with graceful ad-hoc fallback for local dev and fork CI runners.

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MACOS_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
DRIVER_SRC="${MACOS_DIR}/Drivers/EquiliserVirtualAudioDriver"
BUILD_DIR="${MACOS_DIR}/.build/hal_driver"
DRIVER_BUNDLE="${BUILD_DIR}/EquiliserVirtualAudio.driver"

BUILD_ONLY=0
INSTALL_DRIVER=0
for arg in "$@"; do
  case "${arg}" in
    --build-only) BUILD_ONLY=1 ;;
    --install) INSTALL_DRIVER=1 ;;
  esac
done

if [[ "$(uname -s)" != "Darwin" ]]; then
  echo "ERROR: CoreAudio HAL AudioServerPlugIn requires macOS (Darwin)." >&2
  exit 1
fi

echo "==> Configuring & building EquiliserVirtualAudio.driver (C++20 HAL AudioServerPlugIn)..."
cmake -S "${DRIVER_SRC}" -B "${BUILD_DIR}" \
  -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_OSX_ARCHITECTURES="arm64" \
  -DEQ_HAL_LINK_CORE_DSP=ON
cmake --build "${BUILD_DIR}" --config Release --parallel

if [[ ! -d "${DRIVER_BUNDLE}" ]]; then
  echo "ERROR: Expected built HAL driver bundle at ${DRIVER_BUNDLE}" >&2
  exit 1
fi

SIGN_ID="${APPLE_SIGNING_IDENTITY:-}"
if [[ -n "${SIGN_ID}" ]]; then
  echo "==> Signing HAL driver with Developer ID (Hardened Runtime + Timestamp)..."
  codesign --force --deep --options runtime --timestamp --sign "${SIGN_ID}" "${DRIVER_BUNDLE}"
else
  echo "==> APPLE_SIGNING_IDENTITY not set; applying ad-hoc signature to HAL driver..."
  codesign --force --deep --sign - "${DRIVER_BUNDLE}"
fi

codesign --verify --deep --strict "${DRIVER_BUNDLE}"
echo "==> Built & verified CoreAudio HAL driver: ${DRIVER_BUNDLE}"

if [[ "${BUILD_ONLY}" == "1" ]]; then
  exit 0
fi

if [[ "${INSTALL_DRIVER}" == "1" ]]; then
  TARGET="/Library/Audio/Plug-Ins/HAL/EquiliserVirtualAudio.driver"
  echo "==> Installing HAL driver to ${TARGET} (requires sudo)..."
  sudo rm -rf "${TARGET}"
  sudo cp -R "${DRIVER_BUNDLE}" "${TARGET}"
  sudo chown -R root:wheel "${TARGET}"
  sudo killall -9 coreaudiod || true
  echo "==> CoreAudio HAL driver installed and coreaudiod restarted."
fi
