// Opens a MeshCentral desktop session to the Android node as the web page does, counts the frames that arrive and,
// with TAP=x,y (device pixels), sends a left click there. Abre una sesión de escritorio como la web, cuenta los
// fotogramas y, con TAP=x,y, manda un clic izquierdo ahí.
import WebSocket from 'ws';
import crypto from 'crypto';
process.env.NODE_TLS_REJECT_UNAUTHORIZED = '0';
const H = process.env.SRV || 'mcapoco-srv';
const b = (s) => Buffer.from(s).toString('base64');
const ctl = new WebSocket(`wss://${H}/control.ashx`, { headers: { 'x-meshauth': b('admin') + ',' + b('Admin-Pass-1234') }, rejectUnauthorized: false });
const log = (...a) => console.log(new Date().toISOString().slice(11, 23), ...a);
let cookie, node, tries = 0;
ctl.on('message', (d) => {
  const m = JSON.parse(d);
  if (m.action === 'serverinfo') ctl.send(JSON.stringify({ action: 'authcookie' }));
  else if (m.action === 'authcookie') { cookie = m; ctl.send(JSON.stringify({ action: 'nodes' })); }
  else if (m.action === 'nodes') {
    for (const g in m.nodes) for (const n of m.nodes[g]) if (n.agent && (!process.env.DEV || n.name.includes(process.env.DEV)) && n.agent.id === 14 && (n.conn & 1)) { node = n; node.meshid = g; }
    if (!node) { if (++tries > 30) { log("NO ANDROID NODE"); process.exit(2); } setTimeout(() => ctl.send(JSON.stringify({ action: "nodes" })), 1000); return; }
    log('android node', node.name, node._id, 'conn', node.conn);
    if (process.env.CONSENT) { ctl.send(JSON.stringify({ action: 'editmesh', meshid: node.meshid, consent: Number(process.env.CONSENT) })); setTimeout(desktop, 1500); } else desktop();
  }
});
function desktop() {
  const id = crypto.randomBytes(8).toString('hex');
  ctl.send(JSON.stringify({ action: 'msg', type: 'tunnel', nodeid: node._id, usage: 2,
    value: `*/meshrelay.ashx?p=2&nodeid=${node._id}&id=${id}&rauth=${cookie.rcookie}` }));
  const r = new WebSocket(`wss://${H}/meshrelay.ashx?browser=1&p=2&nodeid=${node._id}&id=${id}&auth=${cookie.cookie}`, { rejectUnauthorized: false });
  let frames = 0, bytes = 0, w = 0, h = 0, started = false, tapped = false;
  r.on("message", async (d, isBin) => {
    if (!isBin) { const t = d.toString(); log('relay text', t.slice(0, 120)); if ((t === 'c' || t === 'cr') && !started) { started = true; r.send('2'); } return; }
    if (d.length < 4) return;
    const cmd = d.readUInt16BE(0);
    if (cmd === 7 && d.length >= 8) { w = d.readUInt16BE(4); h = d.readUInt16BE(6); log('screen', w, 'x', h); }
    else if (cmd === 3 || (cmd === 27 && d.length > 8 && d.readUInt16BE(8) === 3)) { frames++; globalThis.t0 ??= Date.now(); globalThis.t1 = Date.now(); const k = Math.floor(Date.now() / 40); if (k !== globalThis.k0) { globalThis.k0 = k; globalThis.shots = (globalThis.shots || 0) + 1; } bytes += d.length; }
    else log('cmd', cmd, 'len', d.length, cmd === 65 ? d.subarray(4).toString() : '');
    if (process.env.TAP && frames >= 1 && !tapped) {
      tapped = true;
      await new Promise((z) => setTimeout(z, Number(process.env.TAPAFTER || 0) * 1000));
      const [x, y] = process.env.TAP.split(',').map(Number);
      const ev = (btn) => { const p = Buffer.alloc(10); p.writeUInt16BE(2, 0); p.writeUInt16BE(10, 2); p[4] = 0; p[5] = btn; p.writeUInt16BE(x, 6); p.writeUInt16BE(y, 8); return p; };
      log('tap', x, y); r.send(ev(2)); setTimeout(() => r.send(ev(4)), 120);
      if (process.env.TYPE) setTimeout(async () => { for (const c of process.env.TYPE.split('')) for (const up of [0, 1]) { const p = Buffer.alloc(7); p.writeUInt16BE(85, 0); p.writeUInt16BE(7, 2); p[4] = up; p.writeUInt16BE(c.charCodeAt(0), 5); r.send(p); await new Promise((z) => setTimeout(z, Number(process.env.GAP || 60))); }
        for (const k of (process.env.KEYS || "").split(",").filter(Boolean)) { r.send(Buffer.from([0, 1, 0, 6, k.endsWith("+") ? 0 : 1, parseInt(k)])); await new Promise((z) => setTimeout(z, 80)); }
        if (process.env.BUTTON) for (const b of [1, 2]) { const p = Buffer.alloc(10); p.writeUInt16BE(2, 0); p.writeUInt16BE(10, 2); p[5] = Number(process.env.BUTTON) * b; r.send(p); await new Promise((z) => setTimeout(z, 100)); } }, 2500);
    }
  });
  r.on('close', () => { log('relay closed'); });
  setTimeout(() => { log('bursts', globalThis.shots, 'in ms', globalThis.t1 - globalThis.t0, 'frames', frames, 'bytes', bytes, 'screen', w, h, 'tapped', tapped); process.exit(frames > 0 ? 0 : 1); }, Number(process.env.SECS || 25) * 1000);
}
