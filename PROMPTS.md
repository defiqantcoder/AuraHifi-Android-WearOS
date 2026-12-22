# VibePlay (AuraHiFi Android & Wear OS) — Complete Antigravity (`agy`) Prompts

Run these prompts one phase at a time inside your workspace so `agy` verifies each layer before moving on. Both reference repositories (`defiqantcoder/aurahifi-windows` and `defiqantcoder/aurahifi`) and your spec files (`AGENTS.md`, `VIBEPLAY_ANDROID_SPEC.md`, `VIBEPLAY_WEAROS_SPEC.md`, `VIBEPLAY_SCHEMA_AND_INTERFACES.md`) should remain in the root directory.

---

## Phase 1: Workspace Audit, Project Scaffold & Native USB/NDK Toolchain

```text
Read AGENTS.md, VIBEPLAY_ANDROID_SPEC.md, VIBEPLAY_WEAROS_SPEC.md, and VIBEPLAY_SCHEMA_AND_INTERFACES.md, and inspect defiqantcoder/aurahifi-windows and defiqantcoder/aurahifi for reusable DSP/metadata contracts.

Scaffold a native Kotlin multi-module Android project with:
- :app (Android phone, Jetpack Compose, Material 3 styled with our Tactile Instrument dark theme: #0E0F11 canvas, #16181C cards, #24272D 1px borders, #E89B3C signal amber, #52C49A phosphor mint, JetBrains Mono for telemetry).
- :wear (Wear OS for Pixel Watch 3, pure #000000 OLED Compose for Wear OS + Horologist).
- :core:model and :core:database (Room SQLite schema matching VIBEPLAY_SCHEMA_AND_INTERFACES.md, plus a new PlayHistoryEntity table logging trackId, timestampMs, durationPlayedMs, completed, and outputDeviceName to power On-Command Wrapped).
- :core:audio (AudioEngine, DacMonitor, and SignalPath interfaces).
- :native:uac2-transport (Rust cdylib compiled for arm64-v8a via cargo-ndk, with CMake/NDK fallback hooks if needed).

Output the directory tree and verify ./gradlew assembleDebug succeeds.
```

---

## Phase 2: Audio Engine, Direct UAC2 Driver & Standard Music Player Core

```text
Build :core:audio and the MediaSessionService foreground service using Media3, Android 14+ AudioMixerAttributes, AAudio/Oboe, and :native:uac2-transport:

1. Kotlin FD Handoff (UsbManager):
   - Request USB host permission with a mutable PendingIntent on Android 12+.
   - Open UsbDeviceConnection, keep the connection alive until native teardown finishes, and pass a duplicated file descriptor over JNI WITHOUT calling claimInterface() in Kotlin first.
2. Rust UAC2 Engine:
   - Parse configuration descriptors (IAD, clock sources/selectors, feature units, AudioStreaming alternate settings).
   - Configure sample rate/bit depth and attenuate hardware volume to a safe startup floor (e.g., -40 dB or muted) before streaming.
   - Run a lock-free ring buffer with isochronous URBs and async feedback handling.
3. Fallback & Honest Telemetry:
   - Expose explicit output states (DirectUsbBitPerfect, Android14BitPerfect, DspProcessed, Resampled, FallbackAaudio) plus underrun/drop counters.
   - Automatically drop out of bit-perfect lock on unplug or when DSP/EQ/spatial add-ons are enabled.
4. Standard Music Player Features:
   - SAF folder scanner (FLAC, ALAC/M4A, WAV, MP3, OGG, Opus) and embedded/folder cover art. Zero hardcoded demo tracks.
   - Gapless playback, optional crossfade (0–12s slider), play/pause, next/prev, seek/scrub, shuffle, repeat modes (OFF, ALL, ONE), playback speed, and sleep timer (15m / 30m / 1h / end of track).
   - Drag-to-reorder "Up Next" queue, Play Next, Add to Queue, Clear Queue, Save Queue as Playlist, persistent queue state across restarts.
   - Manual playlists (create/rename/delete/reorder), favorites, M3U8 import/export.
   - Lock screen & notification media controls, Android Auto basics, audio focus & ducking, pause on headphone/DAC disconnect, ReplayGain (Track/Album), and hardware volume support.
   - Automatically record every listen in PlayHistoryEntity (count as a play after 30s or 50% of track length) for On-Command Wrapped.
```

---

## Phase 3: Port Pure-Rust Spatial Audio & EQ Add-On (`:native:spatial-addon`)

```text
Port the pure-Rust spatial DSP modules from defiqantcoder/aurahifi-windows/src-tauri/src/spatial/ (sofa_hrtf.rs, bs2b_crossfeed.rs, peq_biquad.rs, and sadie_d1.sofa) into an Android modular add-on crate (:native:spatial-addon, compiled for arm64-v8a via cargo-ndk).

- Wire it into :core:audio as an optional post-decode, pre-output processing stage that works with both AAudio/Oboe and the direct UsbManager UAC2 ring buffer.
- Expose JNI controls for toggling BS2B Crossfeed, SADIE D1 SOFA HRTF Virtualization (room width / azimuth / elevation), and AutoEQ / 10-band Parametric EQ.
- Ensure enabling any spatial or EQ DSP automatically transitions the SignalPath state from DirectUsbBitPerfect to DspProcessed with exact active stage metadata, and restores DirectUsbBitPerfect immediately when bypassed.
```

---

## Phase 4: Android UI, Smart Playlists & Signal-Path Diagnostics

