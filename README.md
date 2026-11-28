<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_foreground.png" width="128" alt="scrcpy Android" />
</p>

<h1 align="center">scrcpy Android</h1>

<p align="center">
  Mirror and control an Android device (<strong>Sender</strong>) from another Android device (<strong>Host</strong>) over a USB cable - no PC, no root, and no Wi-Fi.
</p>

<p align="center">
  <strong>English</strong> · <a href="README.es.md">Español</a>
</p>

---

## Features

- **H.264 mirroring over USB OTG**: low-latency direct wired connection using an embedded scrcpy-server.
- **Touch control & quick toolbar**: full multitouch and a floating menu (**≡**) with Back, Home, Apps, Rotate, Volume, Power, Notifications, and Send text.
- **Gamepad forwarding**: connect a Bluetooth or USB gamepad to the **Host** and forward it to the **Sender** as a virtual gamepad (UHID), with automatic detection and guided calibration.
- **Theme & language**: Light / Dark / System theme and English / Spanish interface.

## Requirements

- **Host**: Android 8.0+ (API 26) device with **USB Host / OTG** support.
- **Sender**: Android device with **USB debugging** enabled in *Developer options*.
- USB C to C data cable (or an OTG adapter).

## Quick Start
1. Enable **USB debugging** on the **Sender**.
2. Connect both devices with a USB cable and open **scrcpy Android** on the **Host**.
3. Accept the Android USB permission prompt on the **Host** and the *"Allow USB debugging?"* prompt on the **Sender**.
4. Tap **Start mirroring**. To exit, open **≡**, Exit.

From the **Settings (⚙)** icon you can configure resolution, bitrate (`4 / 8 / 16 Mbps`), keep Sender awake, gamepad calibration, theme, and language.

## Build

```bash
./gradlew assembleDebug
# or release build (without the debug INTERNET permission)
./gradlew assembleRelease
```

Tests and lint:

```bash
./gradlew test lint
```

## Licenses & Credits

- Based on [scrcpy](https://github.com/Genymobile/scrcpy) (`SCRCPY-LICENSE`, Apache 2.0).
- ADB protocol inspired by [AdbLib](https://github.com/cgutman/AdbLib) (`ADBLIB-LICENSE`, BSD-3-Clause).
