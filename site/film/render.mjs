// render.mjs page.html out-dir wide|tall fps [from to] : a picture of each frame, by a Chrome of its own. Or stills: ... stills 1,2.5,7
import {spawn} from 'child_process';import fs from 'fs';import os from 'os';import path from 'path';
const [page,dir,shape,fps,a,z]=process.argv.slice(2),W=shape=='tall'?1080:1920,H=shape=='tall'?1920:1080;fs.mkdirSync(dir,{recursive:true});
const home=fs.mkdtempSync(path.join(os.tmpdir(),'film-')),port=9400+Math.floor(Math.random()*4000);
const c=spawn(process.env.CHROME||'/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',['--headless=new','--hide-scrollbars','--force-color-profile=srgb','--remote-debugging-port='+port,'--user-data-dir='+home,'about:blank'],{stdio:'ignore'});
const nap=t=>new Promise(r=>setTimeout(r,t));let ws;for(let i=0;i<100&&!ws;i++){await nap(200);try{ws=(await(await fetch(`http://127.0.0.1:${port}/json`)).json()).find(x=>x.type=='page').webSocketDebuggerUrl}catch{}}
const s=new WebSocket(ws);await new Promise(r=>s.onopen=r);let id=0,p={};s.onmessage=m=>{const d=JSON.parse(m.data);if(p[d.id]){p[d.id](d);delete p[d.id]}};const S=(m,x={})=>new Promise(r=>{p[++id]=r;s.send(JSON.stringify({id,method:m,params:x}))});
await S('Emulation.setDeviceMetricsOverride',{width:W,height:H,deviceScaleFactor:1,mobile:false});await S('Page.enable');await S('Page.navigate',{url:'file://'+path.resolve(page)+(shape=='tall'?'#tall':'')});await nap(900);
const E=async x=>{const r=(await S('Runtime.evaluate',{expression:x,returnByValue:true,awaitPromise:true})).result;if(r.exceptionDetails)throw Error(r.exceptionDetails.exception.description);return r.result.value};
await E('document.fonts.ready.then(()=>1)');const LEN=await E('LEN');
const shot=async(t,f)=>{await E(`seek(${t})`);const r=await S('Page.captureScreenshot',{format:'jpeg',quality:fps=='stills'?80:94});fs.writeFileSync(path.join(dir,f),Buffer.from(r.result.data,'base64'))};
try{if(fps=='stills')for(const t of a.split(','))await shot(+t,`s${(+t).toFixed(2).padStart(5,'0')}.jpg`);
else for(let n=+(a||0);n<Math.min(+(z||1e9),LEN*fps);n++)await shot(n/fps,`${String(n).padStart(5,'0')}.jpg`)}finally{s.close();c.kill();await nap(300);fs.rmSync(home,{recursive:true,force:true})}
