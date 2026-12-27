#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
APP_VERSION="$(tr -d '[:space:]' < "$REPO_ROOT/VERSION")"
APP_NAME="Equiliser Pro"
EXEC_NAME="EquiliserMenuBar"
BUILD_ROOT="$SCRIPT_DIR/build"
APP_BUNDLE="$BUILD_ROOT/$APP_NAME.app"
CONTENTS_DIR="$APP_BUNDLE/Contents"
MACOS_DIR="$CONTENTS_DIR/MacOS"
RES_DIR="$CONTENTS_DIR/Resources"
DMG_STAGING="$BUILD_ROOT/dmg_staging"
DMG_OUT="$BUILD_ROOT/Equiliser-Pro-v${APP_VERSION}-macOS-MenuBar.dmg"

echo "Building Equiliser Pro v${APP_VERSION} Menu Bar companion for Apple Silicon (arm64)..."
cd "$SCRIPT_DIR"
swift build -c release --arch arm64 -Xswiftc -O -Xswiftc -whole-module-optimization -Xswiftc -gnone -Xlinker -dead_strip

BIN_PATH="$(swift build -c release --arch arm64 --show-bin-path)/$EXEC_NAME"
if [[ ! -f "$BIN_PATH" ]]; then
    echo "Release binary missing at $BIN_PATH" >&2
    exit 1
fi

rm -rf "$APP_BUNDLE" "$DMG_STAGING" "$DMG_OUT"
mkdir -p "$MACOS_DIR" "$RES_DIR" "$DMG_STAGING"

cp "$BIN_PATH" "$MACOS_DIR/$EXEC_NAME"
strip -S -x "$MACOS_DIR/$EXEC_NAME"
chmod 755 "$MACOS_DIR/$EXEC_NAME"
cp "$SCRIPT_DIR/Resources/Info.plist" "$CONTENTS_DIR/Info.plist"

ICON_SRC="$REPO_ROOT/docs/assets/app-icon.png"
if [[ -f "$ICON_SRC" ]] && command -v sips >/dev/null 2>&1 && command -v iconutil >/dev/null 2>&1; then
    ICONSET_DIR="$BUILD_ROOT/AppIcon.iconset"
    rm -rf "$ICONSET_DIR"
    mkdir -p "$ICONSET_DIR"
    sips -z 16 16     "$ICON_SRC" --out "$ICONSET_DIR/icon_16x16.png"      >/dev/null
    sips -z 32 32     "$ICON_SRC" --out "$ICONSET_DIR/icon_16x16@2x.png"   >/dev/null
    sips -z 32 32     "$ICON_SRC" --out "$ICONSET_DIR/icon_32x32.png"      >/dev/null
    sips -z 64 64     "$ICON_SRC" --out "$ICONSET_DIR/icon_32x32@2x.png"   >/dev/null
    sips -z 128 128   "$ICON_SRC" --out "$ICONSET_DIR/icon_128x128.png"    >/dev/null
    sips -z 256 256   "$ICON_SRC" --out "$ICONSET_DIR/icon_128x128@2x.png" >/dev/null
    sips -z 256 256   "$ICON_SRC" --out "$ICONSET_DIR/icon_256x256.png"    >/dev/null
    sips -z 512 512   "$ICON_SRC" --out "$ICONSET_DIR/icon_256x256@2x.png" >/dev/null
    sips -z 512 512   "$ICON_SRC" --out "$ICONSET_DIR/icon_512x512.png"    >/dev/null
    sips -z 1024 1024 "$ICON_SRC" --out "$ICONSET_DIR/icon_512x512@2x.png" >/dev/null
    iconutil -c icns "$ICONSET_DIR" -o "$RES_DIR/AppIcon.icns"
    rm -rf "$ICONSET_DIR"
fi

if command -v codesign >/dev/null 2>&1; then
    codesign --force --deep --sign - "$APP_BUNDLE"
    codesign --verify --deep --strict "$APP_BUNDLE"
fi

cp -R "$APP_BUNDLE" "$DMG_STAGING/"
ln -s /Applications "$DMG_STAGING/Applications"
if [[ -f "$REPO_ROOT/macos/Resources/GATEKEEPER_INSTRUCTIONS.txt" ]]; then
    cp "$REPO_ROOT/macos/Resources/GATEKEEPER_INSTRUCTIONS.txt" "$DMG_STAGING/README - Gatekeeper & First Launch.txt"
fi

hdiutil create -volname "$APP_NAME v${APP_VERSION}" -srcfolder "$DMG_STAGING" -ov -format UDZO "$DMG_OUT"
rm -rf "$DMG_STAGING"

echo "Successfully built Equiliser Pro Menu Bar v${APP_VERSION}:"
echo "  App Bundle: $APP_BUNDLE"
echo "  Disk Image: $DMG_OUT"
echo "  Gatekeeper Note: Control-click -> Open or run: xattr -cr \"/Applications/$APP_NAME.app\""
