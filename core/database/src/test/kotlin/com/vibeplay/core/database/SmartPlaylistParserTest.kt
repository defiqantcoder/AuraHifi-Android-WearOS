package com.vibeplay.core.database

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartPlaylistParserTest {

    private val engine = RoomSmartPlaylistEngine(FakeLibraryDao())

    @Test
    fun parsesBpmRangeScaleLosslessAndFavorites() {
        val query = engine.parseNaturalLanguage("lossless minor 115-128 bpm favorites")
        assertEquals(115f, query.minBpm)
        assertEquals(128f, query.maxBpm)
        assertEquals("minor", query.musicalScale)
        assertTrue(query.losslessOnly)
        assertTrue(query.favoritesOnly)
        assertEquals("bpm", query.sortBy)
    }

    @Test
    fun parsesAboveAndBelowBpmBounds() {
        val fast = engine.parseNaturalLanguage("over 140 bpm flac")
        assertEquals(140f, fast.minBpm)
        assertNull(fast.maxBpm)
        assertTrue(fast.losslessOnly)
        assertFalse(fast.favoritesOnly)

        val chill = engine.parseNaturalLanguage("under 95 bpm major")
        assertNull(chill.minBpm)
        assertEquals(95f, chill.maxBpm)
        assertEquals("major", chill.musicalScale)
    }

    @Test
    fun parsesGenreArtistKeyAndMostPlayed() {
        val query = engine.parseNaturalLanguage("jazz by Miles Davis A minor most played hi-res")
        assertEquals("jazz", query.genre)
        assertEquals("miles davis", query.artist)
        assertEquals("A", query.musicalKey)
        assertEquals("minor", query.musicalScale)
        assertEquals(3, query.minPlayCount)
        assertTrue(query.losslessOnly)
        assertEquals("play_count", query.sortBy)
        assertFalse(query.ascending)
    }
}
