const { app, BrowserWindow, session, powerSaveBlocker } = require('electron');
const { autoUpdater } = require('electron-updater');

let win;
if (!app.requestSingleInstanceLock()) app.quit();
else {
  app.on('second-instance', () => { if (win) { if (win.isMinimized()) win.restore(); win.focus(); } });
  app.whenReady().then(() => {
    // La página solo puede usar el micro y copiar texto
    const ok = p => p === 'media' || p === 'clipboard-sanitized-write';
    session.defaultSession.setPermissionRequestHandler((_w, p, cb) => cb(ok(p)));
    session.defaultSession.setPermissionCheckHandler((_w, p) => ok(p));
    win = new BrowserWindow({ width: 1100, height: 900, minWidth: 380, minHeight: 500, backgroundColor: '#c42d27', autoHideMenuBar: true });
    win.removeMenu();
    win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
    win.webContents.on('will-navigate', e => e.preventDefault());
    win.loadFile('index.html');
    powerSaveBlocker.start('prevent-display-sleep');
    // Descarga la versión nueva en segundo plano y la instala al cerrar
    if (app.isPackaged) {
      autoUpdater.on('error', e => console.error('Actualización:', e.message));
      const mira = () => autoUpdater.checkForUpdatesAndNotify({ title: 'Acordes al oído', body: 'Hay una versión nueva. Se instalará sola al cerrar la app.' }).catch(() => {});
      mira(); setInterval(mira, 6 * 3600e3);
    }
  });
  app.on('window-all-closed', () => app.quit());
}
