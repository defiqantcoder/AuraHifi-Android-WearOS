# VibePlay Wear OS (Pixel Watch) Specification

## 1. Goal
A fast, lightweight **Pixel Watch companion app** that lets the user **browse their library, pick songs, explore artists, albums, and playlists (including smart playlists), and control playback completely from the wrist without opening the phone app**.

No desktop audio-engine code or heavy DSP runs on the watch. The phone remains the playback engine and source of truth.

## 2. Core Features
1. **Home / Hub**:
   - Quick resume card (current track, play/pause, open Now Playing).
   - Entry chips/cards: **Now Playing**, **Playlists**, **Artists**, **Albums**, **Songs**, **Queue**.
2. **Full Phone-Free Library Exploration**:
   - **Songs**: scrollable, paginated list with tap-to-play.
   - **Artists**: browse artists → drill into artist's albums or top/all tracks → tap-to-play.
   - **Albums**: browse albums → drill into tracklist → play album or pick track.
   - **Playlists & Smart Playlists**: browse user and smart playlists (e.g., high BPM, key/harmonic mixes) → play all, shuffle, or pick a specific song.
   - **Queue**: view upcoming tracks and jump to any track in the queue.
3. **Now Playing & Transport Remote**:
   - Album art background/thumbnail, track title, artist, playback progress.
   - Play/Pause, Previous, Next, Seek (optional crown/rotary), Shuffle/Repeat toggles.
   - **Volume control** via Pixel Watch rotating crown (Horologist `RotaryEvent` / `VolumeScreen`).
   - Compact **audio output/DAC badge** (e.g., Phone, Bluetooth, USB DAC name).
4. **Wear OS UX & Performance**:
   - Built with **Wear Compose + Horologist** (`ScalingLazyColumn`, `TimeText`, `PositionIndicator`).
   - Shared localization keys (`strings.xml`) with the Android app.
   - Graceful offline/disconnected state with a retry action if the phone is unreachable.

## 3. Phone ↔ Watch Communication (`:core:sync`)
Use the **Wearable Data Layer API** (`MessageClient` + `DataClient`) with compact, paginated payloads:
- `GET_PLAYBACK_STATE` → returns current track, playing state, position, duration, queue index, shuffle/repeat, active DAC/output name.
- `GET_LIBRARY_PAGE` (params: `type = SONGS | ARTISTS | ALBUMS | PLAYLISTS`, `parentId?`, `offset`, `limit`, `query?`) → returns lightweight list items (`id`, `title`, `subtitle`, `artUri?`, `isPlayable`).
- `PLAY_ITEM` (params: `type`, `id`, `contextType?`, `contextId?`, `shuffle?`) → starts playback on the phone immediately without launching the phone UI.
- `TRANSPORT_COMMAND` (params: `PLAY | PAUSE | NEXT | PREV | SEEK | TOGGLE_SHUFFLE | CYCLE_REPEAT | VOLUME_UP | VOLUME_DOWN`).
- Push updates from phone `MediaLibraryService` whenever track, playback state, queue, or library changes.