# VibePlay Android Specification

## 1. Product Scope (Lean Core)
- **Native Kotlin + Jetpack Compose** app with Stitch UI integration and full localization (`strings.xml`).
- **Bit-Perfect Audio Path**:
  - Use **AAudio / Oboe** for low-latency native audio output.
  - Detect external USB DACs and audio routes via **`AudioManager`** (`AudioDeviceCallback`) and **`UsbManager`** (USB permission + descriptor inspection).
  - Support exclusive/direct USB DAC output where hardware allows so Android's system mixer does not unnecessarily resample audio.
  - Expose a clean `SignalPath` status model (source format/sample rate/bit depth → DSP/add-on stage → output device/mode).
- **Library & Playback UX**:
  - Local storage scanning and SQLite/Room persistence mirroring `aurahifi-windows/src-tauri/src/library/db.rs`.
  - **Tap-anywhere-to-play** track rows across library and playlist views.
  - **Full-screen Now Playing view** with high-res album art, playback controls, signal path badge, and an **optional visualizer**.
  - **Theme switching** that updates Material 3 dynamic/custom color schemes across every screen and sheet without stale states.
- **Smart Playlists**:
  - Filter and sort by **artist, album, BPM, danceability, and harmonic attributes (key/scale)** backed by Essentia acoustic analysis fields.
  - Support **natural-language → SQLite query** smart playlists using the same rule concepts as `addons/smart-playlists/`.
- **Media3 Library Service**:
  - Implement `MediaLibraryService` (not just a basic `MediaSessionService`) so Wear OS, Android Auto, and system controllers can browse Artists, Albums, Songs, and Playlists.

## 2. Modular Add-On Architecture
Keep these **out of the core player** behind a capability/permission-aware add-on interface (inspired by `aurahifi-windows/src-tauri/src/addons/`):
- **Parametric EQ (PEQ)**
- **Headphone EQ / AutoEQ Profiles** (e.g., Harman 2018 target)
- **Spatial Audio** (SOFA HRTF / BS2B crossfeed)
- **Lyrics & Art / Metadata Enrichers**

Each add-on declares its ID, name, version, requested capabilities (e.g., `audio_dsp`, `metadata_read`, `metadata_write`), and UI entry point.

## 3. Core Interfaces to Define
- `DacMonitor`: emits connected `DacDevice` list, active output route, sample rates supported, and exclusive-mode eligibility.
- `AudioEngine`: `load(uri)`, `play()`, `pause()`, `seekTo(ms)`, `setOutputDevice(deviceId)`, `setExclusiveMode(enabled)`, `getSignalPath()`.
- `SmartPlaylistEngine`: compiles structured rules or natural-language queries into safe, parameterized Room/SQLite queries.
- `WearSyncService`: serves paginated library snapshots/queries to the Wear OS app and executes remote commands (`PLAY_TRACK`, `PLAY_PLAYLIST`, `PLAY_ARTIST`, `PLAY_ALBUM`, `TOGGLE_PLAY_PAUSE`, `NEXT`, `PREV`, `SEEK`, `SET_VOLUME`).