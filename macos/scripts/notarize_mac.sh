#!/usr/bin/env bash
set -euo pipefail

# Notarization helper for Equiliser Pro macOS (.app / .dmg / .driver) using Apple xcrun notarytool.
# Eliminates Gatekeeper / xattr -cr warnings when Apple Developer ID credentials are present.
# Gracefully skips notarization (exiting 0 with a clear notice) when CI secrets are not configured.
#
# Supported credential modes:
#   Mode A (App Store Connect API Key — recommended for GitHub Actions):
#     APPLE_NOTARY_KEY_BASE64, APPLE_NOTARY_KEY_ID, APPLE_NOTARY_ISSUER_ID
#   Mode B (Apple ID + App-Specific Password):
#     APPLE_ID, APPLE_TEAM_ID, APPLE_APP_SPECIFIC_PASSWORD

TARGET_PATH="${1:-}"
if [[ -z "${TARGET_PATH}" || ! -e "${TARGET_PATH}" ]]; then
  echo "Usage: $0 <path-to-dmg-or-app-bundle>" >&2
  exit 1
fi

if [[ "$(uname -s)" != "Darwin" ]]; then
  echo "ERROR: xcrun notarytool requires macOS (Darwin)." >&2
  exit 1
fi

SIGN_ID="${APPLE_SIGNING_IDENTITY:-}"
if [[ -z "${SIGN_ID}" ]]; then
  echo "::notice::APPLE_SIGNING_IDENTITY not configured; skipping xcrun notarytool notarization (ad-hoc build)."
  exit 0
fi

SUBMIT_PATH="${TARGET_PATH}"
TEMP_ZIP=""
cleanup() {
  if [[ -n "${TEMP_ZIP}" && -f "${TEMP_ZIP}" ]]; then
    rm -f "${TEMP_ZIP}"
  fi
  if [[ -n "${TEMP_KEY_FILE:-}" && -f "${TEMP_KEY_FILE}" ]]; then
    rm -f "${TEMP_KEY_FILE}"
  fi
}
trap cleanup EXIT

if [[ -d "${TARGET_PATH}" ]]; then
  TEMP_ZIP="$(mktemp -t equiliser_notary).zip"
  rm -f "${TEMP_ZIP}"
  ditto -c -k --keepParent "${TARGET_PATH}" "${TEMP_ZIP}"
  SUBMIT_PATH="${TEMP_ZIP}"
fi

if [[ -n "${APPLE_NOTARY_KEY_BASE64:-}" && -n "${APPLE_NOTARY_KEY_ID:-}" && -n "${APPLE_NOTARY_ISSUER_ID:-}" ]]; then
  TEMP_KEY_FILE="$(mktemp -t AuthKey).p8"
  if ! printf '%s' "${APPLE_NOTARY_KEY_BASE64}" | tr -d '[:space:]' | base64 --decode > "${TEMP_KEY_FILE}"; then
    echo "ERROR: Failed to base64-decode APPLE_NOTARY_KEY_BASE64." >&2
    exit 1
  fi
  if [[ ! -s "${TEMP_KEY_FILE}" ]]; then
    echo "ERROR: Decoded APPLE_NOTARY_KEY_BASE64 key file is empty." >&2
    exit 1
  fi
  echo "==> Submitting ${TARGET_PATH} to Apple Notary Service via API Key..."
  xcrun notarytool submit "${SUBMIT_PATH}" \
    --key "${TEMP_KEY_FILE}" \
    --key-id "${APPLE_NOTARY_KEY_ID}" \
    --issuer "${APPLE_NOTARY_ISSUER_ID}" \
    --wait
elif [[ -n "${APPLE_NOTARY_KEY_PATH:-}" && -f "${APPLE_NOTARY_KEY_PATH}" && -n "${APPLE_NOTARY_KEY_ID:-}" && -n "${APPLE_NOTARY_ISSUER_ID:-}" ]]; then
  echo "==> Submitting ${TARGET_PATH} to Apple Notary Service via API Key file..."
  xcrun notarytool submit "${SUBMIT_PATH}" \
    --key "${APPLE_NOTARY_KEY_PATH}" \
    --key-id "${APPLE_NOTARY_KEY_ID}" \
    --issuer "${APPLE_NOTARY_ISSUER_ID}" \
    --wait
elif [[ -n "${APPLE_ID:-}" && -n "${APPLE_TEAM_ID:-}" && -n "${APPLE_APP_SPECIFIC_PASSWORD:-}" ]]; then
  echo "==> Submitting ${TARGET_PATH} to Apple Notary Service via Apple ID..."
  xcrun notarytool submit "${SUBMIT_PATH}" \
    --apple-id "${APPLE_ID}" \
    --team-id "${APPLE_TEAM_ID}" \
    --password "${APPLE_APP_SPECIFIC_PASSWORD}" \
    --wait
else
  echo "::notice::Apple Notary credentials not configured; skipping xcrun notarytool submission."
  exit 0
fi

echo "==> Stapling notarization ticket to ${TARGET_PATH}..."
xcrun stapler staple "${TARGET_PATH}"
xcrun stapler validate "${TARGET_PATH}"

if [[ "${TARGET_PATH}" == *.app ]]; then
  spctl --assess --type execute --verbose "${TARGET_PATH}"
elif [[ "${TARGET_PATH}" == *.dmg ]]; then
  spctl --assess --type open --context context:primary-signature --verbose "${TARGET_PATH}"
fi

echo "==> Notarization & stapling complete (zero Gatekeeper warning): ${TARGET_PATH}"
