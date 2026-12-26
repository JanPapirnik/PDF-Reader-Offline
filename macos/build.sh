#!/bin/bash
# Sestaví "PDF Reader.app" pro Apple Silicon. Vyžaduje: xcode-select --install
set -euo pipefail
cd "$(dirname "$0")"
APP="build/PDF Reader.app"
rm -rf build
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources" build/AppIcon.iconset
swiftc -O -swift-version 5 -target arm64-apple-macos14.0 main.swift -o "$APP/Contents/MacOS/PDFReader"
cp Info.plist "$APP/Contents/"
for s in 16 32 128 256 512; do
  sips -z $s $s icon.png --out "build/AppIcon.iconset/icon_${s}x${s}.png" >/dev/null
  sips -z $((s*2)) $((s*2)) icon.png --out "build/AppIcon.iconset/icon_${s}x${s}@2x.png" >/dev/null
done
iconutil -c icns build/AppIcon.iconset -o "$APP/Contents/Resources/AppIcon.icns"
codesign --force --sign - "$APP"
codesign --verify --strict "$APP"
ditto -c -k --keepParent "$APP" build/PDF-Reader-macOS.zip
echo "Hotovo: $PWD/$APP"
