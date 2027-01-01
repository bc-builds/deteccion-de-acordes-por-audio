const { app, BrowserWindow, session, powerSaveBlocker, protocol } = require('electron');
const fs = require('fs/promises'), path = require('path');
const { autoUpdater } = require('electron-updater');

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

let win;
if (!app.requestSingleInstanceLock()) app.quit();
else {
  app.on('second-instance', () => { if (win) { if (win.isMinimized()) win.restore(); win.focus(); } });
  app.whenReady().then(() => {
    protocol.handle('app', sirve);
    // La página solo puede usar el micro, copiar texto y guardar sus canciones
    const ok = p => p === 'media' || p === 'clipboard-sanitized-write' || p === 'persistent-storage';
    session.defaultSession.setPermissionRequestHandler((_w, p, cb) => cb(ok(p)));
    session.defaultSession.setPermissionCheckHandler((_w, p) => ok(p));
    // Las pistas en WAV van a Descargas/Mozart sin preguntar una a una
    session.defaultSession.on('will-download', (_e, item) => item.setSavePath(path.join(app.getPath('downloads'), 'Mozart', path.basename(item.getFilename()))));
    win = new BrowserWindow({ width: 1100, height: 900, minWidth: 380, minHeight: 500, backgroundColor: '#131116', autoHideMenuBar: true });
    win.removeMenu();
    win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
    win.webContents.on('will-navigate', e => e.preventDefault());
    win.loadURL('app://mozart/');
    powerSaveBlocker.start('prevent-display-sleep');
    // Descarga la versión nueva en segundo plano y la instala al cerrar
    if (app.isPackaged) {
      autoUpdater.on('error', e => console.error('Actualización:', e.message));
      const mira = () => autoUpdater.checkForUpdatesAndNotify({ title: 'Mozart', body: 'Hay una versión nueva. Se instalará sola al cerrar la app.' }).catch(() => {});
      mira(); setInterval(mira, 6 * 3600e3);
    }
  });
  app.on('window-all-closed', () => app.quit());
}
