// El separador, fuera de la página: el mismo código de pistas/calidad.js, pero con el motor nativo de onnxruntime, que va
// unas tres veces más rápido que el del navegador. Aquí se le da a ese código lo que tendría dentro de una página.
// Este archivo hace dos papeles: el proceso que monta el sonido y el hilo que ejecuta las redes.
const { Worker: Hilo, isMainThread, parentPort, workerData } = require('worker_threads');
const path = require('path'), fs = require('fs'), { pathToFileURL, fileURLToPath } = require('url');
const pistas = process.env.MOZART_PISTAS || path.join(__dirname, 'pistas');
Object.assign(globalThis, { self: globalThis, nativo: true, onmessage: null });
function pon(archivo, manda) {
  globalThis.postMessage = manda;
  const lista = import(pathToFileURL(path.join(pistas, archivo)).href);
  return data => lista.then(() => globalThis.onmessage({ data }));
}
if (isMainThread) {
  globalThis.fetch = async u => { const b = await fs.promises.readFile(fileURLToPath(u)); return new Response(b); };
  globalThis.Worker = class {
    constructor() {
      this.h = new Hilo(__filename, { workerData: 'red' });
      this.h.on('message', data => this.onmessage({ data }));
      this.h.on('error', e => { console.error('Motor:', e); this.onerror({ preventDefault() {}, message: String(e) }); });
    }
    postMessage(d, t) { this.h.postMessage(d, t); }
  };
  process.parentPort.once('message', ({ ports: [puerto] }) => {
    // sin pasar los datos "en mano": entre procesos no se puede
    const falla = e => puerto.postMessage({ fase: 'error', e: String(e) });
    const recibe = pon('calidad.js', d => puerto.postMessage(d));
    puerto.on('message', ({ data }) => data === 'para' ? process.exit(0) : recibe(data).catch(falla));
    puerto.on('close', () => process.exit(0)); // la página se ha ido
    puerto.start();
  });
} else if (workerData === 'red') {
  globalThis.ort = require('onnxruntime-node');
  parentPort.on('message', pon('red.js', (d, t) => parentPort.postMessage(d, t)));
}
