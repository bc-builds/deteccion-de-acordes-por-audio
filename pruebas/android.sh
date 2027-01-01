#!/usr/bin/env bash
# Instala el APK en un emulador ya arrancado y comprueba que saca los acordes.
set -euo pipefail
P=io.github.bcbuilds.acordes
adb install -r "$1"
adb shell pm grant $P android.permission.RECORD_AUDIO
adb logcat -c
adb shell am start -W -n $P/.MainActivity
espera() { for _ in $(seq 50); do adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1 && adb shell cat /sdcard/u.xml > ui.xml && grep -q "$1" ui.xml && return; sleep 3; done; adb exec-out screencap -p > android.png; echo "No aparece: $1"; grep -oE 'text="[^"]+"' ui.xml | tr "\n" " "; adb logcat -d | grep -iE "AndroidRuntime|chromium" | tail -30; exit 1; }
espera 'Tonalidad: Sol mayor'
echo "OK: analiza el ejemplo"
pulsa() { # toca el elemento con ese texto
  read -r x1 y1 x2 y2 < <(grep -oE "text=\"$1\"[^>]*bounds=\"[^\"]+\"" ui.xml | tail -1 | grep -oE 'bounds=.*' | grep -oE '[0-9]+' | tr '\n' ' '; echo)
  adb shell input tap $(((x1+x2)/2)) $(((y1+y2)/2))
}
baja() { for _ in 1 2 3 4; do adb shell input swipe 500 1600 500 500 300; sleep 1; done; }
sube() { for _ in 1 2 3 4; do adb shell input swipe 500 700 500 1900 300; sleep 1; done; }
pulsa Pistas
espera 'text="Rápida, 4 pistas'
adb shell input swipe 500 1500 500 900 300; sleep 1
espera 'text="Rápida, 4 pistas'
pulsa 'Rápida, 4 pistas[^"]*'
espera 'text="Mezclador"'
echo "OK: separa las pistas"
adb exec-out screencap -p > android.png
baja
espera 'text="Guardar las pistas en WAV"'
pulsa 'Guardar las pistas en WAV'
sleep 8; adb shell 'ls -l /sdcard/Download/Mozart/' || true
espera 'Guardadas en Descargas'
adb shell 'ls -l /sdcard/Download/Mozart/' | tee wav.txt
[ "$(grep -c '\.wav' wav.txt)" = 4 ]
adb shell 'head -c 4 "/sdcard/Download/Mozart/Canción de ejemplo - Bajo.wav"' | grep -q RIFF
echo "OK: guarda los 4 WAV"
sleep 5
adb shell am force-stop $P
adb shell am start -W -n $P/.MainActivity
espera 'Tonalidad: Sol mayor'; sleep 2
pulsa 'Mis canciones'
espera 'text="Borrar'
pulsa 'Canción de ejemplo[^"]*'
espera 'text="Mezclador"'
echo "OK: la canción separada sigue ahí al volver a abrir la app"
sleep 2; baja
espera 'text="Grabar pista"'
pulsa 'Grabar pista'
espera 'text="Parar de grabar"'; sleep 2
pulsa 'Parar de grabar'
espera 'text="5 de 16 pistas"'
echo "OK: graba una pista encima"
# el emulador dice tener poca memoria o mucha según la máquina; si la ofrece, se prueba entera
baja
if grep -q 'text="Separar con más calidad"' ui.xml; then
  pulsa 'Separar con más calidad'
  for i in 1 2 3 4; do (espera 'de 16 pistas') > /dev/null 2>&1 && break; done
  baja; espera 'text="7 de 16 pistas"'; echo "OK: máxima calidad, 6 pistas"
fi
sube
espera 'text="Escuchar"'
pulsa Escuchar
espera 'text="Parar"'
echo "OK: el micro se abre"
