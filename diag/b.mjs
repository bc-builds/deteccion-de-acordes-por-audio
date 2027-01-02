import fs from 'fs';import{createRequire}from'module';const q=createRequire(import.meta.url);
const[,,mot,ar='0',hil='4',veces='3',dir='pistas']=process.argv;
const ort=mot==='web'?await import(process.env.WEB):q('../escritorio/node_modules/onnxruntime-node');if(mot==='web')ort.env.wasm.numThreads=+hil;
const L=343980,mix=new Float32Array(2*L),esp=new Float32Array(4*2048*336);let s=1;const r=()=>(s=s*16807%2147483647)/2147483647-.5;for(let i=0;i<2*L;i++)mix[i]=r();for(let i=0;i<esp.length;i++)esp[i]=r();
const o={executionProviders:[mot==='web'?'wasm':'cpu'],enableCpuMemArena:ar==='1',enableMemPattern:ar==='1'};if(mot!=='web')o.intraOpNumThreads=+hil;
let t=performance.now();const F=fs.readdirSync(dir).filter(f=>/^demucs.*onnx$/.test(f)).sort(),S=[];for(const f of F)S.push(await ort.InferenceSession.create(mot==='web'?new Uint8Array(fs.readFileSync(dir+'/'+f)):dir+'/'+f,o));
console.log(mot,'arena',ar,'hilos',hil,'abrir',((performance.now()-t)/1000).toFixed(2));let v;
for(let k=0;k<+veces;k++){v={mix:new ort.Tensor('float32',mix,[1,2,L]),esp:new ort.Tensor('float32',esp,[1,4,2048,336])};const T=[];for(let i=0;i<S.length;i++){const e={};for(const x of S[i].inputNames)e[x]=v[x];const t=performance.now();Object.assign(v,await S[i].run(e));T.push((performance.now()-t)/1000);for(const k in v)if(k!=='f'&&k!=='t'&&!S.slice(i+1).some(s=>s.inputNames.includes(k))){v[k].dispose?.();delete v[k]}}console.log(T.reduce((a,b)=>a+b).toFixed(2),T.map(x=>x.toFixed(2)).join(' '),'MB',process.memoryUsage().rss/1e6|0)}
fs.writeFileSync(`sal-${mot}-${dir.split('/').pop()}.f32`,Buffer.concat([v.f,v.t].map(x=>Buffer.from(x.data.buffer,x.data.byteOffset,x.data.byteLength))));process.exit(0)
