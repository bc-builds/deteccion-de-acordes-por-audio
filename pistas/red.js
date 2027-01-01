// Ejecuta una o más redes, de Spleeter o de Demucs. Hay varios a la vez, uno por núcleo, y así se separa mucho antes.
import * as ort from './ort.mjs';
const redes = {};
onmessage = async ({ data: d }) => {
  try {
    if (d.wasm) {
      ort.env.wasm.wasmBinary = d.wasm; ort.env.wasm.numThreads = d.hilos;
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
      const t = new ort.Tensor('float32', d.x, [1, 2, 512, 1024]), o = {};
      for (const p in redes) { const r = await redes[p].run({ x: t }); o[p] = r.mascara.data.slice(); r.mascara.dispose?.(); }
      postMessage({ o }, Object.values(o).map(a => a.buffer));
    }
  } catch (e) { postMessage({ error: String(e && e.message || e) }); }
};
