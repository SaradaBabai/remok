# Remok — Smart AI TV Remote, Live Screen Mirror & RAM Booster (No PC Needed)

A standalone Android app built with **Kotlin + Jetpack Compose (Material 3)** to control, monitor, and stream any **Android TV / Google TV** directly from your phone — **no PC or server required**.

## Latest Screenshots (v2.11)

| Remote Control & Live Power | Live TV Mirror & Controls | Touchpad & Now Playing |
| :---: | :---: | :---: |
| ![Remote Control](screenshots/01-remote.png) | ![Live TV Mirror](screenshots/02-live-mirror.png) | ![Now Playing and Modes](screenshots/02-touchpad-home.png) |

| Pro Remok AI (Tenglish + Gemini) | Apps Browser & Direct Cast | Live TV State & Settings |
| :---: | :---: | :---: |
| ![Remok AI Chat](screenshots/03-remok-ai.png) | ![Apps and Cast](screenshots/04-apps-cast.png) | ![Settings and ADB](screenshots/05-settings-wol-ota.png) |

---

## Key Features

### 1. Live TV Power Telemetry & Smart Controls
- **3-State Live Power Pill**: Instantly see whether your TV is **`● TV ON` (Awake)**, **`◐ STANDBY` (Screen OFF)**, or **`○ OFFLINE`**, combining Android TV Remote v2 (`remote_start`) and ADB (`dumpsys power` / `dumpsys display`).
- **Live Telemetry Bar**: Displays foreground app / playing media title, live volume readout (`🔊 Vol` / `🔇 Muted`), ADB readiness, and active Sleep Timer countdown.
- **Smart Adaptive Power Button**: Turns into **`Wake`** during TV Standby and triggers **Wake-on-LAN (`WOL`)** automatically when the TV is Offline.
- **Ergonomic Remote Deck**: Flanking **Volume** (with live level) & **Channel** rockers, **D-Pad**, **Keypad (`123`)**, **Magic Touchpad** (`Glide • Tap OK • 2x Back • Hold Menu`), **Media Transport**, **Color Keys**, and **Sleep Timer** (`15m / 30m / 45m / 60m` auto-off).

### 2. Zero-TV-Lag Live Screen Mirror (`remok-agent.dex`)
- **`TV Safe` Mode (Default — Zero TV Stutter)**: Uses low-priority (`nice -n 15`) pipelined `SurfaceControl.captureDisplay` + direct mobile `SurfaceView.lockHardwareCanvas()` rendering so **TV 4K playback stays 100% smooth for the audience** without CPU/RAM thrashing (`0%` `MediaCodec` overhead on TV).
- **`480p Safe` & Hardware H.264 Modes (`360p / 480p / 720p H.264`)**: Supports hardware AVC encoders (including `OMX.MTK.VIDEO.ENCODER.AVC` via Baseline/Level 3.1) as well as software/screenrecord fallbacks.
- **Interactive Controls Inside Live Mirror**:
  - **Direct Touch-to-Tap & Swipe** directly on the live TV video (`Tap ON/OFF`)
  - **Full-Screen Landscape Mode** (config-safe rotation + swipe Back to return to compact view)
  - **Inline Live Typing Bar (`⌨️ Type`)** with `KEYCODE_ENTER` search submission (avoids triggering Google Voice Assistant)
  - **Quick TV App Switcher (`📱 Apps`)**, **Live Resync (`↻`)**, Playback, Volume, Mute, HDMI, and Power controls
  - **Standby Screen Guard**: Displays a **`Turn ON TV`** prompt inside Live Mirror if the TV is currently in Standby.

### 3. Pro Remok AI (Offline Tenglish + Optional Gemini Brain)
- **Works 100% Offline (No API Key Required)**: Understands natural English & Tenglish commands (`"TV ON or Standby?"`, `"What's playing?"`, `"Boost TV RAM"`, `"Sleep TV in 30m"`, `"Night mode"`, `"Open YouTube and play..."`, `"Volume up 4 and mute"`).
- **Optional Gemini 2.5 Flash Integration**: Add an optional Gemini API key inside Settings (masked/hidden) to give Remok AI full live TV context (`Power`, `Current App`, `Now Playing`, `Free RAM`, `Installed Apps`) for multi-step natural language commands.
- **Voice Mic**: Tap the Mic button for hands-free Speech-to-Text control.

### 4. Direct Phone → TV ADB, RAM Booster & Tailscale
- **1-Tap TV RAM Booster (`⚡ Boost TV`)**: Force-stops unused background bloat apps directly from your phone (ideal for low-RAM TVs) while protecting TV launchers & VPN services.
- **Installed TV Apps & Pinning**: Search, launch, and pin any app installed on your TV to your Favorites grid.
- **Direct Media Cast**: Pick a local photo, video, or audio file on your phone and stream it straight to the TV over local HTTP.
- **Smart Tailscale Remote Access**: Auto-detects Tailscale (`100.64.0.0/10`) and saves your TV's Tailscale IP so everything (Remote, Live Mirror, RAM Booster, Apps) works over 5G from anywhere without a PC.
- **Fast In-App OTA Updates**: Checks GitHub Releases (`SaradaBabai/remok`) on launch, resume, and every ~21 seconds while open, popping up a 1-tap signed installer (`remok.apk`).

---

## Setup Guide (100% Phone → TV, No PC)

### 1. Install Remok
Download the latest signed **`remok.apk`** from [Releases](https://github.com/SaradaBabai/remok/releases), allow **Install unknown apps** if prompted, and open **Remok**.

### 2. Connect & Pair Your Android TV (One-Time)
1. Connect your phone and Android TV to the **same Wi-Fi network**.
2. Tap the **TV Connection Card** at the top of **Remok**.
3. Tap **Scan** (`_androidtvremote2._tcp`) or enter your TV's IP address (**TV Settings → Network → Wi-Fi**).
4. Enter the **6-character pairing PIN** shown on your TV screen.

### 3. Enable Live Mirror, Media Titles, Boost RAM & Apps (One-Time)
1. On your Android TV: **Settings → System → About → Android TV OS build** → press **OK** 7 times to unlock **Developer options**.
2. In **Developer options**, enable **USB / Network debugging**.
3. In **Remok → Settings**, tap **Connect TV ADB (No PC)** and accept **"Always allow from this computer"** on your TV screen.

### 4. Control From Anywhere via Tailscale (Optional)
1. Install **Tailscale** on both your TV and phone using the same account.
2. Connect **TV ADB** once on home Wi-Fi — Remok auto-detects and saves your TV's `100.x.x.x` Tailscale IP.
3. Turn on Tailscale on your phone while away on 5G to use Remote, Live Screen, TV Power status, and Boost TV anywhere.

---

## Building From Source

Requirements: **JDK 17+** and **Android SDK 35** (or Android Studio).

```bash
# Windows (Debug APK)
.\gradlew.bat assembleDebug

# Windows (Signed Release APK with keystore.properties)
.\gradlew.bat assembleRelease
```

Signing keys and `keystore.properties` are excluded via `.gitignore`.
