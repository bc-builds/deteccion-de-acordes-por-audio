# Mozart

Estudio de práctica para guitarra: saca los acordes de una canción (desde un archivo o por el micrófono), separa voz, batería, bajo, guitarra y piano, mezcla hasta 16 pistas con las que te grabes encima, las guarda (también en WAV) y lleva un metrónomo que sigue el pulso. Todo se hace en el propio aparato, sin enviar el audio a ningún sitio.

## Descargar

- [Instalador para Windows](https://github.com/bc-builds/deteccion-de-acordes-por-audio/releases/latest/download/Mozart-Windows.exe). Si Windows avisa de que no conoce la app: *Más información* → *Ejecutar de todas formas*.
- [App para Android](https://github.com/bc-builds/deteccion-de-acordes-por-audio/releases/latest/download/Mozart-Android.apk). La primera vez hay que permitir instalar apps desconocidas.

Las dos se actualizan solas: cada cambio en `main` se construye, se prueba y se publica con GitHub Actions. En Android la app baja sola el APK nuevo con wifi y lo instala encima al salir de ella (desde Android 12 sin preguntar; antes, pide confirmarlo), sin perder las canciones. Hay que darle permiso una vez. Para eso todas las versiones tienen que llevar la misma firma: va en el secreto `CLAVE_ANDROID` (el `.jks` en base64, contraseña `temporal`, alias `a`), y sin él no se publica.

## Cómo es por dentro

- `index.html`: la app (detector de acordes, pulso, reproductor e interfaz).
- `pistas/`: los dos separadores, que corren en workers: Spleeter (`worker.js`, rápido, 4 pistas) y Demucs (`calidad.js`, mejor, 6 pistas). `modelo/convertir.py` y `modelo/convertir_demucs.py` generan los `.onnx`.
- `escritorio/` y `android/`: los envoltorios para cada sistema.

Para verla en el navegador: `node pruebas/servidor.js`.

## Pruebas

Usan música sintética. Hacen falta Node, ffmpeg y Playwright.

```
node pruebas/motor.js
node pruebas/ritmo.js
ffmpeg -y -i pruebas/mix.wav pruebas/mix.mp3
node pruebas/interfaz.js
```

## Créditos

Ver [pistas/LICENCIAS.txt](pistas/LICENCIAS.txt).
