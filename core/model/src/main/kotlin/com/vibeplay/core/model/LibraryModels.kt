package com.vibeplay.core.model

import kotlinx.serialization.Serializable

@Serializable
data class Track(
    val id: String,
    val uri: String,
    val title: String,
    val artistId: String,
    val artistName: String = "",
    val albumId: String,
    val albumTitle: String = "",
    val albumArtist: String = "",
    val genre: String = "",
    val year: Int? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val durationMs: Long,
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    val codec: String? = null,
    val bitrateKbps: Int? = null,
    val channels: Int? = 2,
    val channelLayout: String = "Stereo",
    val isDsd: Boolean = false,
    val dsdRateMultiplier: Int? = null,
    val isAtmos: Boolean = false,
    val artUri: String? = null,
    val bpm: Float? = null,
    val danceability: Float? = null,
    val energy: Float? = null,
    val musicalKey: String? = null,
    val musicalScale: String? = null,
    val camelotKey: String? = null,
    val dynamicRangeDr: Int? = null,
    val integratedLufs: Double? = null,
    val truePeakDbtp: Double? = null,
    val replayGainTrackDb: Float? = null,
    val mbidRecording: String? = null,
    val isFavorite: Boolean = false,
    val playCount: Int = 0,
    val lastPlayedAtMs: Long? = null,
    val addedAtMs: Long,
) {
    val isLossless: Boolean
        get() = codec?.uppercase() in setOf("FLAC", "ALAC", "WAV", "AIFF", "DSD", "DSF", "DFF")

    val isHiRes: Boolean
        get() = isDsd || ((bitDepth ?: 0) >= 24 && (sampleRateHz ?: 0) >= 88_200)
}

@Serializable
data class Artist(
    val id: String,
    val name: String,
    val sortName: String? = null,
    val albumCount: Int = 0,
    val trackCount: Int = 0,
)

@Serializable
data class Album(
    val id: String,
    val title: String,
    val artistId: String,
    val artistName: String = "",
    val year: Int? = null,
    val artUri: String? = null,
    val trackCount: Int = 0,
)

@Serializable
data class Playlist(
    val id: String,
    val name: String,
    val isSmart: Boolean = false,
    val ruleJson: String? = null,
    val naturalQuery: String? = null,
    val trackCount: Int = 0,
    val updatedAtMs: Long,
)

@Serializable
data class LibraryFolder(
    val id: String,
    val treeUri: String,
    val displayName: String,
    val watchEnabled: Boolean = true,
    val trackCount: Int = 0,
    val lastScannedAtMs: Long? = null,
)

@Serializable
data class PlayHistoryEntry(
    val id: Long = 0,
    val trackId: String,
    val timestampMs: Long,
    val durationPlayedMs: Long,
    val completed: Boolean,
    val outputDeviceName: String,
    val transportMode: OutputTransportMode = OutputTransportMode.FALLBACK_AAUDIO,
)
