# deteccion-de-acordes-por-audio

**Acordes al oído**: app web que saca los acordes de una canción por el micrófono o desde un archivo de audio, y enseña su posición en la guitarra.

Todo está en `index.html`: ábrelo en el navegador, no hay que instalar nada. El audio se analiza en el propio dispositivo.

## Pruebas

Usan música sintética, no canciones reales. Hacen falta Node, ffmpeg y Playwright.

```
node pruebas/motor.js
ffmpeg -y -i pruebas/mix.wav pruebas/mix.mp3
node pruebas/interfaz.js
```
