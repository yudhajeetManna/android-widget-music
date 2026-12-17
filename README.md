# Lizmo (Windows 11)

Pops up on startup with an animated Doomsday splash intro and when music plays, smooth auto-scrolling & word-synced lyrics, 6 themes (Doomsday default, Glass, Neon, Minimal, Sunset, Mono), song search, and hands-free voice control.

## Separate Downloads (Windows & Android)

| Platform | Package | Version | Direct Download | Source Branch |
| :--- | :--- | :--- | :--- | :--- |
| **Windows 11 (x64)** | NSIS `.exe` Installer | `v0.4.0` | [**Download Lizmo-Windows-Setup.exe**](https://github.com/yudhajeetManna/android-widget-music/releases/download/windows-latest/Lizmo-Windows-Setup.exe) | [`windows`](https://github.com/yudhajeetManna/android-widget-music/tree/windows) ([All Windows Releases](https://github.com/yudhajeetManna/android-widget-music/releases/tag/windows-latest)) |
| **Android (8.0+)** | Signed `.apk` | `v0.13.0` | [**Download Lizmo.apk**](https://github.com/yudhajeetManna/android-widget-music/releases/download/android-latest/Lizmo.apk) | [`main`](https://github.com/yudhajeetManna/android-widget-music/tree/main) ([All Android Releases](https://github.com/yudhajeetManna/android-widget-music/releases/tag/android-latest)) |

## Build the installer (GitHub Actions)
1. Push changes to the `windows` branch (or trigger `build-windows` in Actions).
2. Wait for `build-windows` to go green, then download **`Lizmo-Windows-Setup.exe`** directly from [`windows-latest`](https://github.com/yudhajeetManna/android-widget-music/releases/tag/windows-latest) or the versioned `win-v0.4.x` release.

## Use
- Runs from the tray icon (right-click > Quit Lizmo). Put a shortcut in `shell:startup` to launch with Windows.
- Hover the pill to expand. Tap the magnifier to search; Win+H dictates into the search box.
- Search results: play a 30s preview, or open the song in Spotify / YouTube Music.
- **Voice Control**:
  - Click the **🎙️** button in the control bar, or press **`Alt+V`** (or **`V`** when not in an input).
  - Supported Voice Commands:
    - **Playback**: `"play"`, `"pause"`, `"next"` / `"skip"`, `"previous"` / `"back"`, `"toggle"`
    - **Themes**: `"theme doomsday"`, `"theme glass"`, `"theme neon"`, `"theme minimal"`, `"theme sunset"`, `"theme mono"`, `"next theme"`
    - **Lyrics**: `"lyrics"`, `"reload lyrics"`
    - **Search & Play**: `"search <song>"`, `"find <artist>"`, or `"play <title>"` (e.g. `"search Starboy"`)
    - **Island**: `"expand"`, `"collapse"`
  - **Audio Sensitivity**:
    - Tap **`Sens: LOW / MED / HIGH`** to adjust voice detection threshold based on ambient background noise.
    - Features a real-time live microphone VU level meter with visual sensitivity threshold marker.

