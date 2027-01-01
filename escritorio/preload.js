// Lo único que la página puede pedirle a la app: qué versión es, cómo va la actualización, buscarla y ponerla.
const { contextBridge, ipcRenderer } = require('electron');
let { version, estado } = ipcRenderer.sendSync('mozart');
ipcRenderer.on('estado', (_e, x) => { estado = x; });
contextBridge.exposeInMainWorld('MozartEscritorio', { version, estado: () => estado, busca: () => ipcRenderer.send('busca'), instala: () => ipcRenderer.send('instala') });
