// Separa una canción en voz, batería y bajo con Spleeter (Deezer, MIT). El resto es la mezcla menos esas tres.
import * as ort from './ort.mjs';
const N = 4096, HOP = 1024, T = 512, F = 1024, PISTAS = ['voz', 'bateria', 'bajo', 'resto'];
const win = Float32Array.from({ length: N }, (_, i) => .5 - .5 * Math.cos(2 * Math.PI * i / N));
const cos = Float64Array.from({ length: N / 2 }, (_, i) => Math.cos(2 * Math.PI * i / N)), sin = Float64Array.from({ length: N / 2 }, (_, i) => -Math.sin(2 * Math.PI * i / N));
const rev = new Uint16Array(N); for (let i = 0; i < N; i++) rev[i] = rev[i >> 1] >> 1 | (i & 1 ? N >> 1 : 0);
function fft(re, im) {
  for (let i = 0; i < N; i++) { const j = rev[i]; if (i < j) { let t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; } }
  for (let h = 1; h < N; h <<= 1) { const st = N / 2 / h;
    for (let k = 0; k < h; k++) { const wr = cos[k * st], wi = sin[k * st];
      for (let a = k; a < N; a += 2 * h) { const b = a + h, xr = re[b] * wr - im[b] * wi, xi = re[b] * wi + im[b] * wr; re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi; } } }
}
let redes = null;
async function baja(url, suma) {
  const r = await fetch(url); if (!r.ok) throw new Error('no-modelo');
  const p = []; let n = 0; const l = r.body.getReader();
  for (;;) { const { done, value } = await l.read(); if (done) break; p.push(value); n += value.length; suma(value.length); }
  const o = new Uint8Array(n); n = 0; for (const x of p) { o.set(x, n); n += x.length; } return o;
}
async function carga() {
  if (redes) return;
  let n = 0; const suma = k => { n += k; postMessage({ fase: 'modelo', p: Math.min(1, n / 73e6) }); };
  const base = new URL('.', import.meta.url);
  ort.env.wasm.wasmBinary = (await baja(new URL('ort.wasm', base), suma)).buffer;
  ort.env.wasm.numThreads = self.crossOriginIsolated ? Math.max(1, Math.min(4, navigator.hardwareConcurrency - 1)) : 1;
  const r = {};
  for (const p of PISTAS) r[p] = await ort.InferenceSession.create(await baja(new URL(p + '.onnx', base), suma), { executionProviders: ['wasm'] });
  redes = r;
}
async function separa(L, R) {
  await carga();
  const n = L.length, frames = Math.ceil(n / HOP) + 3, out = {}; // cuadro f: empieza en (f-3)*HOP
  for (const p of PISTAS.slice(0, 3)) out[p] = [new Int16Array(n), new Int16Array(n)];
  // suma con solape: solo hace falta guardar N muestras por pista
  const ola = PISTAS.slice(0, 3).map(() => [new Float32Array(N), new Float32Array(N)]);
  const H = N / 2 + 1, Lr = new Float32Array(T * H), Li = new Float32Array(T * H), Rr = new Float32Array(T * H), Ri = new Float32Array(T * H);
  const re = new Float64Array(N), im = new Float64Array(N), x = new Float32Array(2 * T * F);
  for (let s = 0; s < frames; s += T) {
    const c = Math.min(T, frames - s); x.fill(0); let pico = 0;
    for (let f = 0; f < c; f++) {
      const o = (s + f - 3) * HOP;
      for (let i = 0; i < N; i++) { const j = o + i, w = win[i]; re[i] = j >= 0 && j < n ? L[j] * w : 0; im[i] = j >= 0 && j < n ? R[j] * w : 0; }
      fft(re, im);
      for (let k = 0, q = f * H; k < H; k++, q++) { const m = (N - k) % N; // separa los dos canales de una sola FFT
        Lr[q] = (re[k] + re[m]) / 2; Li[q] = (im[k] - im[m]) / 2; Rr[q] = (im[k] + im[m]) / 2; Ri[q] = (re[m] - re[k]) / 2;
        if (k < F) { const a = x[f * F + k] = Math.hypot(Lr[q], Li[q]), b = x[T * F + f * F + k] = Math.hypot(Rr[q], Ri[q]); if (a > pico) pico = a; if (b > pico) pico = b; } }
    }
    let est = null;
    if (pico > .05) { // en silencio no hace falta la red
      est = []; const t = new ort.Tensor('float32', x, [1, 2, T, F]);
      for (const p of PISTAS) { const r = await redes[p].run({ x: t }); est.push(r.mascara.data.slice()); r.mascara.dispose?.(); }
      // máscaras proporcionales a la energía estimada de cada pista (siempre suman 1)
      const [a, b, c4, d] = est; for (let i = 0; i < a.length; i++) { const A = a[i] * a[i], B = b[i] * b[i], C = c4[i] * c4[i], S = A + B + C + d[i] * d[i] + 1e-9; a[i] = A / S; b[i] = B / S; c4[i] = C / S; }
    }
    for (let f = 0; f < c; f++) {
      const o = (s + f - 3) * HOP;
      for (let p = 0; p < 3; p++) {
        const [ol, or] = ola[p];
        if (est) {
          const m = est[p], ml = f * F, mr = T * F + f * F; let al = 0, ar = 0;
          for (let k = F - 128; k < F; k++) { al += m[ml + k] / 128; ar += m[mr + k] / 128; } // por encima de 11 kHz
          for (let k = 0, q = f * H; k < H; k++, q++) { const gl = k < F ? m[ml + k] : al, gr = k < F ? m[mr + k] : ar, a = Lr[q] * gl, b = Li[q] * gl, u = Rr[q] * gr, v = Ri[q] * gr;
            // conjugada, para invertir con la misma FFT
            re[k] = a - v; im[k] = -(b + u); if (k && k < N / 2) { re[N - k] = a + v; im[N - k] = -(u - b); } }
          fft(re, im);
          for (let i = 0; i < N; i++) { const w = win[i] / (N * 1.5); ol[i] += re[i] * w; or[i] -= im[i] * w; }
        }
        const [dl, dr] = out[PISTAS[p]];
        for (let i = 0; i < HOP; i++) { const j = o + i; if (j >= 0 && j < n) { dl[j] = Math.max(-1, Math.min(1, ol[i])) * 32767; dr[j] = Math.max(-1, Math.min(1, or[i])) * 32767; } }
        ol.copyWithin(0, HOP); ol.fill(0, N - HOP); or.copyWithin(0, HOP); or.fill(0, N - HOP);
      }
    }
    postMessage({ fase: 'separa', p: Math.min(1, (s + c) / frames) });
  }
  return out;
}
onmessage = async ({ data }) => {
  try { const o = await separa(data.L, data.R); postMessage({ fase: 'listo', pistas: o }, Object.values(o).flat().map(a => a.buffer)); }
  catch (e) { postMessage({ fase: 'error', e: String(e && e.message || e) }); }
};
