// Abre la app ya instalada y comprueba que saca los acordes y que abre el micro.
// Se arranca como un programa normal y Playwright se conecta desde fuera: su lanzador de Electron
// se atasca en el primer arranque cuando la página va aislada (COOP), aunque la app funcione.
const { chromium } = require('../escritorio/node_modules/playwright-core'), { spawn } = require('child_process');
const PUERTO = 9333, espera = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  const app = spawn(process.argv[2], ['--remote-debugging-port=' + PUERTO, '--use-fake-device-for-media-stream'], { stdio: 'inherit' });
  let p;
  for (let i = 0; i < 60 && !p; i++) {
    await espera(1000);
    const paginas = await fetch(`http://127.0.0.1:${PUERTO}/json`).then(r => r.json()).catch(() => []);
    if (paginas.some(x => x.url === 'app://mozart/')) p = (await chromium.connectOverCDP(`http://127.0.0.1:${PUERTO}`)).contexts()[0].pages()[0];
  }
  if (!p) throw new Error('La ventana no se abre');
  p.on('console', m => { if (m.type() === 'error') console.log('Página:', m.text()); });
  // Playwright desvía las descargas a su carpeta; aquí interesa ver dónde las deja la app
  await (await p.context().browser().newBrowserCDPSession()).send('Browser.setDownloadBehavior', { behavior: 'default' });
  await p.waitForFunction(() => document.getElementById('key').textContent === 'Tonalidad: Sol mayor', null, { timeout: 60000 });
  console.log('OK: analiza el ejemplo, versión', await p.evaluate(() => navigator.userAgent.match(/acordes-al-oido\/(\S+)/)?.[1]));
  await p.click('#mic');
  await p.waitForFunction(() => document.getElementById('mic').textContent === 'Parar', null, { timeout: 30000 });
  console.log('OK: el micro se abre');
  await p.click('#mic');
  // Separa el ejemplo, que ya trae batería y bajo
  await p.click('#t-ajustes');
  if (process.argv[3] !== 'actualizada') {
    await p.waitForFunction(() => !document.getElementById('actb').disabled && !document.getElementById('actb').hidden, null, { timeout: 60000 }); await p.click('#actb');
    await p.waitForFunction(() => /última versión|No he podido/.test(document.getElementById('acte').textContent), null, { timeout: 60000 });
    const r = await p.textContent('#actv') + ': ' + await p.textContent('#acte'); console.log('OK: busca a mano,', r);
    // En los Mac de GitHub, su API a veces no responde por exceso de peticiones
    if (!/última versión/.test(r) && process.platform !== 'darwin') throw new Error(r);
  }
  await p.click('#demo');
  await p.waitForFunction(() => !document.getElementById('bar').hidden, null, { timeout: 60000 });
  if (process.argv[3] === 'actualizada') {
    await p.click('#t-pistas'); await p.waitForFunction(() => !document.getElementById('mixw').hidden, null, { timeout: 30000 });
    console.log('OK: tras actualizarse, la canción separada sigue ahí'); app.kill(); process.exit(0);
  }
  await p.click('#t-pistas'); const t = Date.now(); await p.click('#split');
  await p.waitForFunction(() => !document.getElementById('mixw').hidden, null, { timeout: 120000 });
  console.log('OK: separa las pistas en', (Date.now() - t) / 1000, 's, varios hilos:', await p.evaluate(() => crossOriginIsolated));
  if (!await p.evaluate(() => conMotor())) throw new Error('El motor nativo no funciona: ha separado con el del navegador');
  console.log('OK: con el motor nativo');
  await p.screenshot({ path: process.platform === 'darwin' ? 'mac.png' : 'windows.png' });
  await p.waitForFunction(() => /guardada/.test(document.getElementById('msg').textContent), null, { timeout: 30000 });
  await p.click('#wav');
  await p.waitForFunction(() => /Guardadas/.test(document.getElementById('wavm').textContent), null, { timeout: 30000 });
  await espera(2000);
  const fs = require('fs'), dir = require('path').join(process.env.MOZART_DESCARGAS || require('os').homedir() + '/Downloads', 'Mozart'), w = fs.readdirSync(dir);
  console.log(w.map(f => f + ' ' + fs.statSync(dir + '/' + f).size).join('\n'));
  if (w.length !== 4 || !w.every(f => f.endsWith('.wav') && fs.statSync(dir + '/' + f).size > 2e6)) throw new Error('Faltan WAV');
  console.log('OK: guarda los 4 WAV');
  await p.reload();
  await p.waitForFunction(() => !document.getElementById('bar').hidden, null, { timeout: 60000 });
  await p.click('#t-lista'); await p.click('#lista .o');
  await p.waitForFunction(() => !document.getElementById('mixw').hidden, null, { timeout: 30000 });
  console.log('OK: la canción separada sigue ahí');
  // Escribe la letra de una grabación de voz, bajando el modelo de verdad
  await p.evaluate(() => { document.getElementById('sola').value = 'no'; });
  await p.setInputFiles('#file', require('path').join(__dirname, 'voz.ogg'));
  await p.waitForFunction(() => document.getElementById('ttl').textContent === 'voz', null, { timeout: 60000 });
  await p.click('#t-letra'); const t1 = Date.now(); await p.click('#letoi');
  await p.waitForFunction(() => !document.getElementById('letv').hidden || /No he|Aquí no/.test(document.getElementById('leto').textContent), null, { timeout: 300000 });
  const letra = await p.evaluate(() => letraDe() ? letraDe().txt.replace(/\s+/g, ' ') : document.getElementById('leto').textContent);
  console.log('OK: escribe la letra en', (Date.now() - t1) / 1000, 's:', letra); if (!/white paint/i.test(letra)) throw new Error('No entiende la voz');
  app.kill();
  process.exit(0);
})().catch(e => { console.error(e); process.exit(1); });
