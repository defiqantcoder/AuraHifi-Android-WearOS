# VibePlay (AuraHiFi Android & Wear OS) — Antigravity Guide

## Workspace Layout
Both reference repositories are already in the main directory:
- `aurahifi-windows/` (primary Windows Tauri/Rust/React reference)
- `aurahifi/` (upstream Linux/base AuraHiFi reference)

Use these repos as the source of truth for:
- Library SQLite schema and scanner fields (`src-tauri/src/library/`)
- Smart playlist rules and acoustic attributes (`addons/smart-playlists/`, `src/views/SmartPlaylistView.tsx`)
- Add-on contracts and permission model (`addons/`, `src-tauri/src/addons/`)
- Metadata and lyrics/art models (`addons/metadata-enricher/`, `addons/lyrics-art/`)
- Spatial/PEQ/BS2B/AutoEQ concepts (`src-tauri/src/spatial/`) — **note: move these out of core into modular add-ons on Android**

Do **not** port the Tauri desktop shell, React UI, ALSA/PipeWire/WASAPI backends, or Windows-specific IPC. Build native Kotlin apps.

## Target Modules
1. `:app` — VibePlay Android (Kotlin, Jetpack Compose, Media3, Material 3)
2. `:wear` — VibePlay Wear OS (Kotlin, Wear Compose, Horologist, Media3/Wearable Data Layer)
3. `:core:model` — Shared Kotlin data models (Track, Album, Artist, Playlist, SmartPlaylistRule, SignalPath, DacDevice, PlaybackState)
4. `:core:data` — SQLite/Room repository, Essentia acoustic-analysis metadata fields, smart playlist query builder
5. `:core:audio` — Android audio engine contract (AAudio/Oboe + USB DAC exclusive routing + `AudioManager`/`UsbManager` detection)
6. `:core:sync` — Phone ↔ Wear OS protocol (Data Layer `MessageClient` + `DataClient` + `ChannelClient` or Media3 remote browser contract)

## Non-Negotiable Architecture Rules
- **Lean Core**: Keep core Android focused on library, bit-perfect playback, smart DAC recognition, and smart playlists.
- **Modular Add-Ons**: PEQ, headphone EQ profiles (AutoEQ/Harman), and spatial audio (HRTF/BS2B) live behind add-on interfaces, not hardcoded into the core playback UI.
- **Phone-Free Wear OS Browsing**: The Wear OS app must let the user browse and pick **Songs, Artists, Albums, and Playlists (including Smart Playlists)** directly from the watch and trigger playback on the phone without opening the phone app.
- **Localization & Theme**: All user-facing strings must be in `strings.xml` (no hardcoded UI copy). Theme switching must update all surfaces cleanly.

## Implementation Order
1. Read `VIBEPLAY_ANDROID_SPEC.md` and `VIBEPLAY_WEAROS_SPEC.md`.
2. Scaffold `:core:model` and `:core:data` by mirroring the fields in `aurahifi-windows/src-tauri/src/models.rs` and `library/db.rs`.
3. Implement `:core:audio` (`AudioManager`, `UsbManager`, AAudio/Oboe bridge) and `:app` playback service (`MediaLibraryService`).
4. Implement `:core:sync` and `:wear` full library browser + transport remote.
5. Add smart playlist filtering (BPM, danceability, harmonic/key, artist, album, natural-language SQLite queries) and modular add-on hooks.