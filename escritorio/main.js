const { app, BrowserWindow, session, powerSaveBlocker, protocol, Menu, Notification, dialog, systemPreferences, ipcMain, utilityProcess } = require('electron');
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

// Cómo va la actualización, para enseñarlo en Ajustes: "" · "busca" · "nada" · "baja 0.5" · "lista" · "sinred" · "fija" (no se puede cambiar donde está)
let win, estado = '', busca = () => {}, instala = () => {};
const pon = e => { if (estado === 'lista' || e === estado) return; estado = e; if (win && !win.isDestroyed()) win.webContents.send('estado', e); };
ipcMain.on('mozart', e => { e.returnValue = { version: app.getVersion(), estado }; });
ipcMain.on('busca', () => busca());
ipcMain.on('instala', () => { if (estado === 'lista') instala(); });
const AVISO = { title: 'Mozart', body: 'Hay una versión nueva. Se instalará sola al cerrar la app.' };

// Mientras se separan las pistas: el avance se ve en la barra de tareas, y al cerrar se ofrece seguir en segundo plano
let separando = false, cierra = false;
ipcMain.on('fondo', (_e, p, aviso, cancion) => {
  if (!win || win.isDestroyed()) return;
  separando = p >= 0; win.setProgressBar(separando ? Math.min(1, p) : -1);
  if (!separando && aviso && !win.isFocused()) {
    const n = new Notification({ title: cancion || 'Mozart', body: aviso });
    n.on('click', () => { if (win.isDestroyed()) return; if (win.isMinimized()) win.restore(); win.focus(); }); n.show(); win.flashFrame(true);
  }
});
// Las pistas se separan en un proceso aparte con el motor nativo. La página habla con él por un canal directo;
// si se cae, se le dice, y ella sigue con el motor del navegador.
let motor;
const paraMotor = () => { if (motor) { const m = motor; motor = null; m.kill(); } };
ipcMain.on('motor', (e, cual) => {
  paraMotor();
  const m = motor = utilityProcess.fork(path.join(__dirname, 'motor.js'), [], { serviceName: 'Mozart separador' });
  m.on('exit', () => { if (motor === m) { motor = null; if (!win.isDestroyed()) win.webContents.send('motorfin', cual); } });
  m.postMessage(null, [e.ports[0]]);
});
async function alCerrar(e) {
  if (!separando || cierra) return;
  e.preventDefault();
  const { response } = await dialog.showMessageBox(win, { type: 'question', message: 'Mozart está separando las pistas', detail: 'Puede seguir en segundo plano. Te avisa cuando acabe.', buttons: ['Seguir en segundo plano', 'Cerrar y dejarlo a medias'], defaultId: 0, cancelId: 0, noLink: true });
  if (response === 0) return win.minimize();
  cierra = true; app.quit();
}

// Descarga la versión nueva en segundo plano y la instala al cerrar
function actualizaMac() {
  const m = require('./mac'), sitio = m.sitio(app.getPath('exe')); let nueva = null, mirando = false, reabre = false;
  if (!sitio) return pon('fija');
  busca = async () => {
    if (nueva || mirando) return; mirando = true; pon('busca');
    try {
      nueva = await m.baja(app.getVersion(), path.join(app.getPath('userData'), 'nueva'), undefined, x => pon('baja ' + x.toFixed(2)));
      pon(nueva ? 'lista' : 'nada');
      if (nueva) new Notification(AVISO).show();
    } catch (e) { console.error('Actualización:', e.message); pon('sinred'); }
    mirando = false;
  };
  instala = () => { reabre = true; app.quit(); };
  app.on('will-quit', () => { if (nueva) m.cambia(nueva, sitio, process.pid, reabre); });
}
function actualizaWindows() {
  const { autoUpdater } = require('electron-updater');
  autoUpdater.on('checking-for-update', () => pon('busca'));
  autoUpdater.on('update-not-available', () => pon('nada'));
  autoUpdater.on('update-available', () => pon('baja 0'));
  autoUpdater.on('download-progress', p => pon('baja ' + (p.percent / 100).toFixed(2)));
  autoUpdater.on('update-downloaded', () => pon('lista'));
  autoUpdater.on('error', e => { console.error('Actualización:', e.message); pon('sinred'); });
  busca = () => autoUpdater.checkForUpdatesAndNotify(AVISO).catch(() => pon('sinred'));
  instala = () => autoUpdater.quitAndInstall(true, true);
}

app.setAppUserModelId('io.github.bcbuilds.acordes'); // sin esto Windows no enseña los avisos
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
    win = new BrowserWindow({ width: 1100, height: 900, minWidth: 380, minHeight: 500, backgroundColor: '#131116', autoHideMenuBar: true, webPreferences: { preload: path.join(__dirname, 'preload.js'), backgroundThrottling: false } });
    win.on('close', alCerrar); win.on('focus', () => win.flashFrame(false));
    if (!MAC) win.removeMenu();
    win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
    win.webContents.on('will-navigate', e => e.preventDefault());
    win.loadURL('app://mozart/');
    powerSaveBlocker.start('prevent-display-sleep');
    if (app.isPackaged) { if (MAC) actualizaMac(); else actualizaWindows(); busca(); setInterval(() => busca(), 6 * 3600e3); }
  });
  app.on('window-all-closed', () => app.quit());
}
