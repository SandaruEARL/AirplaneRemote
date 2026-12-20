# AirplaneRemote

[![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Android](https://img.shields.io/badge/Android-3DDC84?logo=android&logoColor=white)](https://developer.android.com/)
[![Material 3](https://img.shields.io/badge/Material%203-6750A4?logo=materialdesign&logoColor=white)](https://m3.material.io/)

AirplaneRemote is a free Android app that lets your computer switch the radios of your phone (airplane mode, mobile data, Wi-Fi, Bluetooth, hotspot) and rotate the mobile connection with one command. Use it only on a phone you own.

New user?

Install the app, then follow [Setup](#setup).

## Function

- Switch airplane mode, mobile data, Wi-Fi, Bluetooth and hotspot from your computer.
- One-command rotate: airplane ON, hold, airplane OFF, wait for mobile data, hotspot ON. Data-only rotate also available.
- Works from anywhere through an outbound relay ([ntfy.sh](https://ntfy.sh/)). No port forwarding.
- Works on your local network through a small HTTP server on the phone.
- Root backend when available, otherwise an accessibility service that taps Quick Settings tiles.
- Unlocks the phone before a command with a saved PIN, password or pattern.
- One-tap pairing. No key to copy.
- Live status and activity log on the phone.

## Download

Android

Releases: coming soon

Or [build from source](#setup)

Desktop client (Windows and Linux)

[Download from Releases](https://github.com/SandaruEARL/remote_airplane_python_client/releases): Windows `.exe`, Linux `.deb`, `.rpm` and AppImage

Repo: [SandaruEARL/remote_airplane_python_client](https://github.com/SandaruEARL/remote_airplane_python_client)

## Setup

### Requirements

- Android Studio (latest stable)
- JDK 17 (the bundled JBR works)
- Android 8.0+ phone (API 26+)
- Optional: root

### 1. Clone and build

```
git clone https://github.com/SandaruEARL/AirplaneRemote.git
cd AirplaneRemote
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Windows: use `gradlew.bat`. Or open the folder in Android Studio and press Run.

### 2. Set up the phone (once)

1. Open the app and allow notifications and phone state.
2. Setup tab: turn on the Accessibility service (not needed with root).
3. Optional: save your PIN, password or pattern so the app can unlock the phone.
4. Set the port (default `8765`) and tap **Start server**.

### 3. Desktop client

Get the client from [remote_airplane_python_client](https://github.com/SandaruEARL/remote_airplane_python_client). Download a build from [Releases](https://github.com/SandaruEARL/remote_airplane_python_client/releases), or run it from source:

```
git clone https://github.com/SandaruEARL/remote_airplane_python_client.git
cd remote_airplane_python_client
python3 main.py
```

Install as an app:

- Linux: `./install.sh` (needs `python3-tk`)
- Windows: run `install_windows.bat`

On first start the client asks which interface to use (tkinter or PySide6) and then waits for pairing. It finds the phone on your network, or reaches it through the relay.

### 4. Pair your computer

Tap **Pair a computer** on the phone, then press **Pair** in the client within 120 seconds.

## Security

- **Token.** Random 20 bytes, required on every request, compared in constant time.
- **Pairing window.** `/pair` answers only for 120 seconds, once.
- **Encrypted unlock secret.** AES-GCM, key held in the Android Keystore.
- **Relay.** Messages pass through ntfy.sh on a topic built from your token. Keep the token private. Messages older than 120 seconds are ignored.
- **Local HTTP is not encrypted.** Use a network you trust, or the relay.
- **Accessibility.** Can read and tap the screen. Used only for Quick Settings tiles and the screen lock.
- **Safe repeats.** The real radio state is checked before every tap. One rotate job at a time.

## API

Send the token in the `X-Token` header or as `?t=`.

| Method | Path | Auth |
|---|---|---|
| GET | `/ping` | Token |
| GET | `/state` | Token |
| GET | `/set?what=&on=` | Token |
| GET | `/rotate?delay=&mode=` | Token |
| GET | `/job` | Token |
| GET | `/ip` | Token |
| GET | `/dump` | Token |
| GET | `/pair` | Pairing window |

`what`: `airplane`, `data`, `hotspot`, `wifi`, `bluetooth`. `delay`: 1 to 120 seconds. `mode=data`: data-only rotate.

## Other

### Release (CI)

Push a tag like `v1.0.4` and the **Release APK** workflow builds, signs and publishes the APK. Secrets needed: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.

### Troubleshooting

| Symptom | Fix |
|---|---|
| Accessibility is off warning | Setup tab, turn the service on |
| Phone is locked, no unlock method saved | Save a PIN, password or pattern |
| Tile not found | Tile labels differ per phone. Call `/dump` |
| Stuck in airplane mode | Turn it off by hand |
| State stays Waiting | Phone has no internet. It reconnects by itself |
| 401 unauthorized | Wrong token. Pair again |
| `/ip` returns null | No mobile internet |
| Cannot reach phone on LAN | Same Wi-Fi, right IP and port, server started |

## Interface

<img src="docs/screenshots/interface.png" alt="Interface" width="400">

## Author

Sandaru Lashan, [EarlixLabs](https://github.com/SandaruEARL)

## Grateful

- [ntfy.sh](https://ntfy.sh/)
- [Material Components for Android](https://github.com/material-components/material-components-android)
- [AndroidX](https://developer.android.com/jetpack/androidx)
