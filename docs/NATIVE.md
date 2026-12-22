# What MeshCentral does natively, and how the Android agent covers it

Reverse-engineered from MeshCentral 1.3.2: the official agent core (`agents/meshcore.js`), what the server accepts from
an agent (`meshagent.js`), what the web asks for (`meshuser.js`) and what it shows (`views/default.handlebars`).

**Key finding.** The web decides almost everything from the capability bits the agent declares in `coreinfo.caps`
(1 desktop, 2 terminal, 4 files, 8 console), not from the agent being Android (agent id 14). An Android agent that
declares a capability and speaks its protocol gets the tab, with no server change. What the web does hide for id 14:
the desktop toolbar buttons (type text, clipboard, Ctrl+Alt+Del), the advanced file buttons, and in the device actions
only *Flash* and *Vibrate* are offered. Mouse and keyboard input are still sent (the *Input* box is ticked by default).

| Native feature | Server → agent | Android | State |
|---|---|---|---|
| Desktop: view | tunnel protocol 2 | accessibility screenshots or `MediaProjection` (see below) | done |
| Desktop: mouse, keys, text | binary 2, 1, 85 | `AccessibilityService`: gestures; text and shortcuts through its keyboard connection (Android 13+) or the focused field. Escape and right button: Back. Windows key and middle button: Home | done |
| Files: list, delete, upload, download | protocol 5 `ls`, `rm`, `upload*`; protocol 10 | real storage (`MANAGE_EXTERNAL_STORAGE`, once) | done |
| Files: new folder/file, rename, copy, move, zip, unzip, find, hash | protocol 5 | `java.io.File`, `java.util.zip` | done |
| Terminal | protocol 1 (+ `termsize`) | `/system/bin/sh` on a pseudo-terminal (JNI `forkpty`), with the app's rights | done |
| Console | `msg/console` | agent commands | done |
| Message box | `msg/messagebox` | dialog | done |
| Notification (toast) | `toast` | notification | done |
| Open URL | `openUrl` (reply `success`) | browser intent | done |
| Clipboard | `msg/getclip`, `msg/setclip` | `ClipboardManager`; to read, the accessibility service takes the focus for an instant | done |
| CPU and memory | `msg/cpuinfo` | memory and battery temperature; Android hides the CPU load | done |
| Hardware details | `sysinfo` | `Build`, storage, battery, network | done |
| Battery, network | agent `battery`, `netinfo` | `BatteryManager`, interfaces | done |
| Wake-on-LAN for other devices | `wakeonlan` | UDP magic packet | done, not tried on a real network |
| Power actions | `poweraction` | sleep → lock screen (`GLOBAL_ACTION_LOCK_SCREEN`, Android 9+); no power off or restart | done |
| Run commands | `runcommands` type 3 | `sh`, 10 minutes at most | done |
| Processes | `msg/ps`, `pskill` | Android only shows the app's own processes | not possible |
| Services, registry, user sessions, Windows updates, Intel AMT | — | — | not on Android |
| Location | agent `iplocation` | GPS/network location | to do |
| User rights (view only, no files, no terminal, no desktop) | tunnel `rights` | checked by the agent as well as the server | done |
| User consent | tunnel `consent` | own question on the device (30 s, no answer = no; the remote side cannot answer it) and notice; the device can also demand it in Settings | done |
| Unattended | — | guided setup once; start on boot, reconnects by itself, deep sleep, the session wakes the screen, the PIN can be typed remotely | done |
| Flash, vibrate | console `flash`, `vibrate` | camera torch, vibrator | done |
| Two-factor approval, push wake-up | Firebase | needs the server and the app to share one Firebase project | not included |
| Agent update | `agentupdate` | Google Play | not needed |

## Seeing the screen without the system dialog

Checked in the Android 14 to 17 sources and tried on Android 17:

1. **Accessibility screenshots** (`takeScreenshot`, Android 11+): nothing to accept per session, only the service turned
   on once. Android refuses more than one every 333 ms, so about 3 frames a second. Protected windows come out blank.
2. **`PROJECT_MEDIA` allowed** (`adb shell appops set <package> PROJECT_MEDIA allow`, once per install): full speed and no
   dialog; the app steps aside once Android answers. The only way without a dialog on Android 10 and earlier.
3. Otherwise, the system dialog.

When the server asks for consent the agent asks with its own question first, whichever way is used.

---

# Qué hace MeshCentral de forma nativa y cómo lo cubre el agente Android

Sacado por ingeniería inversa de MeshCentral 1.3.2: el núcleo del agente oficial (`agents/meshcore.js`), lo que el
servidor acepta de un agente (`meshagent.js`), lo que pide la web (`meshuser.js`) y lo que enseña
(`views/default.handlebars`).

**Lo importante.** La web decide casi todo por las capacidades que declara el agente en `coreinfo.caps` (1 escritorio,
2 terminal, 4 ficheros, 8 consola), no por ser Android (agente 14). Un agente Android que declare una capacidad y hable
su protocolo tiene la pestaña sin cambiar nada del servidor. Lo que la web sí oculta para el 14: los botones de la barra
del escritorio (escribir texto, portapapeles, Ctrl+Alt+Supr), los botones avanzados de ficheros y, en las acciones del
equipo, solo ofrece *Linterna* y *Vibrar*. El ratón y el teclado se mandan igual (la casilla *Input* viene marcada).

La tabla de arriba vale para las dos lenguas: «done» = hecho, «partial» = a medias, «to do» = por hacer, «not possible»
= Android no lo permite, «not on Android» = no existe en Android.

## Ver la pantalla sin el aviso del sistema

Comprobado en el código de Android 14 a 17 y probado en Android 17:

1. **Capturas por accesibilidad** (`takeScreenshot`, Android 11+): nada que aceptar en cada sesión, solo el servicio
   activado una vez. Android rechaza más de una cada 333 ms: unos 3 fotogramas por segundo. Las ventanas protegidas
   salen en blanco.
2. **`PROJECT_MEDIA` permitido** (`adb shell appops set <paquete> PROJECT_MEDIA allow`, una vez por instalación): a toda
   velocidad y sin aviso; la app se aparta en cuanto Android contesta. La única vía sin aviso en Android 10 y anteriores.
3. Si no, el aviso del sistema.

Si el servidor pide consentimiento, el agente pregunta antes con su propia pregunta, sea cual sea la vía.

## Tried on / Probado en

Android 17 (emulator), Android 14 (POCO X5 5G, HyperOS) and Android 10 (Lenovo Tab M10): pairing, setup, desktop with
rotation, typing with accents and emoji, shortcuts, files, terminal, actions and consent. Restart and remote PIN only on
the emulator; deep sleep on the Lenovo.
