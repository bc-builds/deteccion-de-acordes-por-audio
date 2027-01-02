// Separa una canción con Demucs (Meta), dice qué instrumentos suenan de verdad (YAMNet, Google) y saca los vientos (UVR).
// La página decide con eso qué pistas se quedan: aquí solo se calcula.
// Las FFT se hacen aquí; la red recibe la onda y el espectro, y devuelve las dos cosas para cada pista.
import { N, win, fft, baja, pide } from './comun.js';
const L = 343980, HOP = 1024, F = 2048, T = 336, SOLAPE = Math.round(L * .1), R64 = Math.sqrt(N);
const SALE = { voz: 3, bateria: 0, bajo: 1, guitarra: 4, piano: 5 }; // el resto es lo que le falta a la suma para ser la mezcla
let red = null, oido, L0, R0, out;
async function carga() {
  if (red) return;
  let n = 0; const suma = k => { n += k; postMessage({ fase: 'modelo', p: Math.min(1, n / 82e6) }); };
  const base = new URL('.', import.meta.url), nucleos = navigator.hardwareConcurrency || 2;
  // una sola red, que usa todos los núcleos si hay hilos (en Android no), porque gasta bastante memoria
  const nat = self.nativo; // en Windows y Mac, el motor de escritorio/motor.js: no usa el wasm
  const hilos = nat ? (nucleos > 4 ? Math.max(4, nucleos >> 1) : nucleos) : self.crossOriginIsolated ? Math.min(8, nucleos > 4 ? nucleos - 1 : nucleos) : 1;
  const partes = Array.from({ length: 11 }, (_, i) => 'demucs-' + String(i).padStart(2, '0'));
  const [wasm, oreja, ...m] = await Promise.all(['ort.wasm', 'instrumentos.onnx', ...partes.map(p => p + '.onnx')].map(u => nat && u === 'ort.wasm' ? new Uint8Array(0) : baja(new URL(u, base), suma)));
  const w = new Worker(new URL('red.js', base), { type: 'module' });
  await pide(w, { wasm: wasm.buffer, modelos: Object.fromEntries(partes.map((p, i) => [p, m[i]])), hilos }, [wasm, ...m].map(a => a.buffer)); red = w; oido = oreja;
}
// los cuadros van de ocho en ocho: el espectro está guardado por frecuencias y así se aprovecha la caché
const OCHO = 8, RE = Array.from({ length: OCHO }, () => new Float64Array(N)), IM = Array.from({ length: OCHO }, () => new Float64Array(N));
const refleja = i => i < 0 ? -i : i >= L ? 2 * (L - 1) - i : i;
function prepara(l, r, a, med, des) {
  const mix = new Float32Array(2 * L), esp = new Float32Array(4 * F * T), c = Math.min(L, l.length - a); let pico = 0;
  for (let i = 0; i < c; i++) { mix[i] = (l[a + i] - med) / des; mix[L + i] = (r[a + i] - med) / des; pico = Math.max(pico, Math.abs(l[a + i]), Math.abs(r[a + i])); }
  if (pico < .0005) return null; // silencio
  for (let f = 0; f < T; f += OCHO) {
    for (let g = 0; g < OCHO; g++) {
      const o = (f + g) * HOP - HOP * 1.5, re = RE[g], im = IM[g];
      for (let i = 0; i < N; i++) { const j = refleja(o + i), w = win[i] / R64; re[i] = mix[j] * w; im[i] = mix[L + j] * w; }
      fft(re, im);
    }
    for (let g = 0; g < OCHO; g++) { const re = RE[g], im = IM[g];
      for (let k = 0, q = f + g; k < F; k++, q += T) { const m = (N - k) % N; // separa los dos canales de una sola FFT
        esp[q] = (re[k] + re[m]) / 2; esp[F * T + q] = (im[k] - im[m]) / 2; esp[2 * F * T + q] = (im[k] + im[m]) / 2; esp[3 * F * T + q] = (re[m] - re[k]) / 2; } }
  }
  return { mix, esp };
}
// onda final de una pista: la parte de onda de la red más su espectro devuelto a onda
function onda({ f: E, t: O }, s, med, des) {
  const l = O.slice(s * 2 * L, (s * 2 + 1) * L), r = O.slice((s * 2 + 1) * L, (s * 2 + 2) * L), b = s * 4 * F * T, B = F * T, g = R64 / (N * 1.5);
  for (let f = 0; f < T; f += OCHO) {
    for (let k = 0; k < F; k++) for (let h = 0, q = b + k * T + f; h < OCHO; h++, q++) { const re = RE[h], im = IM[h], a = E[q], d = k ? E[B + q] : 0, u = E[2 * B + q], v = k ? E[3 * B + q] : 0;
      re[k] = a - v; im[k] = -(d + u); if (k) { re[N - k] = a + v; im[N - k] = -(u - d); } } // conjugada, para invertir con la misma FFT
    for (let h = 0; h < OCHO; h++) { const re = RE[h], im = IM[h], o = (f + h) * HOP - HOP * 1.5;
      re[F] = im[F] = 0; fft(re, im);
      for (let i = Math.max(0, -o), z = Math.min(N, L - o); i < z; i++) { const w = win[i] * g; l[o + i] += re[i] * w; r[o + i] -= im[i] * w; } }
  }
  for (let i = 0; i < L; i++) { l[i] = l[i] * des + med; r[i] = r[i] * des + med; }
  return [l, r];
}
/* Limpieza: en cada frecuencia, la pista que menos suena ahí baja, porque casi siempre es lo que se le ha colado de otra.
   Medido con canciones de las que se tienen las pistas originales: se cuelan entre 1,5 y 3 dB menos, y en los silencios, mucho menos.
   Cuadros de 4096 cada 2048, con ventana seno; los dos canales van en una sola FFT porque bajan igual. */
