package com.vibeplay.core.model

import kotlinx.serialization.Serializable

@Serializable
data class SmartPlaylistQuery(
    val artist: String? = null,
    val album: String? = null,
    val genre: String? = null,
    val minBpm: Float? = null,
    val maxBpm: Float? = null,
    val minDanceability: Float? = null,
    val maxDanceability: Float? = null,
    val minEnergy: Float? = null,
    val musicalKey: String? = null,
    val musicalScale: String? = null,
    val camelotKey: String? = null,
    val minPlayCount: Int? = null,
    val losslessOnly: Boolean = false,
    val favoritesOnly: Boolean = false,
    val sortBy: String = "title", // title, artist, album, bpm, danceability, added_at, play_count
    val ascending: Boolean = true,
)

@Serializable
enum class AddonCapability {
    AUDIO_DSP,
    METADATA_READ,
    METADATA_WRITE,
    LYRICS_FETCH,
    NETWORK_EXPLICIT_HOSTS,
}

@Serializable
data class AddonPermissions(
    val capabilities: Set<AddonCapability> = emptySet(),
    val allowedHosts: List<String> = emptyList(),
    val libraryRead: Boolean = false,
    val libraryWriteTags: Boolean = false,
    val audioBufferReadOnly: Boolean = false,
    val maxMemoryMb: Int = 32,
)

@Serializable
data class AddonManifest(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val category: String,
    val description: String,
    val apiVersion: String = "aura.addon/v1",
    val permissions: AddonPermissions = AddonPermissions(),
    val enabled: Boolean = false,
)
