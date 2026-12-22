// Terminal, rights, consent, messages, clipboard, usage, commands and lock against the Android agent (Node + ws).
// Terminal, permisos, consentimiento, mensajes, portapapeles, uso, órdenes y bloqueo contra el agente Android.
import WebSocket from 'ws'; import crypto from 'crypto';
const H = process.env.SRV || 'mcapoco-srv', b = (s) => Buffer.from(s).toString('base64'), wait = (ms) => new Promise((r) => setTimeout(r, ms));
let bad = 0; const ok = (c, t) => { console.log((c ? 'OK   ' : 'BAD  ') + t); if (!c) bad++; };
async function login(user, pass) {
  const s = { got: [] };
  s.ws = new WebSocket(`wss://${H}/control.ashx`, { headers: { 'x-meshauth': b(user) + ',' + b(pass) }, rejectUnauthorized: false });
  s.ws.on('message', (d) => s.got.push(JSON.parse(d)));
  s.send = (o) => s.ws.send(JSON.stringify(o));
  s.until = async (f, ms = 8000) => { const end = Date.now() + ms; for (;;) { const i = s.got.findIndex(f); if (i >= 0) return s.got.splice(i, 1)[0]; if (Date.now() > end) return null; await wait(30); } };
  await s.until((m) => m.action === 'serverinfo'); s.send({ action: 'authcookie' }); s.ck = await s.until((m) => m.action === 'authcookie');
  for (let i = 0; i < 30 && !s.node; i++) {
    if (i) { if (i === 1) console.log("waiting for the device to connect"); await wait(1000); }
    s.send({ action: "nodes" }); const n = await s.until((m) => m.action === "nodes");
    for (const g in n?.nodes || {}) for (const x of n.nodes[g]) if ((!process.env.DEV || x.name.includes(process.env.DEV)) && x.agent?.id === 14 && (x.conn & 1)) s.node = { ...x, meshid: g };
  }
  return s;
}
async function tunnel(s, p, options) {
  const id = crypto.randomBytes(8).toString('hex'), t = { text: '', ctrl: [], closed: false, open: false };
  s.send({ action: 'msg', type: 'tunnel', nodeid: s.node._id, usage: p, value: `*/meshrelay.ashx?p=${p}&nodeid=${s.node._id}&id=${id}&rauth=${s.ck.rcookie}` });
  t.ws = new WebSocket(`wss://${H}/meshrelay.ashx?browser=1&p=${p}&nodeid=${s.node._id}&id=${id}&auth=${s.ck.cookie}`, { rejectUnauthorized: false });
  t.ws.on('close', () => { t.closed = true; }); t.ws.on('error', () => {});
  t.ws.on('message', (d, bin) => { const x = d.toString();
    if (!bin && (x === 'c' || x === 'cr')) { if (options) t.ws.send(JSON.stringify(options)); t.ws.send(String(p)); t.open = true; }
    else if (d.length === 1) return; // keepalive / latido
    else if (!bin && x.includes('102938')) t.ctrl.push(JSON.parse(x)); else t.text += x; });
  t.key = (x) => t.ws.send(Buffer.from(x));
  t.has = async (r, ms = 6000) => { const end = Date.now() + ms; while (Date.now() < end) { if (r.test(t.text)) return true; await wait(50); } return false; };
  for (let i = 0; i < 100 && !t.open && !t.closed; i++) await wait(50);
  return t;
}
const a = await login('admin', 'Admin-Pass-1234'), N = a.node?._id; if (!N) { console.log('no android'); process.exit(2); }
const what = process.argv[2] || 'actions';
if (what === 'actions') {
  ok((a.node.agent.caps & 15) === 15, 'the server sees desktop, terminal, files and console: ' + a.node.agent.caps);
  let t = await tunnel(a, 1, { type: 'options', cols: 91, rows: 33 });
  t.key('stty size; echo A$((6*7))B; tty\r'); ok(await t.has(/33 91|stty: not found/) && await t.has(/A42B/) && await t.has(/\/dev\/pts\//), 'terminal: size, commands and a real terminal');
  t.ws.send(JSON.stringify({ ctrlChannel: '102938', type: 'termsize', cols: 120, rows: 40 })); await wait(200); t.key('stty size\r'); ok(await t.has(/40 120|(stty: not found[\s\S]*){2}/), 'terminal: resized');
  for (const c of 'sleep 100\r') t.key(c); await wait(500); t.key('\x03'); await wait(200); t.key('echo after\r'); ok(await t.has(/\nafter/), 'terminal: Ctrl+C');
  t.ws.send(JSON.stringify({ ctrlChannel: 102938, type: 'rtt', time: 5 })); await wait(400); ok(t.ctrl.some((c) => c.type === 'rtt' && c.time === 5), 'control channel answers rtt');
  t.key('exit\r'); await wait(1200); ok(t.closed, 'terminal: exit closes the tunnel');
  a.send({ action: 'runcommands', nodeids: [N], type: 3, cmds: 'echo one\necho two >&2', runAsUser: 0, reply: true, responseid: 'r1' });
  const r = await a.until((m) => m.type === 'runcommands' || (m.action === 'runcommands' && m.responseid === 'r1' && m.result !== 'OK')); ok(/one[\s\S]*two/.test(JSON.stringify(r)), 'run commands: ' + JSON.stringify(r)?.slice(0, 120));
  const clip = 'ñandú ' + crypto.randomBytes(3).toString('hex');
  a.send({ action: 'msg', type: 'setclip', nodeid: N, data: clip }); ok((await a.until((m) => m.type === 'setclip'))?.success === true, 'clipboard set');
  a.send({ action: 'msg', type: 'getclip', nodeid: N, tag: 1 }); const g = await a.until((m) => m.type === 'getclip'); ok(g?.data === clip, 'clipboard read: ' + g?.data);
  a.send({ action: 'msg', type: 'cpuinfo', nodeid: N }); const u = await a.until((m) => m.type === 'cpuinfo'); ok(u?.memory?.percentConsumed > 1 && u.memory.percentConsumed < 100, 'memory: ' + Math.round(u?.memory?.percentConsumed) + ' %');
  a.send({ action: 'toast', nodeids: [N], title: 'Bench notice', msg: 'hello' });
  a.send({ action: 'msg', type: 'messagebox', nodeid: N, title: 'Bench box', msg: 'hello box' }); await wait(1500);
} else if (what === 'hold') { const t = await tunnel(a, 1); t.key('echo hi\r'); for (let i = 0; i < 400 && !t.closed; i++) await wait(50); ok(t.closed, 'the session was ended from the device');
} else if (what === 'lock') {
  a.send({ action: 'poweraction', nodeids: [N], actiontype: 4 }); await wait(1500);
} else if (what === 'rights') { // user may control, but neither files nor terminal / puede controlar, pero ni ficheros ni terminal
  a.send({ action: 'addmeshuser', meshid: a.node.meshid, meshname: 'x', usernames: ['user'], userids: ['user//user'], meshadmin: 8 + 512 + 1024 }); await wait(1500);
  const s = await login('user', 'User-Pass-1234'); ok(!!s.node, 'the limited user sees the device');
  for (const p of [1, 5]) { const t = await tunnel(s, p); if (t.open) t.ws.send(Buffer.from('{"action":"ls","path":"/sdcard","reqid":1}')); await wait(2000); ok(!/Download/.test(t.text) && (t.closed || !t.open), 'protocol ' + p + ' refused' + (t.open ? ' by the agent' : ' by the server')); t.ws.close(); }
  a.send({ action: 'removemeshuser', meshid: a.node.meshid, userid: 'user//user' }); await wait(500);
} else if (what === 'consent') { // ANSWER is given on the device / la respuesta se da en el aparato
  a.send({ action: 'editmesh', meshid: a.node.meshid, consent: 32 + 4 }); await wait(1500);
  const t = await tunnel(a, 5); t.ws.send(Buffer.from('{"action":"ls","path":"/sdcard","reqid":1}')); await wait(2500);
  ok(t.ctrl.some((c) => c.msgid === 1) && t.text === '', 'waits and shows nothing'); console.log('WAITING');
  if (process.env.ANSWER === 'yes') ok(await t.has(/Download/, 20000), 'accepted: what was asked meanwhile arrives'); else { for (let i = 0; i < 700 && !t.closed; i++) await wait(50); ok(t.closed && t.text === '', 'denied: closed with nothing sent'); }
  a.send({ action: 'editmesh', meshid: a.node.meshid, consent: 0 }); await wait(500);
} else if (what === 'self') { // whoever controls the screen cannot accept their own session (TAP=x,y of Allow) / quien controla no puede aceptarse a sí mismo
  a.send({ action: 'editmesh', meshid: a.node.meshid, consent: 32 }); await wait(1500);
  const d = await tunnel(a, 2); await wait(4000); const t = await tunnel(a, 5); t.ws.send(Buffer.from('{"action":"ls","path":"/sdcard","reqid":1}')); await wait(3000);
  const [x, y] = process.env.TAP.split(',').map(Number), click = (k) => { const p = Buffer.alloc(10); p.writeUInt16BE(2, 0); p.writeUInt16BE(10, 2); p[5] = k; p.writeUInt16BE(x, 6); p.writeUInt16BE(y, 8); d.ws.send(p); };
  ok(!d.closed, 'the desktop is open'); for (let i = 0; i < 3; i++) { click(2); await wait(120); click(4); await wait(700); }
  ok(t.text === '' && !t.closed, 'three remote clicks on Allow change nothing'); console.log('WAITING');
  ok(await t.has(/Download/, 15000), 'the person accepts on the device'); a.send({ action: 'editmesh', meshid: a.node.meshid, consent: 0 }); await wait(500);
}
console.log(bad ? bad + ' BAD' : 'ALL GOOD'); process.exit(bad ? 1 : 0);
