// Separa una canción en voz, batería y bajo con Spleeter (Deezer, MIT). El resto es la mezcla menos esas tres.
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
const pide = (w, d, t) => new Promise((ok, mal) => {
  w.onmessage = ({ data }) => data.error ? mal(new Error(data.error)) : ok(data.o);
  w.onerror = e => { e.preventDefault(); mal(new Error('no-modelo')); };
  w.postMessage(d, t);
});
async function carga() {
  if (redes) return;
  let n = 0; const suma = k => { n += k; postMessage({ fase: 'modelo', p: Math.min(1, n / 74e6) }); };
  const base = new URL('.', import.meta.url), nucleos = navigator.hardwareConcurrency || 2;
  // una red por núcleo; con poca memoria o pocos núcleos, dos redes en cada uno de dos
  const k = nucleos >= 4 && (navigator.deviceMemory || 8) >= 8 ? 4 : 2, hilos = self.crossOriginIsolated && nucleos >= 8 ? 2 : 1;
  const [wasm, ...m] = await Promise.all(['ort.wasm', ...PISTAS.map(p => p + '.onnx')].map(u => baja(new URL(u, base), suma)));
  redes = await Promise.all(Array.from({ length: k }, async (_, i) => {
    const w = new Worker(new URL('red.js', base), { type: 'module' }), modelos = {};
    PISTAS.forEach((p, q) => { if (q % k === i) modelos[p] = m[q]; });
    await pide(w, { wasm: wasm.slice().buffer, modelos, hilos }, Object.values(modelos).map(a => a.buffer)); return w;
  }));
}
const H = N / 2 + 1;
async function separa(L, R) {
  await carga();
  const n = L.length, frames = Math.ceil(n / HOP) + 3, out = {}; // cuadro f: empieza en (f-3)*HOP
  for (const p of PISTAS.slice(0, 3)) out[p] = [new Int16Array(n), new Int16Array(n)];
  // suma con solape: solo hace falta guardar N muestras por pista
  const ola = PISTAS.slice(0, 3).map(() => [new Float32Array(N), new Float32Array(N)]), re = new Float64Array(N), im = new Float64Array(N);
  // dos juegos de memoria: uno suena en las redes mientras el otro se prepara
  const mem = [0, 1].map(() => ({ Lr: new Float32Array(T * H), Li: new Float32Array(T * H), Rr: new Float32Array(T * H), Ri: new Float32Array(T * H), x: new Float32Array(2 * T * F) }));
  function analiza(s) {
    const b = mem[s / T % 2], { Lr, Li, Rr, Ri, x } = b, c = Math.min(T, frames - s); x.fill(0); let pico = 0;
    for (let f = 0; f < c; f++) {
      const o = (s + f - 3) * HOP;
      for (let i = 0; i < N; i++) { const j = o + i, w = win[i]; re[i] = j >= 0 && j < n ? L[j] * w : 0; im[i] = j >= 0 && j < n ? R[j] * w : 0; }
      fft(re, im);
      for (let k = 0, q = f * H; k < H; k++, q++) { const m = (N - k) % N; // separa los dos canales de una sola FFT
        const a = Lr[q] = (re[k] + re[m]) / 2, d = Li[q] = (im[k] - im[m]) / 2, e = Rr[q] = (im[k] + im[m]) / 2, g = Ri[q] = (re[m] - re[k]) / 2;
        if (k < F) { const u = x[f * F + k] = Math.sqrt(a * a + d * d), v = x[T * F + f * F + k] = Math.sqrt(e * e + g * g); if (u > pico) pico = u; if (v > pico) pico = v; } }
    }
    return { ...b, s, c, pico };
  }
  const estima = async z => z.pico > .05 ? Object.assign({}, ...await Promise.all(redes.map(w => pide(w, { x: z.x })))) : null; // en silencio no hace falta la red
  function monta({ Lr, Li, Rr, Ri, s, c, est }) {
    // máscaras proporcionales a la energía estimada de cada pista (siempre suman 1)
    if (est) { const { voz: a, bateria: b, bajo: d, resto: e } = est; for (let i = 0; i < a.length; i++) { const A = a[i] * a[i], B = b[i] * b[i], C = d[i] * d[i], S = A + B + C + e[i] * e[i] + 1e-9; a[i] = A / S; b[i] = B / S; d[i] = C / S; } }
    for (let p = 0; p < 3; p++) {
      const [ol, or] = ola[p], [dl, dr] = out[PISTAS[p]], m = est && est[PISTAS[p]];
      for (let f = 0; f < c; f++) {
        const o = (s + f - 3) * HOP;
        if (m) {
          const ml = f * F, mr = T * F + f * F; let al = 0, ar = 0;
          for (let k = F - 128; k < F; k++) { al += m[ml + k] / 128; ar += m[mr + k] / 128; } // por encima de 11 kHz
          for (let k = 0, q = f * H; k < H; k++, q++) { const gl = k < F ? m[ml + k] : al, gr = k < F ? m[mr + k] : ar, a = Lr[q] * gl, b = Li[q] * gl, u = Rr[q] * gr, v = Ri[q] * gr;
            // conjugada, para invertir con la misma FFT
            re[k] = a - v; im[k] = -(b + u); if (k && k < N / 2) { re[N - k] = a + v; im[N - k] = -(u - b); } }
          fft(re, im);
          for (let i = 0; i < N; i++) { const w = win[i] / (N * 1.5); ol[i] += re[i] * w; or[i] -= im[i] * w; }
        }
        for (let i = 0; i < HOP; i++) { const j = o + i; if (j >= 0 && j < n) { dl[j] = Math.max(-1, Math.min(1, ol[i])) * 32767; dr[j] = Math.max(-1, Math.min(1, or[i])) * 32767; } }
        ol.copyWithin(0, HOP); ol.fill(0, N - HOP); or.copyWithin(0, HOP); or.fill(0, N - HOP);
      }
    }
    postMessage({ fase: 'separa', p: Math.min(1, (s + c) / frames) });
  }
  // mientras las redes trabajan en un trozo, aquí se monta el anterior y se prepara el siguiente
  let z = analiza(0), antes = null;
  while (z) {
    const e = estima(z); e.catch(() => {});
    if (antes) monta(antes);
    const sig = z.s + T < frames ? analiza(z.s + T) : null;
    z.est = await e; antes = z; z = sig;
  }
  monta(antes);
  return out;
}
onmessage = async ({ data }) => {
  try { const o = await separa(data.L, data.R); postMessage({ fase: 'listo', pistas: o }, Object.values(o).flat().map(a => a.buffer)); }
  catch (e) { postMessage({ fase: 'error', e: String(e && e.message || e) }); }
};
