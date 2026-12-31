const fs=require('fs');const h=fs.readFileSync(__dirname+'/../index.html','utf8');
const E=new Function(h.match(/<script id="engine">([\s\S]*?)<\/script>/)[1]+';return Engine')();
const N='C C# D D# E F F# G G# A A# B'.split(' ');const IV={'':[0,4,7],m:[0,3,7],'7':[0,4,7,10],maj7:[0,4,7,11],m7:[0,3,7,10],sus4:[0,5,7],sus2:[0,2,7],dim:[0,3,6]};
// shapes: check every diagram's notes
let bad=0;for(let r=0;r<12;r++)for(const s in IV){const f=E.shape(r,s).f,pcs=new Set(f.map((v,i)=>v<0?-1:(E.TUNING[i]+v)%12).filter(v=>v>=0)),w=IV[s].map(k=>(r+k)%12);
 const extra=[...pcs].some(p=>!w.includes(p)),miss=w.filter((p,i)=>!pcs.has(p)&&i!==2);if(extra||miss.length||f.some(v=>v>15)){bad++;console.log('bad shape',N[r]+s,f)}}
console.log('shapes bad',bad);
let sd=1;const rnd=()=>(sd=sd*16807%2147483647)/1073741823.5-1;
function song(P,{drums=0,mel=0,noise=0,det=0,dur=2,sr=11025}){const x=new Float32Array(sr*dur*P.length);
 const tone=(m,t,d,a)=>{const f=440*2**((m-69+det)/12);for(let i=0;i<d*sr;i++){const k=Math.floor(t*sr)+i;if(k>=x.length)break;const u=i/sr,e=Math.min(1,u*80)*Math.exp(-u*1.2)*Math.min(1,(d-u)*30);let y=0;for(let h=1;h<9&&h*f<sr/2;h++)y+=Math.sin(2*Math.PI*f*h*u+h)/h**1.2;x[k]+=a*e*y}};
 P.forEach(([r,s],b)=>{const t=b*dur;IV[s].forEach(k=>tone(52+((r+k-52)%12+12)%12,t,dur,.1));tone(36+r%12,t,dur,.15);
  if(mel)for(let q=0;q<dur*4;q++){const sc=[0,2,4,5,7,9,11];tone(67+sc[Math.floor((rnd()+1)*3.49)],t+q/4,.25,mel)}
  if(drums)for(let q=0;q<dur*4;q++)for(let i=0;i<sr*.08;i++)x[Math.floor((t+q/4)*sr)+i]+=drums*rnd()*Math.exp(-i/sr*50)});
 if(noise)for(let i=0;i<x.length;i++)x[i]+=noise*rnd();return x}
(async()=>{const pops=[[[0,''],[7,''],[9,'m'],[5,'']],[[9,'m'],[5,''],[0,''],[7,'']],[[2,'m7'],[7,'7'],[0,'maj7'],[9,'m']],[[4,'m'],[11,'m'],[0,''],[2,'sus4'],[2,'']]];
for(const[l,o]of Object.entries({limpio:{},desafinado:{det:.35},mezcla:{drums:.25,mel:.09,noise:.01},dura:{drums:.5,mel:.16,noise:.03},rapido:{dur:1,drums:.25,mel:.08}}))for(const simple of[false,true]){let ok=0,maj=0,n=0,sg=0,exp=0;
 for(const p of pops){const P=[...p,...p,...p],x=song(P,o),d=o.dur||2,r=await E.analyze(x,11025),pa=E.decode(r.fr,simple).path();sg+=E.segments(pa,r.times).length;exp+=P.length;
  pa.forEach((c,i)=>{const w=P[Math.min(P.length-1,Math.floor(r.times[i]/d))];n++;if(!c.n&&c.r===w[0]){if(c.s===w[1])ok++;if(/^m(?!a)/.test(c.s)===/^m(?!a)/.test(w[1]))maj++}})}
 console.log(l,simple?'simple':'full','exacto',(ok/n*100).toFixed(0),'raíz+modo',(maj/n*100).toFixed(0),'segs',sg,'/',exp)}
const k=pops.slice(0,1)[0];const r=await E.analyze(song([...k,...k],{}),11025);console.log('key',E.key(E.segments(E.decode(r.fr).path(),r.times)));
let t=Date.now();const L=song(Array.from({length:120},(_,i)=>k[i%4]),{});t=Date.now();const q=await E.analyze(L,11025);E.decode(q.fr).path();console.log('4min en ms',Date.now()-t);
const m=song([...pops[0],...pops[0]],{drums:.25,mel:.09,sr:48000});const b=Buffer.alloc(44+m.length*2);b.write('RIFF');b.writeUInt32LE(36+m.length*2,4);b.write('WAVEfmt ',8);b.writeUInt32LE(16,16);b.writeUInt16LE(1,20);b.writeUInt16LE(1,22);b.writeUInt32LE(48000,24);b.writeUInt32LE(96000,28);b.writeUInt16LE(2,32);b.writeUInt16LE(16,34);b.write('data',36);b.writeUInt32LE(m.length*2,40);m.forEach((v,i)=>b.writeInt16LE(Math.max(-1,Math.min(1,v*.7))*32767|0,44+i*2));fs.writeFileSync(__dirname+'/mix.wav',b);
})();
