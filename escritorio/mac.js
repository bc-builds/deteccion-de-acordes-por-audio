// Actualización en Mac. La de siempre (Squirrel) exige la firma de pago de Apple, así que se hace aquí:
// baja el .dmg de la última versión, comprueba que ha llegado entero y, al cerrar, cambia una app por otra.
const fs = require('fs'), path = require('path'), crypto = require('crypto'), { execFile, spawn } = require('child_process');
const { Readable } = require('stream'), { pipeline } = require('stream/promises');
const API = 'https://api.github.com/repos/bc-builds/deteccion-de-acordes-por-audio/releases/latest';
const haz = (c, ...a) => new Promise((ok, mal) => execFile(c, a, (e, s) => e ? mal(e) : ok(s)));
const num = v => +String(v).split('.').pop();

/** La carpeta .app que se está ejecutando, o null si no se puede cambiar (abierta desde el .dmg, sin permiso…). */
function sitio(exe) {
  const a = path.resolve(exe, '../../..');
  if (!a.endsWith('.app') || /^\/Volumes\/|\/AppTranslocation\//.test(a)) return null;
  try { fs.accessSync(path.dirname(a), fs.constants.W_OK); fs.accessSync(a, fs.constants.W_OK); return a; } catch { return null; }
}

/** Devuelve la app nueva ya preparada en `carpeta`, o null si no hay nada más nuevo que `version`. */
async function baja(version, carpeta, api = API, va = () => {}) {
  const r = await fetch(api, { headers: { accept: 'application/vnd.github+json' } });
  if (!r.ok) throw new Error('GitHub responde ' + r.status);
  const d = await r.json(), f = d.assets.find(x => x.name === 'Mozart-Mac.dmg');
  if (!f || !/^v[\d.]+$/.test(d.tag_name) || !(num(d.tag_name) > num(version))) return null;
  if (!/^sha256:[0-9a-f]{64}$/.test(f.digest)) throw new Error('falta la huella del archivo');
  const app = path.join(carpeta, 'Mozart.app'), dmg = path.join(carpeta, 'Mozart.dmg'), disco = path.join(carpeta, 'disco');
  fs.rmSync(carpeta, { recursive: true, force: true }); fs.mkdirSync(disco, { recursive: true });
  const b = await fetch(f.browser_download_url), h = crypto.createHash('sha256');
  if (!b.ok) throw new Error('la descarga responde ' + b.status);
  const total = +b.headers.get('content-length') || f.size || 1; let van = 0; va(0);
  await pipeline(Readable.fromWeb(b.body), async function* (s) { for await (const t of s) { h.update(t); va(Math.min(1, (van += t.length) / total)); yield t; } }, fs.createWriteStream(dmg));
  if (h.digest('hex') !== f.digest.slice(7)) throw new Error('la descarga no ha llegado bien');
  await haz('hdiutil', 'attach', '-nobrowse', '-readonly', '-noautoopen', '-mountpoint', disco, dmg);
  try { await haz('ditto', path.join(disco, 'Mozart.app'), app); } finally { await haz('hdiutil', 'detach', '-force', disco).catch(() => {}); }
  fs.rmSync(dmg);
  await haz('codesign', '--verify', '--deep', app);
  return app;
}

/** Espera a que se cierre el proceso `pid` y pone la app nueva. Si algo falla, deja la que había. Con `abre`, la vuelve a abrir. */
function cambia(nueva, app, pid, abre) {
  const vieja = path.join(path.dirname(nueva), 'vieja.app');
  spawn('/bin/sh', ['-c', 'while kill -0 "$3" 2>/dev/null; do sleep 0.3; done; rm -rf "$4"; mv "$2" "$4" && { mv "$1" "$2" || { rm -rf "$2"; mv "$4" "$2"; }; }; rm -rf "$4"; if [ -n "$5" ]; then open "$2"; fi', 'sh', nueva, app, String(pid), vieja, abre ? '1' : ''], { detached: true, stdio: 'ignore' }).unref();
}
module.exports = { sitio, baja, cambia };
