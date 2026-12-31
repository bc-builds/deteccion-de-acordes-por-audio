#!/usr/bin/env bash
# Construye y firma el APK. Uso: android/construir.sh NUMERO_DE_VERSION
# Necesita ANDROID_HOME (con build-tools y una plataforma) y Java.
set -euo pipefail
cd "$(dirname "$0")"
N=${1:?falta el número de versión}
BT=$(ls -d "$ANDROID_HOME"/build-tools/*/ | grep -E '/[0-9.]+/$' | sort -V | tail -1)
JAR=$(ls "$ANDROID_HOME"/platforms/android-*/android.jar | sort -V | tail -1)
rm -rf salida && mkdir -p salida/assets salida/clases
cp ../index.html salida/assets/
"${BT}aapt2" compile --dir res -o salida/res.zip
"${BT}aapt2" link -o salida/app.apk -I "$JAR" --manifest AndroidManifest.xml -A salida/assets \
  --min-sdk-version 24 --target-sdk-version 34 --version-code "$N" --version-name "1.0.$N" salida/res.zip
javac -encoding UTF-8 --release 11 -classpath "$JAR" -d salida/clases src/*.java
"${BT}d8" --release --min-api 24 --lib "$JAR" --output salida $(find salida/clases -name '*.class')
(cd salida && zip -q app.apk classes.dex)
"${BT}zipalign" -f 4 salida/app.apk salida/alineado.apk
# Clave de un solo uso: la página se actualiza sola sin reinstalar. Solo un cambio en
# la parte Java obligaría a desinstalar e instalar de nuevo.
keytool -genkeypair -keystore salida/clave.jks -storepass temporal -alias a -keyalg RSA -keysize 2048 -validity 10000 -dname CN=Acordes
"${BT}apksigner" sign --ks salida/clave.jks --ks-pass pass:temporal --out salida/Acordes-al-oido-Android.apk salida/alineado.apk
"${BT}apksigner" verify salida/Acordes-al-oido-Android.apk
