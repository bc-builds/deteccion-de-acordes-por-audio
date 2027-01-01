// Separa una canción en seis pistas con Demucs (Meta, MIT). Tarda más que Spleeter y separa bastante mejor.
// Las FFT se hacen aquí; la red recibe la onda y el espectro, y devuelve las dos cosas para cada pista.
import { N, win, fft, baja, pide } from './comun.js';
const L = 343980, HOP = 1024, F = 2048, T = 336, SOLAPE = Math.round(L * .1), R64 = Math.sqrt(N);
const SALE = { voz: 3, bateria: 0, bajo: 1, guitarra: 4, piano: 5 }; // el resto es la mezcla menos estas
let red = null;
async function carga() {
  if (red) return;
  let n = 0; const suma = k => { n += k; postMessage({ fase: 'modelo', p: Math.min(1, n / 73e6) }); };
  const base = new URL('.', import.meta.url), nucleos = navigator.hardwareConcurrency || 2;
  // una sola red, que usa todos los núcleos si hay hilos (en Android no), porque gasta bastante memoria
  const hilos = self.crossOriginIsolated ? Math.min(8, nucleos > 4 ? nucleos - 1 : nucleos) : 1;
  const partes = Array.from({ length: 11 }, (_, i) => 'demucs-' + String(i).padStart(2, '0'));
  const [wasm, ...m] = await Promise.all(['ort.wasm', ...partes.map(p => p + '.onnx')].map(u => baja(new URL(u, base), suma)));
  const w = new Worker(new URL('red.js', base), { type: 'module' });
  await pide(w, { wasm: wasm.buffer, modelos: Object.fromEntries(partes.map((p, i) => [p, m[i]])), hilos }, [wasm, ...m].map(a => a.buffer)); red = w;
}
const re = new Float64Array(N), im = new Float64Array(N);
const refleja = i => i < 0 ? -i : i >= L ? 2 * (L - 1) - i : i;
function prepara(l, r, a, med, des) {
  const mix = new Float32Array(2 * L), esp = new Float32Array(4 * F * T), c = Math.min(L, l.length - a); let pico = 0;
  for (let i = 0; i < c; i++) { mix[i] = (l[a + i] - med) / des; mix[L + i] = (r[a + i] - med) / des; pico = Math.max(pico, Math.abs(l[a + i]), Math.abs(r[a + i])); }
  if (pico < .0005) return null; // silencio
  for (let f = 0; f < T; f++) {
    const o = f * HOP - HOP * 1.5;
    for (let i = 0; i < N; i++) { const j = refleja(o + i), w = win[i] / R64; re[i] = mix[j] * w; im[i] = mix[L + j] * w; }
    fft(re, im);
    for (let k = 0; k < F; k++) { const m = (N - k) % N, q = k * T + f; // separa los dos canales de una sola FFT
      esp[q] = (re[k] + re[m]) / 2; esp[F * T + q] = (im[k] - im[m]) / 2; esp[2 * F * T + q] = (im[k] + im[m]) / 2; esp[3 * F * T + q] = (re[m] - re[k]) / 2; }
  }
  return { mix, esp };
}
// onda final de una pista: la parte de onda de la red más su espectro devuelto a onda
function onda({ f: E, t: O }, s, med, des) {
  const l = O.slice(s * 2 * L, (s * 2 + 1) * L), r = O.slice((s * 2 + 1) * L, (s * 2 + 2) * L), b = s * 4 * F * T, B = F * T, g = R64 / (N * 1.5);
  for (let f = 0; f < T; f++) {
    re[F] = im[F] = 0;
    for (let k = 0; k < F; k++) { const q = b + k * T + f, a = E[q], c = E[B + q], u = E[2 * B + q], v = k ? E[3 * B + q] : 0, d = k ? c : 0;
      re[k] = a - v; im[k] = -(d + u); if (k) { re[N - k] = a + v; im[N - k] = -(u - d); } } // conjugada, para invertir con la misma FFT
    fft(re, im);
    const o = f * HOP - HOP * 1.5;
    for (let i = Math.max(0, -o), z = Math.min(N, L - o); i < z; i++) { const w = win[i] * g; l[o + i] += re[i] * w; r[o + i] -= im[i] * w; }
  }
  for (let i = 0; i < L; i++) { l[i] = l[i] * des + med; r[i] = r[i] * des + med; }
  return [l, r];
}
async function separa(l, r) {
  await carga();
  const n = l.length, out = {}, cola = {}; let med = 0, des = 0;
  for (let i = 0; i < n; i++) med += (l[i] + r[i]) / 2 / n;
  for (let i = 0; i < n; i++) des += ((l[i] + r[i]) / 2 - med) ** 2 / n; des = Math.sqrt(des) + 1e-6;
  for (const p in SALE) out[p] = [new Int16Array(n), new Int16Array(n)];
  // el último trozo acaba justo al final, para que la red tenga música a la que agarrarse
  const ini = [0]; while (ini.at(-1) + L < n) ini.push(Math.min(ini.at(-1) + L - SOLAPE, n - L));
  const lanza = i => { const d = i < ini.length && prepara(l, r, ini[i], med, des), p = d ? pide(red, d, [d.mix.buffer, d.esp.buffer]) : Promise.resolve(null); p.catch(() => {}); return p; };
  let marcha = lanza(0);
  for (let i = 0; i < ini.length; i++) {
    const y = await marcha; marcha = lanza(i + 1); // la red sigue con el siguiente mientras aquí se monta este
    const a = ini[i], fin = i + 1 < ini.length ? ini[i + 1] : n, v = i ? ini[i - 1] + L - a : 0;
    for (const p in SALE) {
      const o = y ? onda(y, SALE[p], med, des) : [new Float32Array(L), new Float32Array(L)];
      o.forEach((x, c) => {
        for (let j = 0; j < v; j++) { const t = (j + .5) / v; x[j] = cola[p][c][j] * (1 - t) + x[j] * t; }
        const d = out[p][c]; for (let j = a; j < fin; j++) d[j] = Math.max(-1, Math.min(1, x[j - a])) * 32767;
      });
      cola[p] = o.map(x => x.slice(fin - a));
    }
    postMessage({ fase: 'separa', p: (i + 1) / ini.length });
  }
  return out;
}
onmessage = async ({ data }) => {
  try { const o = await separa(data.L, data.R); postMessage({ fase: 'listo', pistas: o }, Object.values(o).flat().map(a => a.buffer)); }
  catch (e) { postMessage({ fase: 'error', e: String(e && e.message || e) }); }
};
