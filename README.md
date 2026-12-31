# deteccion-de-acordes-por-audio

**Acordes al oído**: app web que saca los acordes de una canción por el micrófono o desde un archivo de audio, y enseña su posición en la guitarra.

## Descargar

- [Instalador para Windows](https://github.com/bc-builds/deteccion-de-acordes-por-audio/releases/latest/download/Acordes-al-oido-Windows.exe). Si Windows avisa de que no conoce la app: *Más información* → *Ejecutar de todas formas*.
- [App para Android](https://github.com/bc-builds/deteccion-de-acordes-por-audio/releases/latest/download/Acordes-al-oido-Android.apk). La primera vez hay que permitir instalar apps desconocidas.

Las dos se actualizan solas: cada cambio en `main` se construye, se prueba y se publica con GitHub Actions.

## Cómo es por dentro

La app es `index.html`, que también funciona en el navegador. `escritorio/` la empaqueta para Windows y `android/` para Android. El audio se analiza en el propio dispositivo.

## Pruebas

Usan música sintética, no canciones reales. Hacen falta Node, ffmpeg y Playwright.

```
node pruebas/motor.js
ffmpeg -y -i pruebas/mix.wav pruebas/mix.mp3
node pruebas/interfaz.js
```
