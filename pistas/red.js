// Ejecuta las redes: Demucs, que va por etapas, y las sueltas (reconocer instrumentos y sacar los vientos).
import * as ort from './ort.mjs';
const redes = {}; let hilos = 0;
onmessage = async ({ data: d }) => {
  try {
    if (d.modelos) {
      if (!hilos) { ort.env.wasm.wasmBinary = d.wasm; ort.env.wasm.numThreads = hilos = d.hilos; }
      for (const k in redes) if (d.solo) { await redes[k].release(); delete redes[k]; }
      for (const p in d.modelos) redes[p] = await ort.InferenceSession.create(d.modelos[p], { executionProviders: ['wasm'], enableCpuMemArena: false, enableMemPattern: false });
      postMessage({});
    } else if (d.esp) {
      // Demucs va por etapas: cada una recibe lo que dejaron las anteriores, y lo que ya no hace falta se suelta
      const v = { mix: new ort.Tensor('float32', d.mix, [1, 2, d.mix.length / 2]), esp: new ort.Tensor('float32', d.esp, [1, 4, 2048, 336]) }, S = Object.keys(redes).sort().map(k => redes[k]);
      for (let i = 0; i < S.length; i++) {
        const e = {}; for (const k of S[i].inputNames) e[k] = v[k];
        Object.assign(v, await S[i].run(e));
        for (const k in v) if (k !== 'f' && k !== 't' && !S.slice(i + 1).some(s => s.inputNames.includes(k))) { v[k].dispose?.(); delete v[k]; }
      }
      const o = { f: v.f.data.slice(), t: v.t.data.slice() }; v.f.dispose?.(); v.t.dispose?.();
      postMessage({ o }, [o.f.buffer, o.t.buffer]);
    } else {
      const e = {}; for (const k in d.e) e[k] = new ort.Tensor('float32', d.e[k][0], d.e[k][1]);
      const { y } = await redes[d.red].run(e), o = y.data.slice(); y.dispose?.();
      postMessage({ o }, [o.buffer]);
    }
  } catch (e) { postMessage({ error: String(e && e.message || e) }); }
};
