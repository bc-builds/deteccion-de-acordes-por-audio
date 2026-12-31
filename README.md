# Mozart

Estudio de práctica para guitarra: saca los acordes de una canción (desde un archivo o por el micrófono), separa voz, batería, bajo y guitarra, y lleva un metrónomo que sigue el pulso. Todo se hace en el propio aparato, sin enviar el audio a ningún sitio.

## Descargar

- [Instalador para Windows](https://github.com/bc-builds/deteccion-de-acordes-por-audio/releases/latest/download/Mozart-Windows.exe). Si Windows avisa de que no conoce la app: *Más información* → *Ejecutar de todas formas*.
- [App para Android](https://github.com/bc-builds/deteccion-de-acordes-por-audio/releases/latest/download/Mozart-Android.apk). La primera vez hay que permitir instalar apps desconocidas.

Las dos se actualizan solas: cada cambio en `main` se construye, se prueba y se publica con GitHub Actions. En Android se actualiza la página; si cambia la parte interna (`android/` o `pistas/`), hay que desinstalar e instalar el APK nuevo.

## Cómo es por dentro

- `index.html`: la app (detector de acordes, pulso, reproductor e interfaz).
- `pistas/`: el separador de pistas, que corre en un worker. `modelo/convertir.py` genera los `.onnx`.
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
