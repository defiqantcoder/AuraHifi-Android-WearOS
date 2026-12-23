package com.vibeplay.core.database

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkCacheEvictorTest {

    @Test
    fun evictsOldestFilesDeterministicallyWhenExceedingSizeOrCountBudget() {
        val dir = Files.createTempDirectory("vibeplay_art_evict").toFile()
        try {
            val f1 = File(dir, "a_oldest.jpg").apply { writeBytes(ByteArray(1000)); setLastModified(1_000L) }
            val f2 = File(dir, "b_middle.jpg").apply { writeBytes(ByteArray(1000)); setLastModified(2_000L) }
            val f3 = File(dir, "c_newest.jpg").apply { writeBytes(ByteArray(1000)); setLastModified(3_000L) }

            val evicted = ArtworkCacheEvictor.evictToLimit(dir, maxBytes = 2_000L, maxFiles = 10)
            assertEquals(1, evicted)
            assertFalse(f1.exists())
            assertTrue(f2.exists())
            assertTrue(f3.exists())

            val evictedByCount = ArtworkCacheEvictor.evictToLimit(dir, maxBytes = 10_000L, maxFiles = 1)
            assertEquals(1, evictedByCount)
            assertFalse(f2.exists())
            assertTrue(f3.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
