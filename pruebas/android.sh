#!/usr/bin/env bash
# Instala el APK en un emulador ya arrancado y comprueba que saca los acordes.
set -euo pipefail
P=io.github.bcbuilds.acordes
adb install -r "$1"
adb shell pm grant $P android.permission.RECORD_AUDIO
adb logcat -c
adb shell am start -W -n $P/.MainActivity
espera() { for _ in $(seq 25); do adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1 && adb shell cat /sdcard/u.xml > ui.xml && grep -q "$1" ui.xml && return; sleep 3; done; adb exec-out screencap -p > android.png; echo "No aparece: $1"; adb logcat -d | grep -iE "AndroidRuntime|chromium" | tail -30; exit 1; }
espera 'Tonalidad: Sol mayor'
echo "OK: analiza el ejemplo"
# Pulsa Escuchar
read -r x1 y1 x2 y2 < <(grep -oE 'text="Escuchar"[^>]*bounds="[^"]+"' ui.xml | head -1 | grep -oE 'bounds=.*' | grep -oE '[0-9]+' | tr '\n' ' '; echo)
adb shell input tap $(((x1+x2)/2)) $(((y1+y2)/2))
espera 'text="Parar"'
echo "OK: el micro se abre"
adb exec-out screencap -p > android.png
