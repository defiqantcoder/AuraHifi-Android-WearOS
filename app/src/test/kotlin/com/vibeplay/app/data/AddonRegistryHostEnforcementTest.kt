package com.vibeplay.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonRegistryHostEnforcementTest {

    private val registry = AddonRegistry()
    private val lyricsAddon = setOf(AddonRegistry.ID_LYRICS_ART)
    private val metadataAddon = setOf(AddonRegistry.ID_MUSICBRAINZ)

    @Test
    fun allowsDeclaredHttpsHostsAndApprovedSubdomains() {
        assertTrue(registry.isUrlAllowed("https://lrclib.net/api/get?track_name=Test", lyricsAddon))
        assertTrue(registry.isUrlAllowed("https://coverartarchive.org/release/123/front-500", lyricsAddon))
        assertTrue(registry.isUrlAllowed("https://ia801408.us.archive.org/12/items/mbid-123/cover.jpg", lyricsAddon))
        assertTrue(registry.isUrlAllowed("https://is1-ssl.mzstatic.com/image/thumb/cover/600x600bb.jpg", lyricsAddon))
        assertTrue(registry.isUrlAllowed("https://i.discogs.com/abc/cover.jpeg", lyricsAddon))

        assertTrue(registry.isUrlAllowed("https://musicbrainz.org/ws/2/release/?query=test&fmt=json", metadataAddon))
        assertTrue(registry.isUrlAllowed("https://api.discogs.com/database/search?q=test", metadataAddon))
        assertTrue(registry.isUrlAllowed("https://itunes.apple.com/search?media=music&term=test", metadataAddon))
    }

    @Test
    fun rejectsUnlistedHostsCleartextLocalhostAndSpoofedSuffixes() {
        // Non-HTTPS cleartext blocked
        assertFalse(registry.isUrlAllowed("http://musicbrainz.org/ws/2/release/", metadataAddon))
        assertFalse(registry.isUrlAllowed("http://lrclib.net/api/search?q=test", lyricsAddon))

        // Localhost / SSRF targets blocked
        assertFalse(registry.isUrlAllowed("http://127.0.0.1:8080/v1/chat/completions", metadataAddon))
        assertFalse(registry.isUrlAllowed("https://127.0.0.1/secret", lyricsAddon))

        // Spoofed suffix / prefix domain bypass attempts blocked
        assertFalse(registry.isUrlAllowed("https://evil-musicbrainz.org/ws/2/release/", metadataAddon))
        assertFalse(registry.isUrlAllowed("https://lrclib.net.evil.com/api/get", lyricsAddon))
        assertFalse(registry.isUrlAllowed("https://notarchive.org/file.jpg", lyricsAddon))

        // Cross-addon host scope isolation
        assertFalse(registry.isUrlAllowed("https://musicbrainz.org/ws/2/release/", lyricsAddon))
        assertFalse(registry.isUrlAllowed("https://lrclib.net/api/get", metadataAddon))

        // Offline DSP addons have zero allowed network hosts
        assertFalse(registry.isUrlAllowed("https://musicbrainz.org/ws/2/release/", setOf(AddonRegistry.ID_PEQ)))
    }
}
