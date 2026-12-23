<img src="docs/icon/icon.png" width="96" alt="">

# Agent for MeshCentral (Android)

[English](#english) · [Español](#español)

## English

See and control an Android phone or tablet from **your own [MeshCentral](https://meshcentral.com) server**, any server.
It comes with no MeshCentral server and is not affiliated with the MeshCentral project.

- **Screen and control:** taps, swipes, keyboard (any character), rotation; it wakes the screen, and a locked device can
  be unlocked by typing its PIN.
- **Files**, **terminal**, **console**, **clipboard**, **messages**, **notifications**, run commands, lock, Wake-on-LAN
  for other devices, battery, network and hardware details.
- **Unattended:** what it needs is allowed once, in one screen. It starts with the device and reconnects by itself.
- **Consent:** the server, or the device itself, can demand a question before each session. A notice shows while the
  screen is being watched.
- No usage analytics, no advertising, no Google services. Technical error reports, [without your data](docs/PRIVACY.md#error-reports), can be turned off in Settings.

Needs Android 7 or later. From Android 11 the screen is seen without a system dialog once the accessibility service is
on; before that, Android asks at each session unless you run, once, with a cable:

```sh
adb shell appops set io.github.nebur692.meshagent PROJECT_MEDIA allow
```

**Pairing:** in MeshCentral, add an Android device to a group and scan its QR code, or open its `mc://` link.

**Build:** JDK 17 or later, Android SDK 37 and NDK 28.2: `./gradlew assembleDebug`. What MeshCentral does natively and how
it is covered: [docs/NATIVE.md](docs/NATIVE.md). Bench: [tests/bench](tests/bench). [Privacy policy](docs/PRIVACY.md).

**Credits.** Based on [MeshCentralAndroidAgent](https://github.com/Ylianst/MeshCentralAndroidAgent), by Ylian
Saint-Hilaire and contributors, and on the remote input work of
[hcaldicott](https://github.com/hcaldicott/MeshCentralAndroidAgent). Modified. Apache License 2.0 ([LICENSE](LICENSE)).

## Español

Ve y maneja un móvil o una tableta Android desde **tu propio servidor [MeshCentral](https://meshcentral.com)**, sea cual
sea. No tiene servidor propio ni está afiliada al proyecto MeshCentral.

- **Pantalla y control:** toques, deslizamientos, teclado (cualquier carácter) y giro; enciende la pantalla, y un aparato
  bloqueado se puede desbloquear escribiendo su PIN.
- **Archivos**, **terminal**, **consola**, **portapapeles**, **mensajes**, **notificaciones**, ejecutar órdenes,
  bloquear, encender otros equipos por red, y detalles de batería, red y hardware.
- **Desatendida:** lo que necesita se permite una vez, en una sola pantalla. Arranca con el aparato y se reconecta sola.
- **Consentimiento:** el servidor, o el propio aparato, puede exigir una pregunta antes de cada sesión. Un aviso se
  enseña mientras se mira la pantalla.
- Sin analítica, sin publicidad y sin servicios de Google.

Necesita Android 7 o posterior. Desde Android 11 la pantalla se ve sin aviso del sistema en cuanto se activa el servicio
de accesibilidad; antes, Android pregunta en cada sesión, salvo que ejecutes una vez, con un cable, la orden de arriba.

**Emparejar:** en MeshCentral, añade un dispositivo Android a un grupo y escanea su código QR, o abre su enlace `mc://`.

**Compilar:** JDK 17 o posterior, SDK 37 de Android y NDK 28.2: `./gradlew assembleDebug`. Qué hace MeshCentral de forma
nativa y cómo se cubre: [docs/NATIVE.md](docs/NATIVE.md). Banco: [tests/bench](tests/bench).
[Política de privacidad](docs/PRIVACY.md).

**Créditos.** Basada en [MeshCentralAndroidAgent](https://github.com/Ylianst/MeshCentralAndroidAgent), de Ylian
Saint-Hilaire y colaboradores, y en el trabajo de control remoto de
[hcaldicott](https://github.com/hcaldicott/MeshCentralAndroidAgent). Modificada. Licencia Apache 2.0 ([LICENSE](LICENSE)).
