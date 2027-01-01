const { app, BrowserWindow, session, powerSaveBlocker, protocol, Menu, Notification, dialog, systemPreferences } = require('electron');
const fs = require('fs/promises'), path = require('path');
const MAC = process.platform === 'darwin';

// app://mozart/ sirve los archivos propios. El aislamiento deja que el separador de pistas use varios hilos.
protocol.registerSchemesAsPrivileged([{ scheme: 'app', privileges: { standard: true, secure: true, supportFetchAPI: true, stream: true } }]);
const TIPOS = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript', '.mjs': 'text/javascript', '.wasm': 'application/wasm' };
async function sirve(req) {
  const p = new URL(req.url).pathname.slice(1) || 'index.html';
  if (!/^(index\.html|pistas\/[\w.-]+)$/.test(p)) return new Response('', { status: 404 });
  try {
    return new Response(await fs.readFile(path.join(__dirname, p)), { headers: {
      'content-type': TIPOS[path.extname(p)] || 'application/octet-stream',
      'cross-origin-opener-policy': 'same-origin', 'cross-origin-embedder-policy': 'require-corp', 'cross-origin-resource-policy': 'same-origin' } });
  } catch { return new Response('', { status: 404 }); }
}

// En Mac el menú va arriba y hace falta para copiar, pegar y salir con el teclado
const menu = () => Menu.buildFromTemplate([
  { label: 'Mozart', submenu: [{ role: 'about', label: 'Acerca de Mozart' }, { type: 'separator' }, { role: 'hide', label: 'Ocultar Mozart' }, { role: 'hideOthers', label: 'Ocultar otros' }, { type: 'separator' }, { role: 'quit', label: 'Salir de Mozart' }] },
  { label: 'Edición', submenu: [{ role: 'undo', label: 'Deshacer' }, { role: 'redo', label: 'Rehacer' }, { type: 'separator' }, { role: 'cut', label: 'Cortar' }, { role: 'copy', label: 'Copiar' }, { role: 'paste', label: 'Pegar' }, { role: 'selectAll', label: 'Seleccionar todo' }] },
  { label: 'Ventana', submenu: [{ role: 'minimize', label: 'Minimizar' }, { role: 'togglefullscreen', label: 'Pantalla completa' }, { role: 'close', label: 'Cerrar' }] }]);

function actualizaMac() {
  const m = require('./mac'), sitio = m.sitio(app.getPath('exe')); let nueva = null, mirando = false;
  if (!sitio) return;
  const mira = async () => {
    if (nueva || mirando) return; mirando = true;
    try {
      nueva = await m.baja(app.getVersion(), path.join(app.getPath('userData'), 'nueva'));
      if (nueva) new Notification({ title: 'Mozart', body: 'Hay una versión nueva. Se instalará sola al cerrar la app.' }).show();
    } catch (e) { console.error('Actualización:', e.message); }
    mirando = false;
  };
  app.on('will-quit', () => { if (nueva) m.cambia(nueva, sitio, process.pid); });
  mira(); setInterval(mira, 6 * 3600e3);
}

let win;
if (!app.requestSingleInstanceLock()) app.quit();
else {
  app.on('second-instance', () => { if (win) { if (win.isMinimized()) win.restore(); win.focus(); } });
  app.whenReady().then(async () => {
    if (MAC) {
      Menu.setApplicationMenu(menu());
      // Abierta desde el .dmg o desde Descargas no se puede actualizar
      if (app.isPackaged && !app.isInApplicationsFolder()) {
        const { response } = await dialog.showMessageBox({ message: '¿Paso Mozart a la carpeta Aplicaciones?', detail: 'Así la tendrás a mano y podrá actualizarse sola.', buttons: ['Pasar a Aplicaciones', 'Ahora no'], defaultId: 0, cancelId: 1 });
        try { if (response === 0 && app.moveToApplicationsFolder()) return; } catch (e) { console.error('Mover:', e.message); }
      }
    }
    protocol.handle('app', sirve);
    // La página solo puede usar el micro, copiar texto y guardar sus canciones
    const ok = p => p === 'media' || p === 'clipboard-sanitized-write' || p === 'persistent-storage';
    session.defaultSession.setPermissionRequestHandler((_w, p, cb) => {
      // En Mac, además, el sistema pregunta por el micro la primera vez
      if (MAC && p === 'media' && !app.commandLine.hasSwitch('use-fake-device-for-media-stream')) systemPreferences.askForMediaAccess('microphone').then(cb, () => cb(false));
      else cb(ok(p));
    });
    session.defaultSession.setPermissionCheckHandler((_w, p) => ok(p));
    // Las pistas en WAV van a Descargas/Mozart sin preguntar una a una
    session.defaultSession.on('will-download', (_e, item) => item.setSavePath(path.join(app.getPath('downloads'), 'Mozart', path.basename(item.getFilename()))));
    win = new BrowserWindow({ width: 1100, height: 900, minWidth: 380, minHeight: 500, backgroundColor: '#131116', autoHideMenuBar: true });
    if (!MAC) win.removeMenu();
    win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
    win.webContents.on('will-navigate', e => e.preventDefault());
    win.loadURL('app://mozart/');
    powerSaveBlocker.start('prevent-display-sleep');
    // Descarga la versión nueva en segundo plano y la instala al cerrar
    if (app.isPackaged && MAC) actualizaMac();
    else if (app.isPackaged) {
      const { autoUpdater } = require('electron-updater');
      autoUpdater.on('error', e => console.error('Actualización:', e.message));
      const mira = () => autoUpdater.checkForUpdatesAndNotify({ title: 'Mozart', body: 'Hay una versión nueva. Se instalará sola al cerrar la app.' }).catch(() => {});
      mira(); setInterval(mira, 6 * 3600e3);
    }
  });
  app.on('window-all-closed', () => app.quit());
}
