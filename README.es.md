<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_foreground.png" width="128" alt="scrcpy Android" />
</p>

<h1 align="center">scrcpy Android</h1>

<p align="center">
  Controla y espeja un dispositivo Android (<strong>Emisor</strong>) desde otro Android (<strong>Host</strong>) por cable USB - sin PC, sin root y sin Wi-Fi.
</p>

<p align="center">
  <a href="README.md">English</a> · <strong>Español</strong>
</p>

---

## Características

- **Espejo H.264 por USB OTG**: baja latencia directa por cable, usando `scrcpy-server` embebido.
- **Control táctil y barra rápida**: multitouch completo y menú flotante (**≡**) con Atrás, Inicio, Apps, Girar, volumen, Power, Notificaciones y envío de texto.
- **Reenvío de mando (Gamepad)**: conecta un mando Bluetooth o USB al **Host** y se reenvía al **Emisor** como gamepad virtual (UHID), con detección y calibración guiada.
- **Tema e idioma**: modo Claro / Oscuro / Sistema e interfaz en **Español** e **Inglés**.

## Requisitos

- **Host**: dispositivo Android 8.0+ (API 26) con soporte **USB Host / OTG**.
- **Emisor**: dispositivo Android con **Depuración USB** activada en *Opciones de desarrollador*.
- **Cable de datos USB C a C** (o adaptador OTG).

## Como usar

1. Activa **Depuración USB** en el Emisor.
2. Conecta ambos dispositivos por cable y abre **scrcpy Android** en el Host.
3. Acepta el permiso USB en el Host y el aviso *"¿Permitir depuración USB?"* en el Emisor.
4. Pulsa **Iniciar espejo**. Para salir, abre el botón **≡ → Salir**.

Desde el icono de **Ajustes (⚙)** puedes configurar resolución, bitrate (`4 / 8 / 16 Mbps`), mantener pantalla encendida, calibrar mandos, tema e idioma.

## Compilación

```bash
./gradlew assembleDebug
# o versión release (sin permiso INTERNET de diagnóstico)
./gradlew assembleRelease
```

Tests y lint:

```bash
./gradlew test lint
```

## Licencias y créditos

- Basado en [scrcpy](https://github.com/Genymobile/scrcpy) (`SCRCPY-LICENSE`, Apache 2.0).
- Protocolo ADB inspirado en [AdbLib](https://github.com/cgutman/AdbLib) (`ADBLIB-LICENSE`, BSD-3-Clause).
