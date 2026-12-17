# Lizmo (Windows 11)

Pops up on startup with an animated Doomsday splash intro and when music plays, smooth auto-scrolling & word-synced lyrics, 6 themes (Doomsday default, Glass, Neon, Minimal, Sunset, Mono), song search, and hands-free voice control.

## Separate Downloads (Windows & Android)

| Platform | Package | Version | Direct Download | Source Branch |
| :--- | :--- | :--- | :--- | :--- |
| **Windows 11 (x64)** | NSIS `.exe` Installer | `v0.5.1` | [**Download Lizmo-Windows-Setup.exe**](https://github.com/yudhajeetManna/android-widget-music/releases/download/windows-latest/Lizmo-Windows-Setup.exe) | [`windows`](https://github.com/yudhajeetManna/android-widget-music/tree/windows) ([All Windows Releases](https://github.com/yudhajeetManna/android-widget-music/releases/tag/windows-latest)) |
| **Android (8.0+)** | Signed `.apk` | `v0.13.0` | [**Download Lizmo.apk**](https://github.com/yudhajeetManna/android-widget-music/releases/download/android-latest/Lizmo.apk) | [`main`](https://github.com/yudhajeetManna/android-widget-music/tree/main) ([All Android Releases](https://github.com/yudhajeetManna/android-widget-music/releases/tag/android-latest)) |

## Build the installer (GitHub Actions)
1. Push changes to the `windows` branch (or trigger `build-windows` in Actions).
2. Wait for `build-windows` to go green, then download **`Lizmo-Windows-Setup.exe`** directly from [`windows-latest`](https://github.com/yudhajeetManna/android-widget-music/releases/tag/windows-latest) or the versioned `win-v0.5.x` release.

## Use
- Runs from the tray icon (right-click > **Voice Calibration** or **Quit Lizmo**). Put a shortcut in `shell:startup` to launch with Windows.
- Hover the pill to expand. Tap the magnifier to search; Win+H dictates into the search box.
- Search results: play a 30s preview, or open the song in Spotify / YouTube Music.
- **Voice Assistant ("Hello Lizmo" + 3-Phrase Calibration)**:
  - Open **Voice** in the expanded pill (or right-click the tray icon > **Voice Calibration**) to record 3 calibration phrases (`"Hello Lizmo"`, `"Lizmo play song"`, `"Lizmo pause music"`) and auto-tune your microphone gate.
  - Toggle **Wake** (`Standby`) ON so saying **`"Hello Lizmo"`** wakes listening for **6.5 seconds**, then automatically returns to standby if silent.
  - Or tap **🎙️** / press **`Alt+V`** (or **`V`** when not typing) for instant push-to-talk.
  - **Supported Voice Commands**:
    - **Playback**: `"play"`, `"pause"`, `"stop"`, `"restart"`, `"next"` / `"skip"`, `"previous"` / `"back"`, `"toggle"`
    - **Seeking**: `"fast forward 30 seconds"`, `"rewind 15 seconds"`, `"jump to 1:30"`
    - **Shuffle & Repeat**: `"shuffle on"`, `"shuffle off"`, `"toggle shuffle"`, `"repeat one"`, `"repeat all"`, `"repeat off"`
    - **System Volume**: `"volume up"`, `"volume down"`, `"volume 50%"`, `"max volume"`, `"mute"`, `"unmute"`, `"what's the volume?"`
    - **Themes**: `"theme doomsday"`, `"theme glass"`, `"theme neon"`, `"theme minimal"`, `"theme sunset"`, `"theme mono"`, `"next theme"`
    - **Lyrics & Info**: `"lyrics"`, `"reload lyrics"`, `"what song is this?"`, `"calibrate voice"`
    - **Search & Play**: `"search <song>"`, `"play <song> on spotify"`, `"play <song> on youtube"`
    - **Island**: `"expand"`, `"collapse"`, `"sleep"` / `"cancel"`
  - **Audio Sensitivity**:
    - Calibration sets your adaptive threshold automatically, or tap **`LOW / MED / HIGH`** to switch sensitivity presets manually with the live mic VU bar.

