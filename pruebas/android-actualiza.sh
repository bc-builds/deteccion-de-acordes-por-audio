#!/usr/bin/env bash
# Comprueba que Mozart se actualiza sola. «baja»: una versión vieja encuentra y baja la publicada.
# «instala»: con una versión nueva ya bajada, se pone al salir de la app y no se pierde ninguna canción.
set -Eeuo pipefail
trap 'echo "Falla la línea $LINENO: $BASH_COMMAND"; adb logcat -d | grep -aE "Mozart|PackageInstaller|FATAL" | tail -30; adb exec-out screencap -p > android.png' ERR
P=io.github.bcbuilds.acordes
abre() { adb shell am start -W -n $P/.MainActivity > /dev/null; }
mira() { adb shell uiautomator dump /sdcard/u.xml > /dev/null 2>&1 && adb exec-out cat /sdcard/u.xml | tr -d '\000' > ui.xml; }
espera() { for _ in $(seq 30); do if mira && grep -aq "$1" ui.xml; then return 0; fi; sleep 2; done; echo "No aparece: $1"; grep -aoE 'text="[^"]+"' ui.xml | head -30; return 1; }
version() { adb shell dumpsys package $P | grep -oE 'versionCode=[0-9]+' | head -1 | cut -d= -f2; }
adb logcat -c
if [ "$1" = baja ]; then
  adb install "$2"; abre
  for i in $(seq 90); do
    L=$(adb logcat -d -s Mozart | grep -aE 'bajada la versión|misma firma' || true); [ -n "$L" ] && break
    [ "$i" != 90 ]; sleep 2
  done
  echo "OK: encuentra y baja la versión publicada: ${L##*: }"
  adb uninstall $P
else
  N=$(grep -oE '[0-9]+' <<< "$(basename "$2")"); adb root > /dev/null; sleep 3; adb wait-for-device
  adb shell am force-stop $P
  U=$(adb shell stat -c %U /data/data/$P/files | tr -d '\r'); adb push "$2" "/data/data/$P/files/Mozart-$N.apk" > /dev/null
  adb shell "chown $U:$U /data/data/$P/files/Mozart-$N.apk && restorecon /data/data/$P/files/Mozart-$N.apk"
  abre; espera 'lista para instalar'; echo "OK: sin permiso, avisa y ofrece instalarla"
  adb shell appops set $P REQUEST_INSTALL_PACKAGES allow; sleep 2; abre
  espera 'Se pondrá sola'; sleep 6; adb exec-out screencap -p > android-aviso.png
  A=$(version); adb shell input keyevent HOME
  for i in $(seq 60); do V=$(version || true); [ "$V" = "$N" ] && break; [ "$i" != 60 ]; sleep 2; done
  echo "OK: al salir se actualiza sola, de la $A a la $V, sin preguntar"
  adb shell input swipe 500 2000 500 400 300; sleep 4; adb exec-out screencap -p > android-icono.png
  abre; espera 'Tonalidad: Sol mayor'; espera 'Mis canciones'
  B=; for _ in 1 2 3 4 5; do # el botón puede no estar colocado todavía
    B=$(grep -aoE 'text="Mis canciones"[^>]*bounds="[^"]+"' ui.xml | grep -av '\[0,0\]\[0,0\]' | tail -1 | grep -aoE 'bounds=.*' | grep -aoE '[0-9]+' | tr '\n' ' ' || true)
    [ -n "$B" ] && break; sleep 2; mira || true
  done
  read -r a b c d <<< "$B"
  adb shell input tap $(((a+c)/2)) $(((b+d)/2)); espera 'text="Borrar'; grep -aq larga ui.xml
  echo "OK: las canciones guardadas siguen ahí"
fi
