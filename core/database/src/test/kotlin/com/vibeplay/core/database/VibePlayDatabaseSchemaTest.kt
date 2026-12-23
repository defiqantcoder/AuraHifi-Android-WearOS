package com.vibeplay.core.database

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guardrail tests ensuring Room schema export stays enabled and any future schema version bump
 * ships an explicit migration path so user play history and playlists are never dropped.
 */
class VibePlayDatabaseSchemaTest {

    @Test
    fun exportedSchemaMatchesDatabaseVersionAndContainsCoreUserTables() {
        val version = VibePlayDatabase.SCHEMA_VERSION
        val candidates = listOf(
            File("schemas/com.vibeplay.core.database.VibePlayDatabase/$version.json"),
            File("core/database/schemas/com.vibeplay.core.database.VibePlayDatabase/$version.json"),
        )
        val schemaFile = candidates.firstOrNull { it.exists() }
        assertNotNull("Expected exported Room schema $version.json under core/database/schemas/", schemaFile)

        val content = schemaFile!!.readText(Charsets.UTF_8)
        assertTrue(
            "Exported schema version must match VibePlayDatabase.SCHEMA_VERSION ($version)",
            content.contains("\"version\": $version"),
        )
        listOf("tracks", "albums", "artists", "playlists", "playlist_entries", "play_history").forEach { table ->
            assertTrue("Exported schema missing expected table '$table'", content.contains("\"tableName\": \"$table\""))
        }
    }

    @Test
    fun migrationsCoverEveryVersionStepFromV1ToCurrent() {
        val targetVersion = VibePlayDatabase.SCHEMA_VERSION
        var current = 1
        while (current < targetVersion) {
            val next = VibePlayDatabase.MIGRATIONS
                .filter { it.startVersion == current && it.endVersion > current }
                .maxOfOrNull { it.endVersion }
            assertNotNull(
                "Missing Room Migration starting from schema v$current toward v$targetVersion",
                next,
            )
            current = next!!
        }
        assertEquals(targetVersion, current)
    }
}
