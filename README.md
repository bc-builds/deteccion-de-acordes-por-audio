# Mozart

Estudio de práctica para guitarra, ukelele, piano, bajo, mandolina y banjo: saca los acordes de una canción (desde un archivo o por el micrófono), separa voz, batería, bajo, guitarra, piano, vientos y los demás instrumentos (solo los que suenan), mezcla hasta 16 pistas con las que te grabes encima, las guarda (también en WAV), pone la letra con los acordes encima (la busca o la escribe escuchando), enseña la melodía con su tablatura, cambia el tono de la canción y de los acordes a la vez, deja corregir los acordes a mano, trae afinador y lleva un metrónomo que sigue el pulso. Todo se hace en el propio aparato, sin enviar el audio a ningún sitio.

## Descargar

- [Instalador para Windows](https://github.com/bc-builds/deteccion-de-acordes-por-audio/releases/latest/download/Mozart-Windows.exe). Si Windows avisa de que no conoce la app: *Más información* → *Ejecutar de todas formas*.
- [Instalador para Mac](https://github.com/bc-builds/deteccion-de-acordes-por-audio/releases/latest/download/Mozart-Mac.dmg), con chip de Apple o Intel, desde macOS 12. Se arrastra Mozart a Aplicaciones. La primera vez el Mac no la deja abrir: *Ajustes del Sistema* → *Privacidad y seguridad* → *Abrir igualmente* (en macOS 12, *Preferencias del Sistema* → *Seguridad y privacidad* → *General*). Lleva Electron 43 porque es el último que funciona en macOS 12.
- [App para Android](https://github.com/bc-builds/deteccion-de-acordes-por-audio/releases/latest/download/Mozart-Android.apk). La primera vez hay que permitir instalar apps desconocidas.

Todas se actualizan solas: cada cambio en `main` se construye, se prueba y se publica con GitHub Actions. En Android la app baja sola el APK nuevo con wifi y lo instala encima al salir de ella (desde Android 12 sin preguntar; antes, pide confirmarlo), sin perder las canciones. Hay que darle permiso una vez. Para eso todas las versiones tienen que llevar la misma firma: va en el secreto `CLAVE_ANDROID` (el `.jks` en base64, contraseña `temporal`, alias `a`), y sin él no se publica.

## Cómo es por dentro

- `index.html`: la app (detector de acordes, pulso, reproductor e interfaz).
- `pistas/`: el separador, que corre en un worker (`calidad.js`): Demucs saca las pistas, un repaso quita de cada una lo que se le cuela de las otras (`limpia`), YAMNet dice qué instrumentos suenan de verdad y, si hay vientos, una red de Ultimate Vocal Remover los aparta. Los `.onnx` los generan los programas de `modelo/`.
- `escritorio/motor.js`: en Windows y Mac, el mismo separador en un proceso aparte con onnxruntime nativo. Si falla, la página sigue con el del navegador. En Mac hay que quedarse en la 1.19.2: es la última que vale para macOS 12.
- `escritorio/` y `android/`: los envoltorios para cada sistema.

Lo que se cuenta al usuario tras cada actualización está en `NOVEDADES`, dentro de `index.html`: con cada cambio que se note, se añade una línea arriba.

Para verla en el navegador: `node pruebas/servidor.js`.

## Pruebas

Usan música sintética. Hacen falta Node, ffmpeg y Playwright.

```
node pruebas/motor.js
node pruebas/ritmo.js
ffmpeg -y -i pruebas/mix.wav pruebas/mix.mp3
node pruebas/interfaz.js
node pruebas/letra-melodia.js
node pruebas/afinador.js
node pruebas/instrumentos.js
node pruebas/tono.js
node pruebas/corregir.js
```

## Créditos

Ver [pistas/LICENCIAS.txt](pistas/LICENCIAS.txt).

La grabación `pruebas/voz.ogg` es de LibriSpeech (CC BY 4.0), fragmento 5703-47212-0000. El modelo que escribe la letra está en la rama `modelos`, de donde lo bajan las apps: no la borres.
