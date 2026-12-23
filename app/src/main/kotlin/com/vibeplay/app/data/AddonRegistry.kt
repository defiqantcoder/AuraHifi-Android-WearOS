package com.vibeplay.app.data

import com.vibeplay.core.model.AddonCapability
import com.vibeplay.core.model.AddonManifest
import com.vibeplay.core.model.AddonPermissions
import java.net.URI
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Modular add-on catalog and offline-first permission state manager.
 * Network-capable add-ons default to disabled and require explicit user opt-in.
 */
class AddonRegistry {

    private val _manifests = MutableStateFlow(defaultManifests())
    val manifests: StateFlow<List<AddonManifest>> = _manifests.asStateFlow()

    fun setEnabled(addonId: String, enabled: Boolean) {
        _manifests.value = _manifests.value.map { manifest ->
            if (manifest.id == addonId) manifest.copy(enabled = enabled) else manifest
        }
    }

    fun requiresNetworkOptIn(manifest: AddonManifest): Boolean =
        AddonCapability.NETWORK_EXPLICIT_HOSTS in manifest.permissions.capabilities

    fun allowedHostsFor(addonIds: Collection<String>): Set<String> =
        _manifests.value
            .filter { it.id in addonIds }
            .flatMap { it.permissions.allowedHosts }
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .toSet()

    fun isHostAllowed(host: String, addonIds: Collection<String>): Boolean {
        val normalized = host.trim().lowercase().trimEnd('.')
        if (normalized.isEmpty()) return false
        val allowed = allowedHostsFor(addonIds)
        return allowed.any { pattern ->
            normalized == pattern || normalized.endsWith(".$pattern")
        }
    }

    /**
     * Validates that [urlStr] uses HTTPS and targets a host explicitly declared in
     * `allowedHosts` for one of [addonIds]. Prevents SSRF, cleartext leaks, and open redirects.
     */
    fun isUrlAllowed(urlStr: String, addonIds: Collection<String>): Boolean {
        val uri = runCatching { URI(urlStr.trim()) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        return isHostAllowed(host, addonIds)
    }

    companion object {
        const val ID_PEQ = "com.vibeplay.addon.peq"
        const val ID_AUTOEQ = "com.vibeplay.addon.autoeq"
        const val ID_SPATIAL = "com.vibeplay.addon.spatial"
        const val ID_LYRICS_ART = "com.vibeplay.addon.lyrics_art"
        const val ID_MUSICBRAINZ = "com.vibeplay.addon.musicbrainz"

        private fun defaultManifests(): List<AddonManifest> = listOf(
            AddonManifest(
                id = ID_PEQ,
                name = "10-Band Parametric EQ",
                version = "1.0.0",
                author = "AuraHiFi DSP",
                category = "DSP",
                description = "64-bit float RBJ Direct Form II Transposed parametric equalizer.",
                permissions = AddonPermissions(
                    capabilities = setOf(AddonCapability.AUDIO_DSP),
                    audioBufferReadOnly = false,
                    maxMemoryMb = 16,
                ),
                enabled = false,
            ),
            AddonManifest(
                id = ID_AUTOEQ,
                name = "AutoEQ Headphone Profiles",
                version = "1.0.0",
                author = "AuraHiFi / Oratory1990",
                category = "DSP",
                description = "Harman Over-Ear 2018 correction profiles applied offline via PEQ.",
                permissions = AddonPermissions(
                    capabilities = setOf(AddonCapability.AUDIO_DSP),
                    audioBufferReadOnly = false,
                    maxMemoryMb = 16,
                ),
                enabled = false,
            ),
            AddonManifest(
                id = ID_SPATIAL,
                name = "Spatial Audio & BS2B Crossfeed",
                version = "1.0.0",
                author = "AuraHiFi DSP",
                category = "DSP",
                description = "SADIE D1 SOFA HRTF binaural renderer and BS2B headphone crossfeed.",
                permissions = AddonPermissions(
                    capabilities = setOf(AddonCapability.AUDIO_DSP),
                    audioBufferReadOnly = false,
                    maxMemoryMb = 24,
                ),
                enabled = false,
            ),
            AddonManifest(
                id = ID_LYRICS_ART,
                name = "Lyrics & Art Fetcher",
                version = "1.0.0",
                author = "AuraHiFi Community",
                category = "METADATA",
                description = "Optional synced .lrc lyrics and cover art lookup from explicit hosts.",
                permissions = AddonPermissions(
                    capabilities = setOf(
                        AddonCapability.LYRICS_FETCH,
                        AddonCapability.METADATA_READ,
                        AddonCapability.NETWORK_EXPLICIT_HOSTS,
                    ),
                    allowedHosts = listOf(
                        "lrclib.net",
                        "coverartarchive.org",
                        "archive.org",
                        "i.discogs.com",
                        "mzstatic.com",
                    ),
                    libraryRead = true,
                    maxMemoryMb = 32,
                ),
                enabled = false,
            ),
            AddonManifest(
                id = ID_MUSICBRAINZ,
                name = "MusicBrainz Metadata Enricher",
                version = "1.0.0",
                author = "AuraHiFi Community",
                category = "METADATA",
                description = "Optional release metadata enrichment using MusicBrainz Web Service.",
                permissions = AddonPermissions(
                    capabilities = setOf(
                        AddonCapability.METADATA_READ,
                        AddonCapability.METADATA_WRITE,
                        AddonCapability.NETWORK_EXPLICIT_HOSTS,
                    ),
                    allowedHosts = listOf(
                        "musicbrainz.org",
                        "api.discogs.com",
                        "itunes.apple.com",
                    ),
                    libraryRead = true,
                    libraryWriteTags = true,
                    maxMemoryMb = 32,
                ),
                enabled = false,
            ),
        )
    }
}
