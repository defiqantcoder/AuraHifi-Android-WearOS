package com.vibeplay.core.database

import androidx.sqlite.db.SimpleSQLiteQuery
import com.vibeplay.core.database.dao.LibraryDao
import com.vibeplay.core.model.SmartPlaylistQuery

interface SmartPlaylistEngine {
    fun parseNaturalLanguage(input: String): SmartPlaylistQuery
    suspend fun execute(query: SmartPlaylistQuery, limit: Int = 200, offset: Int = 0): List<String>
}

class RoomSmartPlaylistEngine(
    private val libraryDao: LibraryDao,
) : SmartPlaylistEngine {

    override fun parseNaturalLanguage(input: String): SmartPlaylistQuery {
        val lower = input.lowercase()
        val bpmRangeMatch = Regex("""(\d{2,3})\s*(?:-|to)\s*(\d{2,3})\s*bpm""").find(lower)
        val minBpmMatch = Regex("""(?:over|above|>=?)\s*(\d{2,3})\s*bpm""").find(lower)
        val maxBpmMatch = Regex("""(?:under|below|<=?)\s*(\d{2,3})\s*bpm""").find(lower)

        val minBpm = bpmRangeMatch?.groupValues?.get(1)?.toFloatOrNull()
            ?: minBpmMatch?.groupValues?.get(1)?.toFloatOrNull()
        val maxBpm = bpmRangeMatch?.groupValues?.get(2)?.toFloatOrNull()
            ?: maxBpmMatch?.groupValues?.get(1)?.toFloatOrNull()

        val scale = when {
            "minor" in lower -> "minor"
            "major" in lower -> "major"
            else -> null
        }

        val losslessOnly = "lossless" in lower || "flac" in lower || "hi-res" in lower
        val favoritesOnly = "favorite" in lower || "favourite" in lower

        return SmartPlaylistQuery(
            minBpm = minBpm,
            maxBpm = maxBpm,
            musicalScale = scale,
            losslessOnly = losslessOnly,
            favoritesOnly = favoritesOnly,
            sortBy = if (minBpm != null || maxBpm != null) "bpm" else "title",
            ascending = true,
        )
    }

    override suspend fun execute(
        query: SmartPlaylistQuery,
        limit: Int,
        offset: Int,
    ): List<String> {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<Any>()

        query.artist?.takeIf { it.isNotBlank() }?.let {
            clauses += "LOWER(ar.name) LIKE LOWER(?)"
            args += "%$it%"
        }
        query.album?.takeIf { it.isNotBlank() }?.let {
            clauses += "LOWER(al.title) LIKE LOWER(?)"
            args += "%$it%"
        }
        query.genre?.takeIf { it.isNotBlank() }?.let {
            clauses += "LOWER(t.genre) LIKE LOWER(?)"
            args += "%$it%"
        }
        query.minBpm?.let {
            clauses += "t.bpm >= ?"
            args += it
        }
        query.maxBpm?.let {
            clauses += "t.bpm <= ?"
            args += it
        }
        query.minDanceability?.let {
            clauses += "t.danceability >= ?"
            args += it
        }
        query.maxDanceability?.let {
            clauses += "t.danceability <= ?"
            args += it
        }
        query.minEnergy?.let {
            clauses += "t.energy >= ?"
            args += it
        }
        query.musicalKey?.takeIf { it.isNotBlank() }?.let {
            clauses += "UPPER(t.musical_key) = UPPER(?)"
            args += it
        }
        query.musicalScale?.takeIf { it.isNotBlank() }?.let {
            clauses += "LOWER(t.musical_scale) = LOWER(?)"
            args += it
        }
        query.camelotKey?.takeIf { it.isNotBlank() }?.let {
            clauses += "UPPER(t.camelot_key) = UPPER(?)"
            args += it
        }
        query.minPlayCount?.let {
            clauses += "t.play_count >= ?"
            args += it
        }
        if (query.losslessOnly) {
            clauses += "UPPER(COALESCE(t.codec, '')) IN ('FLAC', 'ALAC', 'WAV', 'AIFF', 'DSD', 'DSF', 'DFF')"
        }
        if (query.favoritesOnly) {
            clauses += "t.is_favorite = 1"
        }

        val whereSql = if (clauses.isEmpty()) "" else "WHERE ${clauses.joinToString(" AND ")}"
        val orderColumn = when (query.sortBy.lowercase()) {
            "artist" -> "ar.name COLLATE NOCASE"
            "album" -> "al.title COLLATE NOCASE"
            "bpm" -> "COALESCE(t.bpm, 0)"
            "danceability" -> "COALESCE(t.danceability, 0)"
            "added_at" -> "t.added_at"
            "play_count" -> "t.play_count"
            else -> "t.title COLLATE NOCASE"
        }
        val direction = if (query.ascending) "ASC" else "DESC"

        val sql = """
            SELECT t.id
            FROM tracks t
            INNER JOIN artists ar ON ar.id = t.artist_id
            INNER JOIN albums al ON al.id = t.album_id
            $whereSql
            ORDER BY $orderColumn $direction
            LIMIT ? OFFSET ?
        """.trimIndent()

        args += limit.coerceIn(1, 1000)
        args += offset.coerceAtLeast(0)

        return libraryDao.queryTrackIdsRaw(SimpleSQLiteQuery(sql, args.toTypedArray()))
    }
}
