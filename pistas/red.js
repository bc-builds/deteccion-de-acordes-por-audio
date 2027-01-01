// Ejecuta una o más redes de Spleeter. Hay varios a la vez, uno por núcleo, y así se separa mucho antes.
import * as ort from './ort.mjs';
const redes = {};
onmessage = async ({ data: d }) => {
  try {
    if (d.wasm) {
      ort.env.wasm.wasmBinary = d.wasm; ort.env.wasm.numThreads = d.hilos;
      for (const p in d.modelos) redes[p] = await ort.InferenceSession.create(d.modelos[p], { executionProviders: ['wasm'], enableCpuMemArena: false, enableMemPattern: false });
      postMessage({});
    } else {
      const t = new ort.Tensor('float32', d.x, [1, 2, 512, 1024]), o = {};
      for (const p in redes) { const r = await redes[p].run({ x: t }); o[p] = r.mascara.data.slice(); r.mascara.dispose?.(); }
      postMessage({ o }, Object.values(o).map(a => a.buffer));
    }
  } catch (e) { postMessage({ error: String(e && e.message || e) }); }
};
