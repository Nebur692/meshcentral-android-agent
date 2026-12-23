# Privacy policy / Política de privacidad

[English](#english) · [Español](#español)

## English

Agent for MeshCentral lets whoever runs a MeshCentral server see and use this device. It connects to **the server
this device was paired with**. The developer never receives your screen, your files or anything else from your sessions, only the
[error reports](#error-reports), which you can turn off.

What it sends to that server, always encrypted (TLS):

- **By itself, while connected:** the device's name, model, Android version, storage, battery and network details.
- **During a session someone opens from the server:** the screen, the files they browse or fetch, the terminal's output
  and the clipboard when they ask for it. What they type or send arrives on this device.

Permissions, each allowed by the person holding the device:

- **Accessibility:** to show the screen to the server and to carry out the taps and typing that come from it, to draw its
  questions and messages, and to lock the screen. It is used for nothing else, and nothing is recorded on the device.
- **All files access:** for the server's Files tab.
- **Notifications, background activity and opening from the background:** to show that someone is connected, to stay
  connected, and to open the links the server sends.

A notice shows while the screen is being watched. "Ask before each session", in Settings, demands an answer every time.
On the device it keeps the pairing link, the settings and a key that identifies it, held by the Android Keystore; removing
the server, turning off accessibility or uninstalling ends the access. What the server keeps, session recordings included,
is up to whoever runs it. No usage analytics, advertising, location or Google services.

### Error reports

When something in the app fails, it sends the developer (Nebur692) a technical report, encrypted, only to find the fault and
fix it. This is **on from the start** and is turned off in Settings → **Send error reports**; what was waiting to be sent is then
deleted. It needs Android 8 or later.

- **It carries:** the error's code, the date, the kind of error and where in the app's code it happened, the app's version, the
  Android version, the device's model and a random identifier of this installation, which changes if the app is reinstalled.
- **Before the first one,** the device's security chip certifies that the app is the original one: that sends a certificate
  with technical details of the device and of the app, without its serial number or the phone's number.
- **It never carries** your screen, your files, your messages, what is typed, the server's address or the text of the error.
- **How long:** reports are deleted 30 days after the fault is fixed, and the IP address they arrive from, in the server’s log, after 90 days.
  They are not shared with anyone nor used for anything else.

### Deleting your data

What the device sent during its use is on the server it was paired with: ask whoever runs it to delete the
device and its recordings, or do it yourself in MeshCentral if the server is yours. On the
device, removing the server in the app deletes the pairing link; uninstalling the app deletes the settings and the key too.

The developer holds only the error reports, which do not say whose they are. To have yours deleted before the fault is fixed,
open an issue with the device's model and the date.

Questions: open an issue in the project's repository.

## Español

Agente para MeshCentral permite que quien administra un servidor MeshCentral vea y use este dispositivo. Se conecta **al
servidor con el que se emparejó**. El desarrollador nunca recibe tu pantalla, tus archivos ni nada de tus sesiones, solo los
[informes de errores](#informes-de-errores), que puedes desactivar.

Lo que manda a ese servidor, siempre cifrado (TLS):

- **Por sí sola, mientras está conectada:** el nombre del dispositivo, el modelo, la versión de Android y los detalles de
  almacenamiento, batería y red.
- **Durante una sesión que alguien abre desde el servidor:** la pantalla, los archivos que mira o se lleva, lo que
  escribe el terminal y el portapapeles cuando lo pide. Lo que esa persona teclea o envía llega a este dispositivo.

Permisos, cada uno concedido por quien tiene el dispositivo:

- **Accesibilidad:** para enseñar la pantalla al servidor y hacer los toques y la escritura que llegan de él, dibujar sus
  preguntas y mensajes, y bloquear la pantalla. No se usa para nada más, y no se graba nada en el dispositivo.
- **Acceso a todos los archivos:** para la pestaña de archivos del servidor.
- **Notificaciones, actividad en segundo plano y abrir desde segundo plano:** para enseñar que alguien está conectado,
  seguir conectada y abrir los enlaces que envía el servidor.

Un aviso se enseña mientras se mira la pantalla. «Preguntar antes de cada sesión», en Ajustes, exige una respuesta cada
vez. En el dispositivo guarda el enlace de emparejado, los ajustes y una clave que lo identifica, en el almacén de claves
de Android; quitar el servidor, desactivar la accesibilidad o desinstalar acaba con el acceso. Lo que guarde el servidor,
grabaciones de sesiones incluidas, depende de quien lo administra. Sin analítica de uso, publicidad, ubicación ni servicios
de Google.

### Informes de errores

Cuando algo falla en la app, esta envía al desarrollador (Nebur692) un informe técnico, cifrado, solo para encontrar el fallo y
arreglarlo. Viene **activado desde el principio** y se desactiva en Ajustes → **Enviar informes de errores**; lo que estuviera por
enviar se borra entonces. Necesita Android 8 o posterior.

- **Lleva:** el código del error, la fecha, la clase de error y en qué punto del código de la app ocurrió, la versión de la app, la
  de Android, el modelo del dispositivo y un identificador aleatorio de esta instalación, que cambia si se reinstala la app.
- **Antes del primero,** el chip de seguridad del dispositivo certifica que la app es la original: eso envía un certificado con
  datos técnicos del dispositivo y de la app, sin el número de serie ni el de teléfono.
- **Nunca lleva** tu pantalla, tus archivos, tus mensajes, lo que se teclea, la dirección del servidor ni el texto del error.
- **Cuánto tiempo:** los informes se borran 30 días después de arreglarse el fallo, y la dirección IP desde la que llegan, en el registro
  del servidor, a los 90 días. No se comparten con nadie ni se usan para nada más.

### Borrar tus datos

Lo que envió el dispositivo durante su uso está en el servidor con el que se emparejó: pide a quien lo
administra que borre el dispositivo y sus grabaciones, o hazlo tú en MeshCentral si el servidor es tuyo. En el
dispositivo, quitar el servidor en la app borra el enlace de emparejado; desinstalarla borra también los ajustes y la clave.

El desarrollador solo tiene los informes de errores, que no dicen de quién son. Para que se borren los tuyos antes de arreglarse el
fallo, abre una incidencia con el modelo del dispositivo y la fecha.

Preguntas: abre una incidencia en el repositorio del proyecto.
