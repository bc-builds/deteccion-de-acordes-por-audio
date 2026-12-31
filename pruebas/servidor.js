// Sirve la carpeta del proyecto en local: node pruebas/servidor.js [puerto]
const fs=require('fs'),p=require('path'),raiz=p.resolve(__dirname,'..'),T={'.html':'text/html','.js':'text/javascript','.mjs':'text/javascript','.wasm':'application/wasm'};
module.exports=puerto=>new Promise(ok=>{const s=require('http').createServer((q,r)=>{const f=p.join(raiz,p.normalize(decodeURI(q.url.split('?')[0])).replace(/\/$/,'/index.html'));fs.readFile(f,(e,d)=>{r.writeHead(e?404:200,{'content-type':T[p.extname(f)]||'application/octet-stream'});r.end(d)})}).listen(puerto,'127.0.0.1',()=>ok(s))});
if(require.main===module)module.exports(+process.argv[2]||8080).then(s=>console.log('http://localhost:'+s.address().port));
