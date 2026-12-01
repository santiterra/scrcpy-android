<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_foreground.png" width="128" alt="scrcpy Android" />
</p>

<h1 align="center">scrcpy Android</h1>

<p align="center">
  Controla y espeja un dispositivo Android (<strong>Emisor</strong>) desde otro Android (<strong>Host</strong>) por <strong>USB OTG</strong> o <strong>Wi-Fi</strong> - sin PC y sin root.
</p>

<p align="center">
  <a href="README.md">English</a> · <strong>Español</strong>
</p>

---

## Características

- **Espejo H.264 por USB OTG o Wi-Fi**: baja latencia directa por cable o red inalámbrica, usando `scrcpy-server` embebido.
- **Emparejamiento y conexión Wi-Fi**: depuración inalámbrica en Android 11+ con código de 6 dígitos en Host Android 12+, descubrimiento mDNS, **Reconexión rápida** manteniendo el puerto `5555` activo hasta reiniciar, **Pasar a Wi-Fi** desde la pantalla de inicio USB y respaldo por IP manual.
- **Control táctil y barra rápida**: multitouch completo y menú flotante (**≡**) con Atrás, Inicio, Apps, Girar, volumen, Power, Notificaciones y envío de texto.
- **Reenvío de mando (Gamepad)**: conecta un mando Bluetooth o USB al **Host** y se reenvía al **Emisor** como gamepad virtual (UHID), con detección y calibración guiada.
- **Tema e idioma**: modo Claro / Oscuro / Sistema e interfaz en **Español** e **Inglés**.

## Requisitos

- **Host**: dispositivo Android 8.0+ (API 26) con soporte **USB Host / OTG** (y Android 12+ para emparejamiento inalámbrico).
- **Emisor**: dispositivo Android con **Depuración USB** activada (y Android 11+ para Wi-Fi).
- Cable de datos USB C a C (o adaptador OTG) si se usa conexión por cable.

## Como usar

1. Conecta por **USB OTG** (activa depuración USB, conecta el cable y acepta avisos) o por **Wi-Fi** (emparejamiento inalámbrico, reconexión rápida o IP manual).
2. Abre **scrcpy Android** en el Host, selecciona el modo (`USB` o `Wi-Fi`) y pulsa **Iniciar espejo**. Para salir, abre el botón **≡ → Salir**.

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
