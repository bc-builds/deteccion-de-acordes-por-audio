// Abre la app ya instalada y comprueba que saca los acordes y que abre el micro.
const { _electron } = require('../escritorio/node_modules/playwright-core');
(async () => {
  const app = await _electron.launch({ executablePath: process.argv[2], args: ['--use-fake-device-for-media-stream'] });
  const p = await app.firstWindow();
  await p.waitForFunction(() => document.getElementById('key').textContent === 'Tonalidad: Sol mayor', null, { timeout: 60000 });
  console.log('OK: analiza el ejemplo, versión', await app.evaluate(({ app }) => app.getVersion()));
  await p.click('#mic');
  await p.waitForFunction(() => document.getElementById('mic').textContent === 'Parar', null, { timeout: 30000 });
  console.log('OK: el micro se abre');
  await p.screenshot({ path: 'windows.png' });
  await app.close();
})().catch(e => { console.error(e); process.exit(1); });
