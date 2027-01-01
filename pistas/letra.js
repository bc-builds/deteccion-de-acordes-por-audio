// Escribe lo que se canta con Whisper small (OpenAI), rehecho en modelo/convertir_letra.py.
// La primera vez baja el modelo y lo guarda en el aparato. Aquí salen palabras sueltas en clave y a qué momento
// del audio atendía cada una; los versos los monta la página (en Android hace lo mismo Letrista.java).
import * as ort from './ort.mjs';
import { baja } from './comun.js';
const SOT = 50258, EOT = 50257, ESCRIBE = 50359, SIN_TIEMPOS = 50363, CALLA = 50362, LENGUAS = 50259, MAX = 200;
const bd = () => new Promise((ok, mal) => { const q = indexedDB.open('mozart-letra', 1); q.onupgradeneeded = () => q.result.createObjectStore('m'); q.onsuccess = () => ok(q.result); q.onerror = () => mal(q.error); });
const pide = (modo, f) => bd().then(b => new Promise((ok, mal) => { const t = b.transaction('m', modo), q = f(t.objectStore('m')); t.oncomplete = () => { ok(q.result); b.close(); }; t.onerror = t.onabort = () => mal(t.error); }));
const huella = async a => [...new Uint8Array(await crypto.subtle.digest('SHA-256', a))].map(x => x.toString(16).padStart(2, '0')).join('');

/** Las partes de un modelo, juntas. Las que faltan se bajan y se comprueban. */
async function modelo(partes, base, suma) {
  const t = [];
  for (const p of partes) {
    let b = await pide('readonly', s => s.get(p.h)).catch(() => null);
    if (b) b = new Uint8Array(await b.arrayBuffer());
    if (!b || b.length !== p.n) {
      b = await baja(base + p.f, suma).catch(() => { throw new Error('sinred'); });
      if (await huella(b) !== p.h) throw new Error('sinred');
      await pide('readwrite', s => s.put(new Blob([b]), p.h)).catch(e => console.error(e)); // sin sitio: se usa igual
    } else suma(p.n);
    t.push(b);
  }
  const o = new Uint8Array(t.reduce((s, b) => s + b.length, 0)); let i = 0; for (const b of t) { o.set(b, i); i += b.length; } return o;
}
const F = (d, f) => new ort.Tensor('float32', d, f), I = t => new ort.Tensor('int64', BigInt64Array.from(t, BigInt), [t.length]);
let E, D;
async function sigue(est, tokens) {
  const r = await D.run({ tokens: I(tokens), k: est.k, v: est.v, ak: est.ak, av: est.av });
  est.k = r.nk; est.v = r.nv; return { l: r.sigue.data, mira: r.mira.data };
}
const nueva = a => ({ ak: a.ak, av: a.av, k: F(new Float32Array(0), [12, 0, 768]), v: F(new Float32Array(0), [12, 0, 768]) });
/** El mismo giro una y otra vez: se prohíbe seguirlo. */
function bucle(r) { const no = []; for (let p = 1; p <= 12; p++) { const g = p === 1 ? 6 : p < 4 ? 4 : 3; if (r.length < p * g) continue; let si = true; for (let i = 1; si && i <= p * (g - 1); i++) si = r[r.length - i] === r[r.length - i - p]; if (si) no.push(r[r.length - p]); } return no; }
async function escribe(oido, lengua, sup) {
  const est = nueva(oido), r = [], mira = []; let { l } = await sigue(est, [SOT, lengua, ESCRIBE, SIN_TIEMPOS]), lp = 0;
  while (r.length < MAX) {
    const no = new Set([...sup, ...bucle(r)]); if (!r.length) { no.add(220); no.add(EOT); }
    let m = -1, top = -Infinity, s = 0; for (let i = 0; i <= EOT; i++) if (l[i] > top && !no.has(i)) { top = l[i]; m = i; }
    for (let i = 0; i <= EOT; i++) if (!no.has(i)) s += Math.exp(l[i] - top);
    lp -= Math.log(s); if (m === EOT) break;
    r.push(m); const q = await sigue(est, [m]); l = q.l;
    let a = 1e-9; for (const x of q.mira) a = Math.max(a, x); mira.push(Uint8Array.from(q.mira, x => x / a * 255));
  }
  return { r, lp: lp / (r.length + 1), mira };
}
onmessage = async ({ data: d }) => {
  try {
    let n = 0; const total = [...d.oido, ...d.escribe].reduce((s, p) => s + p.n, 0), suma = k => { n += k; postMessage({ fase: 'baja', p: n / total }); };
    ort.env.wasm.wasmBinary = await baja(new URL('ort.wasm', import.meta.url), () => {});
    const nucleos = navigator.hardwareConcurrency || 2; ort.env.wasm.numThreads = self.crossOriginIsolated ? Math.min(8, nucleos > 4 ? nucleos - 1 : nucleos) : 1;
    const o = { executionProviders: ['wasm'], enableCpuMemArena: false, enableMemPattern: false };
    E = await ort.InferenceSession.create(await modelo(d.oido, d.base, suma), o); D = await ort.InferenceSession.create(await modelo(d.escribe, d.base, suma), o);
    postMessage({ fase: 'letra', p: 0 });
    const P = d.lenguas.map(() => 0), sale = []; let espera = [], lengua = 0;
    for (let i = 0; i < d.trozos.length; i++) {
      const [a, b] = d.trozos[i], x = new Float32Array(480000); x.set(d.audio.subarray(a, Math.min(b, a + 480000)));
      const q = await E.run({ audio: F(x, [480000]) }), { l } = await sigue(nueva(q), [SOT]); let top = -Infinity, s = 0;
      for (const v of l) top = Math.max(top, v); for (const v of l) s += Math.exp(v - top);
      const calla = Math.exp(l[CALLA] - top) / s; d.lenguas.forEach((k, j) => P[j] += (1 - calla) * Math.exp(l[LENGUAS + k] - top) / s);
      espera.push({ q, calla }); if (i < Math.min(2, d.trozos.length - 1)) continue; // los primeros esperan a saber en qué idioma cantan
      lengua = lengua || LENGUAS + d.lenguas[P.indexOf(Math.max(...P))];
      for (const g of espera) { sale.push({ ...await escribe(g.q, lengua, d.sup), calla: g.calla }); postMessage({ fase: 'letra', p: sale.length / d.trozos.length }); }
      espera = [];
    }
    postMessage({ fase: 'listo', r: sale, lengua: lengua - LENGUAS, seguro: Math.max(...P) / d.trozos.length });
  } catch (e) { postMessage({ fase: 'error', e: String(e && e.message || e) }); }
};
