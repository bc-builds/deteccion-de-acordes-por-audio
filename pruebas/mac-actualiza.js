// Actualización en Mac: con un GitHub de mentira que ofrece la versión 999, baja el .dmg y cambia la app de Aplicaciones.
// Uso: node pruebas/mac-actualiza.js Mozart-Mac.dmg /Applications/Mozart.app
const fs = require('fs'), os = require('os'), path = require('path'), crypto = require('crypto'), m = require('../escritorio/mac'), { spawn, execFile } = require('child_process');
const [dmg, app] = process.argv.slice(2), dir = path.join(os.tmpdir(), 'mozart-nueva'), espera = ms => new Promise(r => setTimeout(r, ms));
const falla = t => { console.error('Falla: ' + t); process.exit(1); };
(async () => {
  let huella = 'sha256:' + crypto.createHash('sha256').update(fs.readFileSync(dmg)).digest('hex');
  const s = require('http').createServer((q, r) => { if (q.url === '/dmg') fs.createReadStream(dmg).pipe(r); else r.end(JSON.stringify({ tag_name: 'v1.0.999', assets: [{ name: 'Mozart-Mac.dmg', digest: huella, browser_download_url: U + '/dmg' }] })); });
  await new Promise(r => s.listen(0, '127.0.0.1', r)); const U = 'http://127.0.0.1:' + s.address().port;
  if (m.sitio(path.join(app, 'Contents/MacOS/Mozart')) !== app) falla('no reconoce dónde está');
  if (m.sitio('/Volumes/Mozart/Mozart.app/Contents/MacOS/Mozart')) falla('se cree que puede cambiar la del .dmg');
  if (await m.baja('1.0.999', dir, U)) falla('baja la misma versión');
  let va = -1; const buena = huella; huella = 'sha256:' + '0'.repeat(64);
  if (await m.baja('1.0.1', dir, U).then(() => 1, () => 0)) falla('acepta un archivo que no es');
  huella = buena; const nueva = await m.baja('1.0.1', dir, U, x => { va = x; }); if (!nueva) falla('no baja la nueva'); if (va !== 1) falla('no cuenta cuánto lleva: ' + va);
  console.log('OK: baja la versión nueva y comprueba que está entera');
  await new Promise(r => execFile('pkill', ['-x', 'Mozart'], () => r())); await espera(2000);
  const marca = path.join(app, 'Contents/vieja'); fs.writeFileSync(marca, '');
  const p = spawn('sleep', ['4']); m.cambia(nueva, app, p.pid, true); await espera(2000);
  if (!fs.existsSync(marca)) falla('la cambia con la app abierta');
  for (let i = 0; i < 30 && (fs.existsSync(marca) || !fs.existsSync(app)); i++) await espera(1000);
  if (fs.existsSync(marca) || !fs.existsSync(path.join(app, 'Contents/MacOS/Mozart'))) falla('no la cambia');
  console.log('OK: al cerrar, cambia la app por la nueva');
  const abierta = () => new Promise(r => execFile('pgrep', ['-x', 'Mozart'], e => r(!e)));
  for (let i = 0; i < 30 && !await abierta(); i++) await espera(1000);
  if (!await abierta()) falla('no la vuelve a abrir');
  console.log('OK: y la vuelve a abrir');
  await espera(5000); await new Promise(r => execFile('pkill', ['-x', 'Mozart'], () => r())); for (let i = 0; i < 20 && await abierta(); i++) await espera(1000);
  process.exit(0);
})().catch(e => falla(e.stack));