const MH = N / 2, SENO = Float64Array.from({ length: N }, (_, i) => Math.sin(Math.PI * (i + .5) / N)); let lim;
function limpia(fin, ultimo) {
  const P = Object.values(out), n = P[0][0].length, pot = new Float64Array(P.length);
  lim ||= { o: -MH, resto: 0, c: P.map(() => ({ re: new Float64Array(N), im: new Float64Array(N), l: new Float64Array(MH), r: new Float64Array(MH) })) };
  [L0, R0].forEach((m, c) => { for (let i = lim.resto; i < fin; i++) { let s = m[i] * 32767; for (const k in SALE) s -= out[k][c][i]; out.resto[c][i] = Math.max(-32767, Math.min(32767, Math.round(s))); } }); lim.resto = fin;
  for (; ultimo ? lim.o < n : lim.o + N <= fin; lim.o += MH) { const o = lim.o;
    lim.c.forEach(({ re, im }, p) => { const [l, r] = P[p]; for (let i = 0, j = o; i < N; i++, j++) { const d = j >= 0 && j < n; re[i] = d ? l[j] * SENO[i] : 0; im[i] = d ? r[j] * SENO[i] : 0; } fft(re, im); });
    for (let k = 0; k <= MH; k++) { const m = (N - k) % N; let t = 1e-3;
      for (let p = 0; p < P.length; p++) { const { re, im } = lim.c[p]; t += pot[p] = re[k] * re[k] + im[k] * im[k] + re[m] * re[m] + im[m] * im[m]; }
      for (let p = 0; p < P.length; p++) { const { re, im } = lim.c[p], g = Math.sqrt(Math.sqrt(pot[p] / t)) / N; re[k] *= g; im[k] *= -g; if (m !== k) { re[m] *= g; im[m] *= -g; } } }
    lim.c.forEach(({ re, im, l, r }, p) => { const [a, b] = P[p]; fft(re, im); // conjugada, para invertir con la misma FFT
      for (let i = 0, j = o; i < MH; i++, j++) { const u = SENO[i], v = SENO[MH + i];
        if (j >= 0 && j < n) { a[j] = Math.max(-32767, Math.min(32767, Math.round(l[i] + re[i] * u))); b[j] = Math.max(-32767, Math.min(32767, Math.round(r[i] - im[i] * u))); }
        l[i] = re[MH + i] * v; r[i] = -im[MH + i] * v; } });
  }
}
async function separa(l, r) {
  await carga();
  const n = l.length, cola = {}; out = {}; lim = null; let med = 0, des = 0;
  for (let i = 0; i < n; i++) med += (l[i] + r[i]) / 2 / n;
  for (let i = 0; i < n; i++) des += ((l[i] + r[i]) / 2 - med) ** 2 / n; des = Math.sqrt(des) + 1e-6;
  for (const p of [...Object.keys(SALE), 'resto']) out[p] = [new Int16Array(n), new Int16Array(n)];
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
    limpia(fin, fin === n);
    postMessage({ fase: 'separa', p: (i + 1) / ini.length });
  }
}
// ---- qué suena en cada pista: volumen y parecido con cada familia de instrumentos, de medio en medio segundo ----
const MEDIO = 22050, VENTANAS = 19, OIDO = 441662;
// muestras de la pista k desde la posición a
function trozo(k, a, n) {
  return [L0, R0].map((m, c) => { const z = Math.min(a + n, m.length), x = new Float32Array(n);
    if (k !== 'mezcla') { const p = out[k][c]; for (let i = a; i < z; i++) x[i - a] = p[i] / 32767; return x; }
    for (let i = Math.max(0, a); i < z; i++) x[i - a] = m[i];
    return x; });
}
async function oye() {
  await pide(red, { modelos: { oido }, solo: true }, [oido.buffer]);
  const n = L0.length, info = {}; let ref = 0;
  for (const k of ['mezcla', ...Object.keys(out)]) {
    const [l, r] = trozo(k, 0, n), nivel = []; let pico = 1e-5;
    for (let a = 0; a < n; a += MEDIO) { let e = 0; for (let i = a, z = Math.min(n, a + MEDIO); i < z; i++) { const u = l[i], v = r[i]; e += u * u + v * v; pico = Math.max(pico, Math.abs(u), Math.abs(v)); } nivel.push(+Math.sqrt(e / MEDIO / 2).toFixed(6)); }
    const alto = Math.max(...nivel), y = []; if (k === 'mezcla') ref = alto;
    if (k !== 'mezcla' && alto > ref * .02) for (let a = 0; a < n; a += VENTANAS * MEDIO) {
      const x = new Float32Array(OIDO); for (let i = 0, z = Math.min(OIDO, n - a); i < z; i++) x[i] = (l[a + i] + r[a + i]) * .35 / pico;
      const o = await pide(red, { red: 'oido', e: { x: [x, [OIDO]] } }, [x.buffer]), m = o.length / VENTANAS;
      for (let w = 0; w < VENTANAS && y.length < nivel.length; w++) y.push(Array.from(o.subarray(w * m, w * m + m), v => Math.round(v * 100)));
    }
    info[k] = { nivel, oido: y };
  }
  return info;
}
// las pistas que no se quedan pasan al resto
function junta(quedan) {
  for (const k in out) if (k !== 'resto' && !quedan.includes(k)) { out.resto.forEach((d, c) => { const p = out[k][c]; for (let i = 0; i < d.length; i++) d[i] = Math.max(-32767, Math.min(32767, d[i] + p[i])); }); delete out[k]; }
}
// ---- vientos: solo en los tramos donde suenan ----
const VL = 245280, VM = 15360;
async function vientos(tramos) {
  const m = await baja(new URL('vientos.onnx', import.meta.url), () => {}); await pide(red, { modelos: { vientos: m }, solo: true }, [m.buffer]);
  const n = L0.length, o = [new Int16Array(n), new Int16Array(n)], total = tramos.reduce((s, [a, b]) => s + b - a, 0), t = trozo('resto', 0, n); let hecho = 0;
  for (const [a0, b0] of tramos) {
    let pico = .02; for (const m of t) for (let i = a0; i < b0; i++) pico = Math.max(pico, Math.abs(m[i]));
    for (let a = a0; a < b0; a += VL - 2 * VM) {
      const x = new Float32Array(2 * VL); for (let c = 0; c < 2; c++) for (let i = Math.max(0, VM - a), z = Math.min(VL, n - a + VM); i < z; i++) x[c * VL + i] = t[c][a - VM + i];
      const y = await pide(red, { red: 'vientos', e: { x: [x, [2, VL]], pico: [new Float32Array([pico * 80]), []] } }, [x.buffer]), k = Math.min(VL - 2 * VM, b0 - a);
      for (let c = 0; c < 2; c++) for (let i = 0; i < k; i++) o[c][a + i] = Math.max(-1, Math.min(1, y[c * VL + VM + i] * Math.min(1, Math.min(a + i - a0, b0 - a - i) / 4410))) * 32767; // entra y sale sin chasquidos
      hecho += k; postMessage({ fase: 'vientos', p: hecho / total });
    }
  }
  out.vientos = o; out.resto.forEach((d, c) => { for (let i = 0; i < n; i++) d[i] = Math.max(-32767, Math.min(32767, d[i] - o[c][i])); });
}
onmessage = async ({ data: d }) => {
  try {
    if (d.L) { L0 = d.L; R0 = d.R; await separa(L0, R0); postMessage({ fase: 'oido', info: await oye() }); return; }
    junta(d.quita); if (d.tramos.length) await vientos(d.tramos);
    postMessage({ fase: 'listo', pistas: out }, Object.values(out).flat().map(a => a.buffer));
  } catch (e) { postMessage({ fase: 'error', e: String(e && e.message || e) }); }
};
