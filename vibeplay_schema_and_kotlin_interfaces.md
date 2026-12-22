# VibePlay Schema & Kotlin Interfaces

This file bridges the existing Rust/SQLite models in `aurahifi-windows/` to the native Kotlin modules (`:core:model`, `:core:data`, `:core:audio`, `:core:sync`).

## 1. SQLite / Room Schema Mapping

Mirror the library concepts from `aurahifi-windows/src-tauri/src/library/db.rs` and `models.rs`, adding Essentia acoustic-analysis columns for smart playlists.

### `tracks`
| Column | Type | Notes |
| --- | --- | --- |
| `id` | `TEXT PRIMARY KEY` | Stable hash/UUID |
| `uri` | `TEXT NOT NULL` | Content URI or file path |
| `title` | `TEXT NOT NULL` | |
| `artist_id` | `TEXT NOT NULL` | FK → `artists.id` |
| `album_id` | `TEXT NOT NULL` | FK → `albums.id` |
| `track_number` | `INTEGER` | Nullable |
| `disc_number` | `INTEGER` | Nullable |
| `duration_ms` | `INTEGER NOT NULL` | |
| `sample_rate_hz` | `INTEGER` | e.g., `44100`, `96000`, `192000` |
| `bit_depth` | `INTEGER` | e.g., `16`, `24`, `32` |
| `codec` | `TEXT` | e.g., `FLAC`, `ALAC`, `WAV`, `OPUS`, `MP3` |
| `bitrate_kbps` | `INTEGER` | |
| `channels` | `INTEGER` | `2`, `6`, `8` |
| `art_uri` | `TEXT` | Cached album art URI |
| `bpm` | `REAL` | Essentia acoustic analysis |
| `danceability` | `REAL` | Normalized `0.0..1.0` |
| `musical_key` | `TEXT` | e.g., `A`, `C#`, `F` |
| `musical_scale` | `TEXT` | `major` / `minor` |
| `camelot_key` | `TEXT` | Optional harmonic mixing key (e.g., `8A`) |
| `replaygain_track_db` | `REAL` | Nullable |
| `added_at` | `INTEGER NOT NULL` | Epoch millis |

### `artists`
| Column | Type | Notes |
| --- | --- | --- |
| `id` | `TEXT PRIMARY KEY` | |
| `name` | `TEXT NOT NULL` | Indexed |
| `sort_name` | `TEXT` | |
| `album_count` | `INTEGER NOT NULL` | Derived/cached |
| `track_count` | `INTEGER NOT NULL` | Derived/cached |

### `albums`
| Column | Type | Notes |
| --- | --- | --- |
| `id` | `TEXT PRIMARY KEY` | |
| `title` | `TEXT NOT NULL` | Indexed |
| `artist_id` | `TEXT NOT NULL` | FK → `artists.id` |
| `year` | `INTEGER` | Nullable |
| `art_uri` | `TEXT` | |
| `track_count` | `INTEGER NOT NULL` | |

### `playlists` & `playlist_entries`
- `playlists`: `id`, `name`, `is_smart` (`INTEGER`), `rule_json` (`TEXT` nullable), `natural_query` (`TEXT` nullable), `updated_at` (`INTEGER`)
- `playlist_entries`: `playlist_id`, `track_id`, `position` (composite PK: `playlist_id, position`)

---

## 2. Core Audio & DAC Interfaces (`:core:audio`)

```kotlin
package com.vibeplay.core.audio

import kotlinx.coroutines.flow.StateFlow

data class DacDevice(
    val id: String,
    val name: String,
    val type: OutputType, // SPEAKER, WIRED_HEADSET, BLUETOOTH, USB_DAC
    val supportedSampleRatesHz: List<Int>,
    val supportsExclusiveMode: Boolean,
    val isUsbPermissionGranted: Boolean = false
)

enum class OutputType { SPEAKER, WIRED_HEADSET, BLUETOOTH, USB_DAC }

data class SignalPath(
    val sourceCodec: String,
    val sourceSampleRateHz: Int,
    val sourceBitDepth: Int,
    val activeAddOns: List<String>,
    val outputDeviceName: String,
    val outputSampleRateHz: Int,
    val isBitPerfect: Boolean
)

interface DacMonitor {
    val devices: StateFlow<List<DacDevice>>
    val activeDevice: StateFlow<DacDevice?>
    fun requestUsbPermission(deviceId: String)
    fun refresh()
}

interface AudioEngine {
    val isPlaying: StateFlow<Boolean>
    val positionMs: StateFlow<Long>
    val durationMs: StateFlow<Long>
    val signalPath: StateFlow<SignalPath?>

    suspend fun load(trackId: String, uri: String, autoPlay: Boolean = true)
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    suspend fun setOutputDevice(deviceId: String): Boolean
    suspend fun setExclusiveMode(enabled: Boolean): Boolean
    fun release()
}
```

---

## 3. Smart Playlist Engine (`:core:data`)

```kotlin
package com.vibeplay.core.data

data class SmartPlaylistQuery(
    val artist: String? = null,
    val album: String? = null,
    val minBpm: Float? = null,
    val maxBpm: Float? = null,
    val minDanceability: Float? = null,
    val musicalKey: String? = null,
    val musicalScale: String? = null,
    val sortBy: String = "title", // title, artist, album, bpm, danceability, added_at
    val ascending: Boolean = true
)

interface SmartPlaylistEngine {
    fun parseNaturalLanguage(input: String): SmartPlaylistQuery
    suspend fun execute(query: SmartPlaylistQuery, limit: Int = 200, offset: Int = 0): List<String> // returns track IDs
}
```

---

## 4. Phone ↔ Wear OS Sync Protocol (`:core:sync`)

All payloads should stay small and paginated for fast Pixel Watch rendering.

```kotlin
package com.vibeplay.core.sync

import kotlinx.coroutines.flow.Flow

enum class BrowseType { SONGS, ARTISTS, ALBUMS, PLAYLISTS, QUEUE }

enum class TransportAction {
    PLAY, PAUSE, NEXT, PREV, SEEK, TOGGLE_SHUFFLE, CYCLE_REPEAT, VOLUME_UP, VOLUME_DOWN
}

data class WearBrowseItem(
    val id: String,
    val type: BrowseType,
    val title: String,
    val subtitle: String,
    val isPlayable: Boolean,
    val artUri: String? = null
)

data class WearPlaybackState(
    val trackId: String?,
    val title: String,
    val artist: String,
    val album: String,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val shuffleEnabled: Boolean,
    val repeatMode: String, // OFF, ALL, ONE
    val activeOutputName: String,
    val isBitPerfect: Boolean
)

interface WearSyncClient {
    val playbackState: Flow<WearPlaybackState>
    suspend fun getLibraryPage(
        type: BrowseType,
        parentId: String? = null,
        offset: Int = 0,
        limit: Int = 30,
        query: String? = null
    ): List<WearBrowseItem>

    suspend fun playItem(
        type: BrowseType,
        id: String,
        contextType: BrowseType? = null,
        contextId: String? = null,
        shuffle: Boolean = false
    )

    suspend fun sendTransport(action: TransportAction, seekPositionMs: Long? = null)
}
```