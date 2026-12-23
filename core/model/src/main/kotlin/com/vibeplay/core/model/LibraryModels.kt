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
        get() = isLosslessFormat(codec = codec, isDsd = isDsd)

    val isHiRes: Boolean
        get() = isHiResFormat(bitDepth = bitDepth, sampleRateHz = sampleRateHz, isDsd = isDsd)

    companion object {
        val LOSSLESS_CODECS: Set<String> = setOf("FLAC", "ALAC", "WAV", "AIFF", "DSD", "DSF", "DFF")
        const val HI_RES_MIN_BIT_DEPTH: Int = 24
        const val HI_RES_MIN_SAMPLE_RATE_HZ: Int = 88_200

        fun isLosslessFormat(codec: String?, isDsd: Boolean = false): Boolean =
            isDsd || codec?.uppercase() in LOSSLESS_CODECS

        /**
         * Unified Hi-Res Audio definition shared across domain models and Wrapped analytics:
         * DSD streams, >= 24-bit PCM (e.g. 24/44.1, 24/48, 24/96), or >= 88.2 kHz sample rate.
         */
        fun isHiResFormat(
            bitDepth: Int?,
            sampleRateHz: Int?,
            isDsd: Boolean = false,
        ): Boolean =
            isDsd ||
                (bitDepth ?: 0) >= HI_RES_MIN_BIT_DEPTH ||
                (sampleRateHz ?: 0) >= HI_RES_MIN_SAMPLE_RATE_HZ
    }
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
