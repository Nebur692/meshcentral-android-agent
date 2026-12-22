# Bench against a throwaway MeshCentral / Banco contra un MeshCentral desechable

Never against a real server: `files.mjs` writes to and deletes from the device, the others change the group's consent.
Nunca contra un servidor de verdad: `files.mjs` escribe y borra en el aparato y los demás cambian el consentimiento.

Node + `ws`. `SRV` is the server and `DEV` part of the device's name, with several connected.

- `server.sh <host:port>` starts a server with Docker and prints the link; `device.sh <apk>` runs everything on the connected
  device. The `devices` workflow does both on seven Android versions.
- `pairing-link.js <host:port>`: run with node inside the server's container; prints each group's `mc://` link.
- `desktop.mjs`: a desktop session of `SECS` seconds. `TAP=x,y` clicks there `TAPAFTER` seconds after the first image,
  `TYPE=text` then writes, `KEYS=17+,65+,65-,17-` presses and releases key codes, `BUTTON=8` (right) or `32` (middle)
  clicks, `CONSENT=8` makes the group ask.
- `files.mjs`: list, upload, hash, rename, zip, download and delete.
- `actions.mjs [actions|hold|lock|rights|consent|self]`: terminal, messages, clipboard, memory, commands, lock, a limited user,
  the consent question (`ANSWER=yes|no`, answered on the device), and `self` (`TAP` on *Allow*): the remote side cannot
  accept its own session. `hold` waits for the session to be ended on the device.

Do not run `uiautomator dump` during a session: it turns the accessibility services off while it runs.
No uses `uiautomator dump` durante una sesión: apaga los servicios de accesibilidad mientras corre.
