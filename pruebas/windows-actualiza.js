// Actualización en Windows desde Ajustes: con un servidor de mentira que ofrece la versión 1.0.9999, la busca, la baja y la pone.
// Uso: node pruebas/windows-actualiza.js …\mozart.exe escritorio\dist
const { chromium } = require('../escritorio/node_modules/playwright-core'), { spawn, execSync } = require('child_process'), fs = require('fs'), path = require('path');
const [exe, dist] = process.argv.slice(2), yml = path.join(path.dirname(exe), 'resources', 'app-update.yml'), espera = ms => new Promise(r => setTimeout(r, ms));
const vivos = () => execSync('tasklist /FI "IMAGENAME eq mozart.exe" /NH', { encoding: 'utf8' }).split('\n').filter(l => /mozart\.exe/i.test(l)).length;
(async () => {
  for (let i = 0; i < 20 && vivos(); i++) await espera(1000);
  const s = require('http').createServer((q, r) => {
    const f = path.join(dist, path.basename(q.url.split('?')[0]));
    if (f.endsWith('latest.yml')) r.end(fs.readFileSync(f, 'utf8').replace(/^version: .*/m, 'version: 1.0.9999'));
    else if (f.endsWith('.exe') && !q.headers.range) { r.setHeader('content-length', fs.statSync(f).size); fs.createReadStream(f).pipe(r); }
    else { r.statusCode = 404; r.end(); } // sin mapa de trozos: lo baja entero
  });
  await new Promise(r => s.listen(0, '127.0.0.1', r));
  const cache = /updaterCacheDirName: .*/.exec(fs.readFileSync(yml, 'utf8'))?.[0] || '';
  fs.writeFileSync(yml, `provider: generic\nurl: http://127.0.0.1:${s.address().port}\n${cache}\n`);
  spawn(exe, ['--remote-debugging-port=9334'], { stdio: 'ignore', detached: true }).unref();
  let p; for (let i = 0; i < 60 && !p; i++) { await espera(1000); const l = await fetch('http://127.0.0.1:9334/json').then(r => r.json()).catch(() => []); if (l.some(x => x.url === 'app://mozart/')) p = (await chromium.connectOverCDP('http://127.0.0.1:9334')).contexts()[0].pages()[0]; }
  if (!p) throw new Error('La ventana no se abre');
  await p.waitForFunction(() => !document.getElementById('bar').hidden, null, { timeout: 60000 });
  await p.click('#t-ajustes');
  await p.waitForFunction(() => /está lista/.test(document.getElementById('acte').textContent), null, { timeout: 120000 }).catch(async e => { console.log(await p.textContent('#acte')); throw e; });
  console.log('OK: encuentra y baja la versión nueva'); await p.screenshot({ path: 'windows-ajustes.png' });
  await p.click('#acti');
  // Al instalarse encima, vuelve la configuración de verdad; y la app se abre sola
  const puesta = () => { try { return /github/.test(fs.readFileSync(yml, 'utf8')); } catch { return false; } };
  for (let i = 0; i < 120 && !(puesta() && vivos()); i++) await espera(1000);
  if (!puesta()) throw new Error('No se ha instalado'); if (!vivos()) throw new Error('No se vuelve a abrir');
  console.log('OK: se instala desde Ajustes y se vuelve a abrir');
  await espera(5000); execSync('taskkill /F /IM mozart.exe'); process.exit(0);
})().catch(e => { console.error(e); process.exit(1); });
