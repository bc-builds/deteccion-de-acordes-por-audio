// Piezas que comparten los dos separadores
export const N = 4096;
export const win = Float32Array.from({ length: N }, (_, i) => .5 - .5 * Math.cos(2 * Math.PI * i / N));
const cos = Float64Array.from({ length: N / 2 }, (_, i) => Math.cos(2 * Math.PI * i / N)), sin = Float64Array.from({ length: N / 2 }, (_, i) => -Math.sin(2 * Math.PI * i / N));
const rev = new Uint16Array(N); for (let i = 0; i < N; i++) rev[i] = rev[i >> 1] >> 1 | (i & 1 ? N >> 1 : 0);
export function fft(re, im) {
  for (let i = 0; i < N; i++) { const j = rev[i]; if (i < j) { let t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; } }
  for (let h = 1; h < N; h <<= 1) { const st = N / 2 / h;
    for (let k = 0; k < h; k++) { const wr = cos[k * st], wi = sin[k * st];
      for (let a = k; a < N; a += 2 * h) { const b = a + h, xr = re[b] * wr - im[b] * wi, xi = re[b] * wi + im[b] * wr; re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi; } } }
}
export async function baja(url, suma) {
  const r = await fetch(url); if (!r.ok) throw new Error('no-modelo');
  const p = []; let n = 0; const l = r.body.getReader();
  for (;;) { const { done, value } = await l.read(); if (done) break; p.push(value); n += value.length; suma(value.length); }
  const o = new Uint8Array(n); n = 0; for (const x of p) { o.set(x, n); n += x.length; } return o;
}
export const pide = (w, d, t) => new Promise((ok, mal) => {
  w.onmessage = ({ data }) => data.error ? mal(new Error(data.error)) : ok(data.o);
  w.onerror = e => { e.preventDefault(); mal(new Error('no-modelo')); };
  w.postMessage(d, t);
});
