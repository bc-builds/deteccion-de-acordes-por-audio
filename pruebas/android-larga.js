// Con la app abierta en el emulador: una canción de 4 minutos, separada y midiendo tiempo y memoria.
const { execSync } = require('child_process'), sh = c => execSync(c, { encoding: 'utf8' }), espera = ms => new Promise(r => setTimeout(r, ms));
const APP = 'io.github.bcbuilds.acordes';
(async () => {
  sh(`adb shell am force-stop ${APP}`); sh('adb logcat -c'); sh(`adb shell am start -W -n ${APP}/.MainActivity`); await espera(6000);
  const pid = sh(`adb shell pidof ${APP}`).trim(); sh(`adb forward tcp:9555 localabstract:webview_devtools_remote_${pid}`);
  const t = (await (await fetch('http://127.0.0.1:9555/json')).json()).find(x => x.type === 'page'), w = new WebSocket(t.webSocketDebuggerUrl); await new Promise((ok, mal) => { w.onopen = ok; w.onerror = mal; });
  let id = 0; const js = e => new Promise((ok, mal) => { const k = ++id, f = m => { const d = JSON.parse(m.data); if (d.id !== k) return; w.removeEventListener('message', f); d.result?.exceptionDetails ? mal(new Error(JSON.stringify(d.result.exceptionDetails).slice(0, 400))) : ok(d.result?.result?.value); }; w.addEventListener('message', f); w.send(JSON.stringify({ id: k, method: 'Runtime.evaluate', params: { expression: e, awaitPromise: true, returnByValue: true } })); });
  const hasta = async (e, seg, que) => { const t0 = Date.now(); while (Date.now() - t0 < seg * 1000) { if (await js(e)) return (Date.now() - t0) / 1000; await espera(1000); mem(); } console.log(await js("document.getElementById('spm').textContent+' | '+document.getElementById('msg').textContent")); throw new Error('No llega: ' + que); };
  let pico = 0; const mem = () => { try { let s = 0; for (const p of sh("adb shell ps -A -o PID,RSS,NAME").split('\n')) if (/acordes|sandboxed_process/.test(p)) s += +p.trim().split(/\s+/)[1] / 1024; pico = Math.max(pico, Math.round(s)); } catch { } };
  await hasta("!document.getElementById('bar').hidden", 60, 'ejemplo');
  await js("document.getElementById('t-ajustes').click()"); await hasta("!document.getElementById('actb').disabled", 30, 'poder buscar'); await js("document.getElementById('actb').click()");
  await hasta("/última versión/.test(document.getElementById('acte').textContent)", 60, 'buscar a mano'); console.log('OK: busca a mano,', await js("document.getElementById('actv').textContent+': '+document.getElementById('acte').textContent"));
  sh('adb exec-out screencap -p > android-ajustes.png');
  await js("document.getElementById('sola').value='no'"); // es una canción inventada: no hay letra que buscar
  // escribe la letra de una grabación de voz, bajando el modelo de verdad
  await js(`(()=>{const s=atob('${require('fs').readFileSync(__dirname + '/voz.ogg').toString('base64')}'),b=Uint8Array.from(s,c=>c.charCodeAt(0)),d=new DataTransfer();d.items.add(new File([b],'voz.ogg',{type:'audio/ogg'}));const f=document.getElementById('file');f.files=d.files;f.dispatchEvent(new Event('change'))})()`);
  await hasta("document.getElementById('ttl').textContent==='voz'&&!document.getElementById('bar').hidden", 90, 'abrir la voz');
  await js("document.getElementById('t-letra').click();document.getElementById('letoi').click()"); pico = 0;
  await hasta("/datos|wifi/.test(document.getElementById('leto').textContent)?(document.getElementById('letod').click(),false):!document.getElementById('letv').hidden||/No he/.test(document.getElementById('leto').textContent)", 400, 'escribir la letra');
  { const l = await js("letraDe()?letraDe().txt.replace(/\\s+/g,' '):document.getElementById('leto').textContent"); console.log('OK: escribe la letra, memoria', pico, 'MB:', l); if (!/white paint/i.test(l)) throw new Error('No entiende la voz'); }
  sh('adb exec-out screencap -p > android-letra.png');
  await js(`(()=>{const n=44100*240,b=new ArrayBuffer(44+n*4),v=new DataView(b),o=new Int16Array(b,44),W=(a,x)=>[...x].forEach((c,i)=>v.setUint8(a+i,c.charCodeAt(0)));W(0,'RIFF');v.setUint32(4,36+n*4,true);W(8,'WAVEfmt ');v.setUint32(16,16,true);v.setUint16(20,1,true);v.setUint16(22,2,true);v.setUint32(24,44100,true);v.setUint32(28,176400,true);v.setUint16(32,4,true);v.setUint16(34,16,true);W(36,'data');v.setUint32(40,n*4,true);
    const C=[[130.8,164.8,196],[196,246.9,293.7],[220,261.6,329.6],[174.6,220,261.6]];for(let i=0;i<n;i++){const t=i/44100,c=C[Math.floor(t/2)%4],u=t%.5;let s=0;for(const f of c)s+=Math.sin(6.2832*f*t)+.4*Math.sin(12.566*f*t);s=s*.08*Math.exp(-u*2)+.25*Math.sin(6.2832*c[0]/2*t)+(u<.08?(Math.random()-.5)*.5*Math.exp(-u*40):0);o[i*2]=s*20000;o[i*2+1]=s*18000}
    const d=new DataTransfer();d.items.add(new File([b],'larga.wav',{type:'audio/wav'}));const f=document.getElementById('file');f.files=d.files;f.dispatchEvent(new Event('change'))})()`);
  console.log('OK: analiza 4 minutos en', await hasta("document.getElementById('ttl').textContent==='larga'&&!document.getElementById('bar').hidden", 180, 'analizar'), 's');
  await js("document.getElementById('t-pistas').click()");
  pico = 0; await js("document.getElementById('split').click()");
  // se sale de la app y se apaga la pantalla: tiene que acabar, guardar y avisar sin volver a abrirla
  await hasta("/[1-9] %/.test(document.getElementById('tarea').textContent)", 120, 'empezar a separar');
  sh('adb shell input keyevent HOME'); await espera(3000);
  const nota = () => sh('adb shell dumpsys notification --noredact').split('NotificationRecord(').slice(1).filter(x => x.includes('pkg=' + APP)).join('\n');
  if (!/isForeground=true/.test(sh(`adb shell dumpsys activity services ${APP}`))) throw new Error('No sigue en segundo plano');
  if (!/Separando las pistas/.test(nota())) throw new Error('No enseña cómo va');
  sh('adb shell cmd statusbar expand-notifications'); await espera(2500); sh('adb exec-out screencap -p > android-fondo.png'); sh('adb shell cmd statusbar collapse'); sh('adb shell input keyevent 223');
  const s = await hasta("!document.getElementById('mixw').hidden", 900, 'separar');
  const nivel = await js("Object.entries(Player.tr).map(([k,v])=>{let m=0;for(let i=0;i<v[0].length;i+=50)m=Math.max(m,Math.abs(v[0][i]));return k+' '+m}).join(', ')");
  console.log(`OK: separa 4 minutos en ${s} s, memoria de la app ${pico} MB, picos: ${nivel}`);
  await hasta("/guardada|guardarla/.test(document.getElementById('msg').textContent)", 90, 'guardar'); const m = await js("document.getElementById('msg').textContent"); console.log(m); if (!/Se queda guardada/.test(m)) process.exit(1);
  await espera(2000); if (!/ya están separadas/.test(nota())) throw new Error('No avisa al acabar');
  if (/isForeground=true/.test(sh(`adb shell dumpsys activity services ${APP}`))) throw new Error('Se queda encendida al acabar');
  if (!await js('document.hidden')) throw new Error('La prueba no estaba en segundo plano');
  console.log('OK: separa con la app fuera y la pantalla apagada, y avisa al acabar');
  sh('adb shell input keyevent 224'); sh('adb shell wm dismiss-keyguard'); sh(`adb shell am start -W -n ${APP}/.MainActivity`); await espera(2000);
  if (/ya están separadas/.test(nota())) throw new Error('El aviso no se quita al entrar');
  process.exit(0);
})().catch(e => { console.error(String(e)); try { console.log(sh("adb logcat -d | grep -iE 'FATAL|AndroidRuntime|onnx|lowmemory|has died|am_kill|chromium.*ERROR' | tail -30")); } catch { } process.exit(1); });