```text
Build all :app Compose screens following the Tactile Instrument design system and VIBEPLAY_ANDROID_SPEC.md:

1. First-Run Setup: Empty-state welcome screen with "Add Music Folder", USB DAC check, and Wear OS pairing status.
2. Library Hub: Tracks, Albums, Artists, Genres, Folders, Favorites, and Playlists tabs. Tap-anywhere-to-play rows, fast-scroll alphabet index, instant global search, and sort controls (Title, Artist, Date Added, Bitrate/Sample Rate, Play Count).
3. Now Playing: Edge-to-edge framed album sleeve, optional minimalist hairline waveform/spectrum visualizer, format badge (FLAC · 24/96), Signal Path/DAC switcher bottom sheet, Queue drawer, Sleep Timer sheet, and synchronized .lrc lyrics toggle.
4. Signal Path & DAC Switcher Sheet: Show the exact USB transport mode (UAC2 FD Direct, AudioMixer Bit-Perfect, DspProcessed, or Resampled), active alt setting, sample rate/bit depth, feedback status, and drop/underrun counters.
5. Smart Playlists: Offline rule builder (BPM range, danceability, harmonic key, energy, genre, play count, last played) + optional natural-language prompt bar backed by SQLite/Essentia attributes and an optional user-supplied Gemini API key stored in Android Keystore.
6. Add-Ons Manager: Modular toggles and permission audit modal for Parametric EQ (10-band), AutoEQ profiles, Spatial Audio/BS2B Crossfeed, Lyrics & Art Fetcher, and MusicBrainz Metadata Enricher.
```

---

## Phase 5: On-Command "Aura Wrapped" (Instant Listening Recap)

```text
Add an On-Command Wrapped feature accessible from the Library header, Settings, and a Command/Quick Action button—no waiting until December.

Build a WrappedRepository that queries PlayHistoryEntity joined with tracks/albums/artists in Room for any selectable timeframe: Last 7 Days, Last 30 Days, This Year, All Time, or Custom Date Range.

Create a sleek, shareable, story-card style Compose flow (matching our Tactile Instrument aesthetic—matte obsidian, crisp tabular monospace stats, amber highlights, zero cheesy confetti):
- Overview Card: Total listening time (hours/minutes), total tracks played, unique artists, unique albums, and longest daily listening streak.
- Top Lists: Top 5 Artists, Top 5 Albums, Top 10 Tracks (with exact play counts and tap-to-play).
- Audiophile Telemetry: Percentage of listening in Lossless/Hi-Res (24-bit/96kHz+), Bit-Perfect Exclusive Mode % vs. DSP Processed/Resampled, and Top Output Hardware breakdown (e.g., FiiO KA15 vs. Bluetooth vs. Speaker).
- Acoustic Profile: Average BPM, top musical key/harmonic mood, and peak listening hour/day-of-week chart (using Canvas).
- One-Tap Actions: "Turn Top Tracks into Playlist" button and "Share Summary Card" (renders a clean PNG card via Compose/Picture to Android's share sheet).
- Add a debug toggle in Settings ("Seed Sample Play History" / "Clear Sample History") to preview all cards immediately.
```

---

## Phase 6: Wear OS Companion (Full Standalone Browsing & Remote Control)

```text
Build :wear for Pixel Watch 3 using VIBEPLAY_WEAROS_SPEC.md and WearSyncClient over the Wearable Data Layer API (MessageClient + DataClient).

Make sure the user can browse and control their entire library without opening the phone:
- Library Sync: Compact JSON/protobuf index synced from phone (Playlists, Smart Playlists, Artists, Albums, Favorites, and searchable/alphabetical All Songs).
- Wear OS Screens (Pure #000000 OLED, Rotary Crown scroll):
  1. Now Playing: Circular edge amber progress ring, dimmed art background, 24/96 · KA15 micro badge, Play/Pause/Prev/Next, and quick triggers for Queue and Volume/DAC.
  2. Browse Hub: Full-width pills for Playlists, Smart Playlists, Artists, Albums, Favorites, All Songs, and Queue.
  3. Drill-Down Track Picker: Tap an Artist -> Albums -> Tracks, or Playlist -> PLAY ALL or tap any individual song to start playback immediately on the phone.
  4. Volume & DAC Overlay: Rotary-crown curved volume arc + output device switcher pills (FiiO KA15, Pixel Buds Pro 2, Speaker).
  5. Tile: A minimal Wear OS Tile showing the current/last track, Play/Pause, and a shortcut straight into Browse Hub.
```

---

## Phase 7: Native + JVM Verification & Tests

```text
Write unit and integration tests for:
- Mock UAC2 descriptor parsing, alt-setting selection, and safe startup volume clamping in :native:uac2-transport.
- Spatial DSP bypass and processing sanity checks in :native:spatial-addon (sofa_hrtf, bs2b_crossfeed, peq_biquad).
- JNI FD lifecycle / detach teardown without leaking UsbDeviceConnection.
- Signal-path state transitions (DirectUsbBitPerfect -> DspProcessed -> FallbackAaudio on DSP enable or unplug).
- WrappedRepository aggregations (play counts, streaks, lossless %, hardware breakdown), smart playlist SQLite queries, queue state transitions, and Wear OS sync payloads.

Run cargo test in :native:uac2-transport and :native:spatial-addon, and run ./gradlew testDebugUnitTest assembleDebug across all Android/Wear modules. Fix any warnings or lint errors.
```