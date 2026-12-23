# Remok — Smart AI TV Remote & RAM Cleaner (No PC Needed)

A standalone Android app built with **Kotlin + Jetpack Compose (Material 3)** to control any **Android TV / Google TV** directly from your phone — **no PC or server required**.

## Screenshots

| Remote & D-Pad | Live Now Playing | Remok AI + Voice Mic |
| :---: | :---: | :---: |
| ![Remote Control](screenshots/01-remote.png) | ![Live Now Playing](screenshots/02-touchpad-home.png) | ![Remok AI Chat](screenshots/03-remok-ai.png) |

| Apps & Direct Cast | Tailscale & Wake-on-LAN |
| :---: | :---: |
| ![Apps and Cast](screenshots/04-apps-cast.png) | ![Tailscale and WoL](screenshots/05-settings-wol-ota.png) |

---

## Features

- **Remok Ergonomic Remote Control**: Sleek dark UI with **D-Pad**, **Keypad (`123`)**, **Continuous Magic Touchpad** (`Glide • Tap OK • 2x Back • Hold Menu`), **Quick More Keys**, flanking **Volume / Channel** rockers, thumb-zone **Back / Home / Menu** bar, **Media Transport**, and **Color Keys** (`Red`, `Green`, `Yellow`, `Blue`).
- **Live Home Now Playing**: Displays live currently playing video/song titles and app state right on the home screen card.
- **Live TV Screen Mirror (Phone Preview via ADB)**: Watch your Android TV screen live inside Remok (works over Wi-Fi and 5G Tailscale without extra TV apps, with built-in mini remote controls; DRM-protected apps like Netflix show a blank frame due to Android TV hardware DRM).
- **Demo Mode**: Preview and test the full remote UI and Remok AI before connecting a TV.
- **Custom Remok AI Chat + Voice Mic**: Speak with Android Speech-to-Text (`Mic`) or type multi-step natural-language TV tasks (and Telugu-English shorthand like `play`, `penchu`, `thagginchu`, `lo`, `chesi`):
  - `"Open YouTube and play Naatu Naatu"`
  - `"Open Crunchyroll and search Solo Leveling"`
  - `"List my installed TV apps"`
  - `"What's playing?"` / `"Clear background apps"` / `"Volume up 4 and mute"`
- **Wake-on-LAN (Deep Sleep Power ON)**: Auto-detects your TV's MAC address when ADB connects and wakes sleeping TVs over Wi-Fi with UDP magic packets.
- **Direct Phone → TV ADB (Zero PC Required)**:
  - **Now Playing Media Titles & App State** (`dumpsys media_session`)
  - **TV RAM Monitor & Background App Cleaner** (force-stop unused apps while protecting TV launchers & VPNs)
  - **Installed TV Apps Browser**: Search, open, and pin any app installed on your TV to your Favorites grid
  - **Direct Media Cast**: Pick a photo, video, or audio file on your phone and cast it straight to your TV over local HTTP
- **Smart Tailscale Auto-Switch (Optional Remote Access)**:
  - Automatically detects if Tailscale (`100.64.0.0/10`) is active on your phone and lets you save your TV's Tailscale IP for controlling your TV over 5G from anywhere without a PC.
- **In-App OTA Updates (GitHub Releases)**:
  - Automatically checks GitHub Releases on startup, app resume (`ON_RESUME`), and periodic background checks, notifies users with an in-app 1-tap **Install** banner + progress bar, and installs consistently signed updates seamlessly.

---

## Publishing OTA Updates (For Repo Owner)

Once you push this repo to GitHub (`owner/repo`):
1. Set `DEFAULT_GITHUB_REPO = "owner/repo"` in `app/src/main/java/com/sarada/tvremote/data/OtaUpdater.kt` (pre-configured automatically for `SaradaBabai/remok`).
2. Whenever you push fixes or new features, bump `versionCode` / `versionName` in `app/build.gradle.kts`, then tag & push:
   ```bash
   git add .
   git commit -m "Release v2.1: bug fixes"
   git tag v2.1
   git push origin main --tags
   ```
3. The included GitHub Actions workflow (`.github/workflows/release.yml`) automatically builds `app-debug.apk` and creates the GitHub Release — every installed user gets the **Update Available** notification in the app automatically!

---

## Setup Guide for Users (100% Phone → TV, No PC)

### 1. Install the App
Download the latest APK from **Releases** (`app-debug.apk`), allow **Install unknown apps** if prompted, and open **Remok**.

### 2. Connect & Pair Your Android TV (One-Time)
1. Connect your phone and Android TV to the **same Wi-Fi network**.
2. Tap the **TV Connection Card** at the top of **Remok**.
3. Tap **Scan** (uses Android mDNS `_androidtvremote2._tcp`) or enter your TV's local IP address (shown in TV **Settings → Network → Wi-Fi**).
4. Enter the **6-character pairing code** shown on your TV screen.

### 3. Enable Media Titles, RAM Cleaner, Installed Apps & Casting (One-Time, Optional)
These deep features talk directly to your TV over ADB (`port 5555`):
1. On your Android TV, open **Settings → System → About → Android TV OS build** and press **OK** 7 times until Developer options are enabled.
2. Open **Settings → System → Developer options** and turn ON **USB debugging** (and **Network / Wireless debugging** if listed separately).
3. In **Remok**, go to the **Settings** tab and tap **Connect TV ADB (No PC)**.
4. Look at your TV screen — check **"Always allow from this computer"** and select **OK**.

### 4. Control From Anywhere Without PC (Optional, via Tailscale)
1. Install **Tailscale** on both your Android TV and your phone, and sign in with the same account.
2. At home once, connect **Remok** to your TV over Wi-Fi (`Connect TV ADB`) — Remok automatically detects your TV's `100.x.x.x` Tailscale IP and saves it (or you can paste your TV's Tailscale IP inside **Settings → Tailscale Remote Access**).
3. Turn on **Tailscale** on your phone while away on 5G to use Remote, Media Titles, and RAM Cleaner anywhere.

> **Troubleshooting Note for Sony / Android TVs:** Some TVs kill background VPN apps during standby. On your TV, exempt Tailscale from battery optimization and enable Always-On VPN (without "Block connections without VPN") so it stays reachable.

---

## Building From Source

Requirements: **JDK 17+** and **Android SDK 35** (or open directly in Android Studio).

```bash
# Windows
.\gradlew.bat assembleDebug

# macOS / Linux
./gradlew assembleDebug
```

Generated APK path:
`app/build/outputs/apk/debug/app-debug.apk`
