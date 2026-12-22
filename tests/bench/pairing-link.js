// Prints the Android pairing link (mc://host,agentCertHash,meshId) of every device group of a test server.
// Escribe el enlace de emparejamiento de Android de cada grupo de un servidor de pruebas.
const c = require('crypto'), f = require('fs');
const d = '/opt/meshcentral/meshcentral-data/';
const cert = new c.X509Certificate(f.readFileSync(d + 'agentserver-cert-public.crt'));
const der = cert.publicKey.export({ type: 'spki', format: 'der' }).subarray(24);
const hash = c.createHash('sha384').update(der).digest('base64').replace(/\//g, '$').replace(/\+/g, '@');
for (const l of f.readFileSync(d + 'meshcentral.db', 'utf8').split('\n')) {
  if (!l.includes('"type":"mesh"')) continue;
  const m = JSON.parse(l);
  if (m.deleted) continue;
  console.log(m.name + '\t' + m.mtype + '\tmc://' + process.argv[2] + ',' + hash + ',' + m._id.split('/')[2]);
}
