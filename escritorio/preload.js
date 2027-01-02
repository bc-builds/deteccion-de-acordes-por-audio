// Lo único que la página puede pedirle a la app: qué versión es, cómo va la actualización, buscarla y ponerla, y contar cómo va la separación.
const { contextBridge, ipcRenderer } = require('electron');
let { version, estado } = ipcRenderer.sendSync('mozart');
ipcRenderer.on('estado', (_e, x) => { estado = x; });
// El canal con el separador nativo lo crea la página y aquí solo se le pasa a la app
let fin = () => {}; ipcRenderer.on('motorfin', (_e, cual) => fin(cual));
window.addEventListener('message', e => { if (e.source === window && e.data && e.data.motor > 0 && e.ports.length === 1) ipcRenderer.postMessage('motor', +e.data.motor, [e.ports[0]]); });
contextBridge.exposeInMainWorld('MozartEscritorio', { version, estado: () => estado, busca: () => ipcRenderer.send('busca'), instala: () => ipcRenderer.send('instala'),
  motor: f => { fin = f; }, fondo: p => ipcRenderer.send('fondo', +p), fondoFin: (aviso, cancion) => ipcRenderer.send('fondo', -1, String(aviso), String(cancion)) });
