#!/usr/bin/env bash
# Instala el APK en un emulador ya arrancado y comprueba que saca los acordes.
set -Eeuo pipefail
trap 'echo "Falla la línea $LINENO: $BASH_COMMAND"' ERR
P=io.github.bcbuilds.acordes
adb install -r "$1"
adb shell pm grant $P android.permission.RECORD_AUDIO
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
adb logcat -c
adb shell am start -W -n $P/.MainActivity
mira() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1 && adb exec-out cat /sdcard/u.xml | tr -d '\000' > ui.xml; }
falla() { adb exec-out screencap -p > android.png; echo "No aparece: $1"; grep -aoE 'text="[^"]+"[^>]*bounds="[^"]+"' ui.xml | sed -E 's/ resource-id.*(bounds)/ \1/' || true; adb logcat -d | grep -aiE "FATAL|chromium|lowmemory|has died" | tail -30; exit 1; }
espera() { for _ in $(seq "${2:-50}"); do if mira && grep -aq "$1" ui.xml; then return 0; fi; sleep 2; done; falla "$1"; }
espera 'Tonalidad: Sol mayor'
echo "OK: analiza el ejemplo"
pulsa() { # toca el último elemento con ese texto
  local b; for _ in 1 2 3 4 5; do
    b=$(grep -aoE "text=\"$1\"[^>]*bounds=\"[^\"]+\"" ui.xml | grep -av '\[0,0\]\[0,0\]' | tail -1 | grep -aoE 'bounds=.*' | grep -aoE '[0-9]+' | tr '\n' ' ' || true)
    if [ -n "$b" ]; then read -r x1 y1 x2 y2 <<< "$b"; echo "  toca «$1» en $b"; adb shell input tap $(((x1+x2)/2)) $(((y1+y2)/2)); return 0; fi
    sleep 2; mira || true
  done; falla "pulsar $1"
}
baja() { for _ in 1 2 3 4; do adb shell input swipe 500 1600 500 500 300; sleep 1; done; }
sube() { for _ in 1 2 3 4; do adb shell input swipe 500 700 500 1900 300; sleep 1; done; }
pulsa Pistas
espera 'text="Separar las pistas'
adb shell input swipe 500 1500 500 900 300; sleep 1
espera 'text="Separar las pistas'
pulsa 'Separar las pistas[^"]*'
espera 'text="Mezclador"' 150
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
sleep 2; sube
pulsa Acordes
# la lista de botones que da Android a veces se queda vieja al cambiar de pestaña: mover la pantalla la refresca
for _ in 1 2 3 4 5; do sleep 2; if mira && grep -aq 'text="Modo atril"' ui.xml; then break; fi; echo "  muevo la pantalla"; adb shell input swipe 500 1500 500 1200 300; sleep 1; adb shell input swipe 500 1200 500 1700 300; done
espera 'text="Modo atril"'
pulsa 'Modo atril'
espera 'text="Salir"'; espera 'Luego, en '
adb exec-out screencap -p > atril.png
adb shell input keyevent BACK
espera 'text="Modo atril"'
echo "OK: modo atril, y Atrás vuelve a la app"
pulsa Pistas
sleep 2; baja
espera 'text="Grabar pista"'
pulsa 'Grabar pista'
espera 'text="Parar de grabar"'; sleep 2
pulsa 'Parar de grabar'
espera 'text="5 de 16 pistas"'
echo "OK: graba una pista encima"
sube
espera 'text="Escuchar"'
pulsa Escuchar
espera 'text="Parar"'
echo "OK: el micro se abre"
