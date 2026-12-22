// Files tab against the Android agent, as the web speaks it. / La pestaña Ficheros contra el agente Android, como la web.
import WebSocket from 'ws'; import crypto from 'crypto';
const H=process.env.SRV||'mcapoco-srv', b=s=>Buffer.from(s).toString('base64'); let ck,node,bad=0,tries=0;
const ok=(c,t)=>{console.log((c?'OK   ':'BAD  ')+t); if(!c)bad++;};
const ctl=new WebSocket(`wss://${H}/control.ashx`,{headers:{'x-meshauth':b('admin')+','+b('Admin-Pass-1234')},rejectUnauthorized:false});
ctl.on('message',d=>{const m=JSON.parse(d); if(m.action==='serverinfo')ctl.send('{"action":"authcookie"}'); else if(m.action==='authcookie'){ck=m;ctl.send('{"action":"nodes"}');}
 else if(m.action==='nodes'){for(const g in m.nodes)for(const n of m.nodes[g])if((!process.env.DEV||n.name.includes(process.env.DEV))&&n.agent?.id===14&&(n.conn&1))node=n; if(!node){if(++tries>30){console.log("no android");process.exit(2);}setTimeout(()=>ctl.send('{"action":"nodes"}'),1000);return;} run().catch(e=>{console.log('ERROR',e.message);process.exit(1);});}});
function tunnel(p,first){return new Promise(res=>{const id=crypto.randomBytes(8).toString('hex');
 ctl.send(JSON.stringify({action:'msg',type:'tunnel',nodeid:node._id,usage:p,value:`*/meshrelay.ashx?p=${p}&nodeid=${node._id}&id=${id}&rauth=${ck.rcookie}`}));
 const r=new WebSocket(`wss://${H}/meshrelay.ashx?browser=1&p=${p}&nodeid=${node._id}&id=${id}&auth=${ck.cookie}`,{rejectUnauthorized:false}); r.q=[];
 r.on('message',(d,bin)=>{const t=d.toString(); if(!bin&&(t==='c'||t==='cr')){if(first)r.send(first);r.send(String(p));setTimeout(()=>res(r),400);return;} if(d.length===1)return; r.q.push([d,bin]);});});}
const until=async(r,f,t=8000)=>{const e=Date.now()+t;for(;;){const i=r.q.findIndex(([d])=>{try{return f(JSON.parse(d));}catch{return false;}});if(i>=0)return JSON.parse(r.q.splice(i,1)[0][0]);if(Date.now()>e)throw new Error('never arrives: '+f);await new Promise(x=>setTimeout(x,30));}};
async function run(){const r=await tunnel(5),s=o=>r.send(Buffer.from(JSON.stringify(o))); let q=0;
 const ls=async p=>{const i=++q;s({action:'ls',path:p,reqid:i});return (await until(r,m=>m.dir!==undefined&&m.reqid===i)).dir;};
 ok((await ls('')).some(x=>x.n==='sdcard'),'the root offers sdcard'); const D='/sdcard/bmote-prueba'; ok((await ls('/sdcard')).some(x=>x.n==='Download'),'the real shared storage');
 s({action:'mkdir',path:D}); const data=crypto.randomBytes(200000); s({action:'upload',reqid:77,path:D,name:'a.bin',size:data.length}); await until(r,m=>m.action==='uploadstart');
 for(let i=0;i<data.length;i+=16000){r.send(Buffer.concat([Buffer.from([0]),data.subarray(i,i+16000)]));await until(r,m=>m.action==='uploadack');}
 s({action:'uploaddone',reqid:77}); await until(r,m=>m.action==='uploaddone'); ok((await ls(D)).find(x=>x.n==='a.bin')?.s===200000,'uploaded 200000 bytes');
 s({action:'uploadhash',path:D,name:'a.bin',reqid:5}); ok((await until(r,m=>m.action==='uploadhash')).hash===crypto.createHash('sha384').update(data).digest('hex'),'same hash');
 s({action:'rename',path:D,oldname:'a.bin',newname:'b.bin'}); s({action:'zip',path:D,files:['b.bin'],output:'z.zip'}); await until(r,m=>m.action==='refresh');
 const n=(await ls(D)).map(x=>x.n).sort().join(); ok(n==='b.bin,z.zip','renamed and zipped: '+n);
 const t=await tunnel(10,JSON.stringify({type:'options',file:D+'/b.bin'})); await new Promise(x=>setTimeout(x,2500)); const got=Buffer.concat(t.q.filter(x=>x[1]).map(x=>x[0])); ok(got.equals(data),'downloaded by protocol 10, the same: '+got.length);
 s({action:'rm',path:'/sdcard',delfiles:['bmote-prueba'],rec:true}); await new Promise(x=>setTimeout(x,500)); ok(!(await ls('/sdcard')).some(x=>x.n==='bmote-prueba'),'deleted');
 console.log(bad?`${bad} BAD`:'ALL GOOD');process.exit(bad?1:0);}
