#!/usr/bin/env bash
# Instala el .dmg en Aplicaciones, prueba la app y prueba que se actualiza.
set -Eeuo pipefail
trap 'echo "Falla la línea $LINENO: $BASH_COMMAND"' ERR
APP=/Applications/Mozart.app; D=$(mktemp -d)
hdiutil attach -nobrowse -readonly -mountpoint "$D" "$1"
ls -la "$D"; rm -rf "$APP"; ditto "$D/Mozart.app" "$APP"; hdiutil detach "$D"
codesign --verify --deep --strict "$APP" && codesign -dv "$APP" 2>&1 | grep -E 'Signature|Identifier'
lipo -archs "$APP/Contents/MacOS/Mozart"; echo "macOS mínimo: $(defaults read "$APP/Contents/Info" LSMinimumSystemVersion); aquí: $(sw_vers -productVersion) $(uname -m)"
[ "$(defaults read "$APP/Contents/Info" LSMinimumSystemVersion | cut -d. -f1)" -le 12 ] # hay quien tiene macOS 12
node pruebas/windows.js "$APP/Contents/MacOS/Mozart"
node pruebas/mac-actualiza.js "$1" "$APP"
node pruebas/windows.js "$APP/Contents/MacOS/Mozart" actualizada
