// en Electron: ¿carga el motor en un proceso aparte y en su hilo? ¿cuánto tarda?
const{app,utilityProcess}=require('electron');app.whenReady().then(()=>{const p=utilityProcess.fork(__dirname+'/hijo.cjs',[],{stdio:'inherit'});p.on('exit',c=>{console.log('salida',c);app.exit(0)})});
