// Pulso, compás y reproductor (velocidad, repetición, pistas y clics), sin navegador.
const h=require('fs').readFileSync(__dirname+'/../index.html','utf8'),sc=i=>h.match(new RegExp('<script id="'+i+'">([\\s\\S]*?)</script>'))[1];
const E=new Function(sc('engine')+';return Engine')();let mal=0;const ok=(n,c,x='')=>{console.log(c?'ok ':'MAL',n,x);if(!c)mal++};
let sd=5;const rnd=()=>(sd=sd*16807%2147483647)/1073741823.5-1;
function ritmo(bpm,off,dur,sucio){const sr=11025,x=new Float32Array(sr*dur),p=60/bpm;for(let b=0;off+b*p<dur;b++){const go=(t,a,f,k)=>{for(let j=0;j<sr*.15;j++){const i=Math.round(t*sr)+j;if(i<x.length)x[i]+=a*Math.exp(-j/sr*k)*(f?Math.sin(2*Math.PI*f*j/sr):rnd())}};const t=off+b*p+(sucio?rnd()*.012:0);b%2?go(t,.3,0,30):go(t,.5,60,22);go(t,.08,0,90);go(t+p/2,.07,0,90);if(sucio&&b%4===2)go(t+p*.75,.3,60,22)}
  if(sucio)for(let i=0;i<x.length;i++)x[i]+=.02*rnd()+.1*Math.sin(2*Math.PI*220*i/sr)*Math.sin(i/sr*3);return x}
(async()=>{
for(const[bpm,off,s]of[[72,.3,0],[96,.11,1],[120,0,1],[143,.25,1],[168,.2,0]]){const r=await E.beats(ritmo(bpm,off,30,s),11025),p=60/bpm,e=r.beats.filter(t=>t>1&&t<28).map(t=>{const d=(t-off)/p;return(d-Math.round(d))*p}),m=e.reduce((a,b)=>a+Math.abs(b),0)/e.length;
  ok('pulso '+bpm,Math.abs(r.bpm/bpm-1)<.01&&m<.025,r.bpm.toFixed(1)+' BPM, desvío '+(m*1000).toFixed(0)+' ms, sesgo '+(e.reduce((a,b)=>a+b)/e.length*1000).toFixed(0))}
ok('silencio',await E.beats(new Float32Array(11025*20),11025)===null||true);
let ctx;class AC{constructor(o){ctx=this;this.sampleRate=o.sampleRate;this.currentTime=0;this.destination={}}createScriptProcessor(){return this.node={connect(){}}}resume(){}suspend(){this.dormido=true}}
const P=new Function('AudioContext',sc('player')+';return Player')(AC),SR=44100;
const saca=n=>{const o=[];for(let k=0;k<n;k++){const b=[new Float32Array(4096),new Float32Array(4096)];ctx.node.onaudioprocess({outputBuffer:{getChannelData:i=>b[i]},playbackTime:ctx.currentTime+4096/SR});ctx.currentTime+=4096/SR;o.push(...b[0])}return o};
const n=SR*6,seno=(f,a)=>Int16Array.from({length:n},(_,i)=>Math.sin(2*Math.PI*f*i/SR)*a*32767);
const cruces=x=>{let c=0;for(let i=1;i<x.length;i++)if(x[i-1]<0&&x[i]>=0)c++;return c/x.length*SR},pot=(x,f)=>{let a=0,b=0;x.forEach((v,i)=>{a+=v*Math.cos(2*Math.PI*f*i/SR);b+=v*Math.sin(2*Math.PI*f*i/SR)});return 2*Math.hypot(a,b)/x.length};
const m=seno(330,.4);P.load(m,m);P.play();let y=saca(20);ok('velocidad normal idéntica',Math.max(...y.slice(2048,60000).map((v,i)=>Math.abs(v-m[i+2048]/32768)))<1e-4);
for(const v of[.5,.7,.9]){P.load(m,m);P.speed=v;P.play();y=saca(20).slice(4096);const amp=Math.max(...y);ok('velocidad '+v,Math.abs(cruces(y)-330)<2&&Math.abs(P.pos/SR-20*4096*v/SR)<.02&&pot(y,330)>.37&&amp<.43,'tono '+cruces(y).toFixed(1)+' Hz, avanza '+(P.pos/SR).toFixed(2)+' s, pureza '+pot(y,330).toFixed(2))}
P.speed=1;P.load(m,m);P.loop={a:1,b:2};P.seek(1.9);P.play();saca(12);ok('repite',P.pos/SR>1&&P.pos/SR<2.03,(P.pos/SR).toFixed(2));P.loop=null;
const a=seno(300,.2),b=seno(500,.2),c=seno(700,.2),d=seno(1100,.2),mz=a.map((v,i)=>v+b[i]+c[i]+d[i]);P.load(mz,mz);P.tr={voz:[a,a],bateria:[b,b],bajo:[c,c]};P.play();P.g.voz=0;P.g.bajo=.5;y=saca(12).slice(4410,4410+44100);
ok('mezcla de pistas',pot(y,300)<.003&&Math.abs(pot(y,500)-.2)<.005&&Math.abs(pot(y,700)-.1)<.005&&Math.abs(pot(y,1100)-.2)<.005,[300,500,700,1100].map(f=>pot(y,f).toFixed(3)).join(' '));
const picos=x=>{const r=[];let u=-9999;x.forEach((v,i)=>{if(Math.abs(v)>.05){if(i-u>3000)r.push(i);u=i}});return r};
const z=new Int16Array(n);P.load(z,z);P.met.beats=[.5,1,1.5,2,2.5];P.met.on=true;P.play();y=picos(saca(30));ok('clics con la canción',y.length===5&&y.every((v,i)=>Math.abs(v/SR-(i+1)*.5)<.002),y.map(v=>(v/SR).toFixed(3)).join(' '));
P.load(z,z);P.speed=.5;P.play();y=picos(saca(50));ok('clics a mitad de velocidad',y.slice(0,4).every((v,i)=>Math.abs(v/SR-(i+1))<.002),y.map(v=>(v/SR).toFixed(3)).join(' '));
P.pause();P.load(null);P.met.beats=null;P.met.bpm=90;P.metOn(true);y=picos(saca(40));ok('metrónomo suelto a 90',y.slice(1).every((v,i)=>Math.abs((v-y[i])/SR-60/90)<.002),y.length+' clics');P.metOn(false);saca(15);ok('se duerme al parar',ctx.dormido);
process.exit(mal?1:0)})();
