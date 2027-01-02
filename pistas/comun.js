// Piezas del separador de pistas
export const N = 4096;
export const win = Float32Array.from({ length: N }, (_, i) => .5 - .5 * Math.cos(2 * Math.PI * i / N));
const rev = new Uint16Array(N); for (let i = 0; i < N; i++) rev[i] = rev[i >> 1] >> 1 | (i & 1 ? N >> 1 : 0);
// giros de cada pasada, seguidos en memoria: w, w² y w³
const giros = [4, 16, 64, 256, 1024].map(h => Float64Array.from({ length: 6 * h }, (_, i) => { const t = -2 * Math.PI * (i / 6 | 0) * ((i % 6 >> 1) + 1) / (4 * h); return i & 1 ? Math.sin(t) : Math.cos(t); }));
/** FFT de 4096 puntos, de cuatro en cuatro */
export function fft(re, im) {
  for (let i = 0; i < N; i++) { const j = rev[i]; if (i < j) { let t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; } }
  for (let a = 0; a < N; a += 4) {
    const Ar = re[a] + re[a + 1], Ai = im[a] + im[a + 1], Br = re[a] - re[a + 1], Bi = im[a] - im[a + 1], Cr = re[a + 2] + re[a + 3], Ci = im[a + 2] + im[a + 3], Dr = re[a + 2] - re[a + 3], Di = im[a + 2] - im[a + 3];
    re[a] = Ar + Cr; im[a] = Ai + Ci; re[a + 2] = Ar - Cr; im[a + 2] = Ai - Ci; re[a + 1] = Br + Di; im[a + 1] = Bi - Dr; re[a + 3] = Br - Di; im[a + 3] = Bi + Dr;
  }
  for (let p = 0, h = 4; h < N; h *= 4, p++) { const G = giros[p];
    for (let b = 0; b < N; b += 4 * h) for (let k = 0, g = 0; k < h; k++, g += 6) {
      const a = b + k, c = a + h, d = c + h, e = d + h, x1 = re[c], y1 = im[c], x2 = re[d], y2 = im[d], x3 = re[e], y3 = im[e], ur = G[g], ui = G[g + 1], vr = G[g + 2], vi = G[g + 3], wr = G[g + 4], wi = G[g + 5];
      const pr = x1 * vr - y1 * vi, pi = x1 * vi + y1 * vr, qr = x2 * ur - y2 * ui, qi = x2 * ui + y2 * ur, sr = x3 * wr - y3 * wi, si = x3 * wi + y3 * wr;
      const Ar = re[a] + pr, Ai = im[a] + pi, Br = re[a] - pr, Bi = im[a] - pi, Cr = qr + sr, Ci = qi + si, Dr = qr - sr, Di = qi - si;
      re[a] = Ar + Cr; im[a] = Ai + Ci; re[d] = Ar - Cr; im[d] = Ai - Ci; re[c] = Br + Di; im[c] = Bi - Dr; re[e] = Br - Di; im[e] = Bi + Dr;
    } }
}
export async function baja(url, suma) {
  const r = await fetch(url); if (!r.ok) throw new Error('no-modelo');
  const p = []; let n = 0; const l = r.body.getReader();
  for (;;) { const { done, value } = await l.read(); if (done) break; p.push(value); n += value.length; suma(value.length); }
  const o = new Uint8Array(n); n = 0; for (const x of p) { o.set(x, n); n += x.length; } return o;
}
export const pide = (w, d, t) => new Promise((ok, mal) => {
  w.onmessage = ({ data }) => data.error ? mal(new Error(data.error)) : ok(data.o);
  w.onerror = e => { e.preventDefault(); mal(new Error('no-modelo ' + (e.message || ''))); };
  w.postMessage(d, t);
});
