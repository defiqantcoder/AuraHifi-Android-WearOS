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
}
