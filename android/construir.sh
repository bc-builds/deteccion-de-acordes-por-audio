#!/usr/bin/env bash
# Construye y firma el APK. Uso: android/construir.sh NUMERO_DE_VERSION
# Necesita ANDROID_HOME (con build-tools y una plataforma) y Java.
set -euo pipefail
cd "$(dirname "$0")"
N=${1:?falta el número de versión}
BT=$(ls -d "$ANDROID_HOME"/build-tools/*/ | grep -E '/[0-9.]+/$' | sort -V | tail -1)
JAR=$(ls "$ANDROID_HOME"/platforms/android-*/android.jar | sort -V | tail -1)
rm -rf salida && mkdir -p salida/assets salida/clases
mkdir salida/assets/pistas
cp ../index.html salida/assets/
cp ../pistas/*.onnx ../pistas/LICENCIAS.txt salida/assets/pistas/
# motor de las redes para Android (onnxruntime, de Microsoft, MIT)
ORT=onnxruntime-android-1.31.1
curl -sSfL --retry 3 -o salida/ort.aar "https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.31.1/$ORT.aar"
echo "d4d50660300ed2c4f38ffdfd5ab5bfa3a22f995f282dda24f42ea3ea55467b49  salida/ort.aar" | sha256sum -c --quiet
unzip -q salida/ort.aar classes.jar 'jni/*' -d salida/ort && rm -r salida/ort/jni/x86 && mv salida/ort/jni salida/lib
javac -encoding UTF-8 --release 11 -classpath "$JAR:salida/ort/classes.jar" -d salida/clases src/*.java
"${BT}d8" --release --min-api 24 --lib "$JAR" --output salida salida/ort/classes.jar $(find salida/clases -name '*.class')
# Con el secreto CLAVE_ANDROID (un .jks en base64) los APK nuevos se instalan encima de los viejos.
# Sin él se usa una clave de un solo uso y hay que desinstalar antes, lo que borra las canciones guardadas.
if [ -n "${CLAVE_ANDROID:-}" ]; then echo "$CLAVE_ANDROID" | base64 -di > salida/clave.jks; echo "Firma fija"
else echo "Firma de un solo uso"; keytool -genkeypair -keystore salida/clave.jks -storepass temporal -alias a -keyalg RSA -keysize 2048 -validity 10000 -dname CN=Mozart; fi
# Además de la versión pedida se pueden construir otras con la misma clave, para probar que se actualiza
for V in "$N" ${OTRAS:-}; do
  rm -f salida/app.apk; cp ../index.html salida/assets/
  sed -i "s/\(mozart-version\" content=\"\)0/\1$V/" salida/assets/index.html && grep -q "mozart-version\" content=\"$V\"" salida/assets/index.html
  "${BT}aapt2" compile --dir res -o salida/res.zip
  "${BT}aapt2" link -o salida/app.apk -I "$JAR" --manifest AndroidManifest.xml -A salida/assets \
    --min-sdk-version 24 --target-sdk-version 34 --version-code "$V" --version-name "1.0.$V" salida/res.zip
  (cd salida && zip -qr app.apk classes*.dex lib)
  "${BT}zipalign" -f 4 salida/app.apk salida/alineado.apk
  "${BT}apksigner" sign --ks salida/clave.jks --ks-pass pass:temporal --out "salida/Mozart-$V.apk" salida/alineado.apk
  "${BT}apksigner" verify "salida/Mozart-$V.apk"
done
mv "salida/Mozart-$N.apk" salida/Mozart-Android.apk
rm salida/clave.jks
