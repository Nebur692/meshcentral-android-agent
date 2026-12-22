#!/usr/bin/env bash
# A throwaway MeshCentral on port 18443, with a device group; prints its pairing link for <host:port>.
# Un MeshCentral desechable en el puerto 18443, con un grupo; escribe su enlace de emparejado para <host:puerto>.
#   server.sh <host:port>   ·   docker rm -fv mesh-bench
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
CONFIG='{"settings":{"cert":"mesh.test","port":443,"redirPort":0,"mpsPort":0,"selfUpdate":false,"maxInvalidLogin":false,"agentDownloads":{"enabled":false}},"domains":{"":{"title":"Bench","newAccounts":false}}}'
docker run -d --name mesh-bench --label "prueba=${PRUEBA:-meshagent-bench}" -p 18443:443 -e CONFIG="$CONFIG" --entrypoint sh ghcr.io/ylianst/meshcentral:latest -c '
  D=/opt/meshcentral/meshcentral-data; M="node /opt/meshcentral/meshcentral/meshcentral --configfile $D/config.json"; cd /opt/meshcentral
  mkdir -p $D; printf "%s" "$CONFIG" > $D/config.json
  $M --createaccount admin --pass Admin-Pass-1234 --name Admin && $M --adminaccount admin && $M --createaccount user --pass User-Pass-1234 --name User && exec $M' >/dev/null
for _ in $(seq 90); do curl -skf -o /dev/null https://localhost:18443/ && break; sleep 2; done
docker exec -i mesh-bench node - <<'JS'
const W = require('/opt/meshcentral/meshcentral/node_modules/ws'), b = (s) => Buffer.from(s).toString('base64');
const ws = new W('wss://localhost/control.ashx', { rejectUnauthorized: false, headers: { 'x-meshauth': b('admin') + ',' + b('Admin-Pass-1234') } });
setTimeout(() => { console.error('no group'); process.exit(1); }, 20000);
ws.on('open', () => setTimeout(() => ws.send(JSON.stringify({ action: 'createmesh', meshname: 'Bench', meshtype: 2, responseid: 'x' })), 500));
ws.on('message', (m) => { if (JSON.parse(m).action === 'createmesh') setTimeout(() => process.exit(0), 1500); });
JS
docker exec -i mesh-bench node - "$1" < "$HERE/pairing-link.js" | head -1 | cut -f3
