<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_foreground.png" width="128" alt="scrcpy Android" />
</p>

<h1 align="center">scrcpy Android</h1>

<p align="center">
  Mirror and control an Android device (<strong>Sender</strong>) from another Android device (<strong>Host</strong>) over <strong>USB OTG</strong> or <strong>Wi-Fi</strong> - no PC and no root.
</p>

<p align="center">
  <strong>English</strong> · <a href="README.es.md">Español</a>
</p>

---

## Features

- **H.264 mirroring over USB OTG or Wi-Fi**: low-latency direct wired or wireless connection using an embedded scrcpy-server.
- **Wi-Fi pairing & connection**: Android 11+ Wireless debugging pairing with 6-digit code on Android 12+ Hosts, mDNS discovery, **Quick reconnect** keeping port `5555` active until reboot, **Switch to Wi-Fi** handoff from the USB home screen, and manual IP fallback.
- **Touch control & quick toolbar**: full multitouch and a floating menu (**≡**) with Back, Home, Apps, Rotate, Volume, Power, Notifications, and Send text.
- **Gamepad forwarding**: connect a Bluetooth or USB gamepad to the **Host** and forward it to the **Sender** as a virtual gamepad (UHID), with automatic detection and guided calibration.
- **Theme & language**: Light / Dark / System theme and English / Spanish interface.

## Requirements

- **Host**: Android 8.0+ (API 26) device with **USB Host / OTG** support (plus Android 12+ for Wireless debugging pairing).
- **Sender**: Android device with **USB debugging** enabled (and Android 11+ for wireless debugging).
- USB C to C data cable (or an OTG adapter) if connecting via USB.

## Quick Start
1. Connect via **USB OTG** (enable **USB debugging**, connect cable, accept prompts) or **Wi-Fi** (pair via wireless debugging or use quick reconnect / saved senders / manual IP).
2. Open **scrcpy Android** on the **Host**, select connection mode (`USB` or `Wi-Fi`), and tap **Start mirroring**. To exit, open **≡**, Exit.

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
