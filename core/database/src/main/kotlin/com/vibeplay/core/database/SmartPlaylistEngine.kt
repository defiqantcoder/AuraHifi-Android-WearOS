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
        val raw = input.trim()
        val lower = raw.lowercase()

        // BPM parsing: supports ranges ("115-128 bpm", "between 110 and 130"), bounds, and "around 120"
        val bpmRangeMatch = Regex("""(\d{2,3})\s*(?:-|to|and)\s*(\d{2,3})\s*(?:bpm)?""").find(lower)
        val betweenRangeMatch = Regex("""between\s+(\d{2,3})\s+(?:and|to|-)\s+(\d{2,3})""").find(lower)
        val minBpmMatch = Regex("""(?:over|above|faster\s+than|at\s+least|>=?)\s*(\d{2,3})\s*(?:bpm)?""").find(lower)
        val maxBpmMatch = Regex("""(?:under|below|slower\s+than|up\s+to|<=?)\s*(\d{2,3})\s*(?:bpm)?""").find(lower)
        val aroundBpmMatch = Regex("""(?:around|near|about|~)\s*(\d{2,3})\s*(?:bpm)?""").find(lower)

        val rangeMatch = betweenRangeMatch ?: bpmRangeMatch?.takeIf {
            val a = it.groupValues[1].toIntOrNull() ?: 0
            val b = it.groupValues[2].toIntOrNull() ?: 0
            a in 40..240 && b in 40..240 && a < b
        }

        val minBpm = rangeMatch?.groupValues?.get(1)?.toFloatOrNull()
            ?: aroundBpmMatch?.groupValues?.get(1)?.toFloatOrNull()?.let { (it - 8f).coerceAtLeast(40f) }
            ?: minBpmMatch?.groupValues?.get(1)?.toFloatOrNull()?.takeIf { it in 40f..240f }
            ?: if ("fast" in lower || "upbeat" in lower || "workout" in lower) 125f else null

        val maxBpm = rangeMatch?.groupValues?.get(2)?.toFloatOrNull()
            ?: aroundBpmMatch?.groupValues?.get(1)?.toFloatOrNull()?.let { (it + 8f).coerceAtMost(240f) }
            ?: maxBpmMatch?.groupValues?.get(1)?.toFloatOrNull()?.takeIf { it in 40f..240f }
            ?: if ("slow" in lower || "chill" in lower || "relax" in lower || "sleep" in lower || "calm" in lower) 105f else null

        val scale = when {
            Regex("""\bminor\b""").containsMatchIn(lower) -> "minor"
            Regex("""\bmajor\b""").containsMatchIn(lower) -> "major"
            else -> null
        }

        val camelotMatch = Regex("""\b(1[0-2]|[1-9])([ab])\b""").find(lower)
        val camelotKey = camelotMatch?.let { "${it.groupValues[1]}${it.groupValues[2].uppercase()}" }

        val keyMatch = Regex("""\bkey\s+(?:of\s+)?([a-g][#b]?)\b""").find(lower)
            ?: Regex("""\b([a-g][#b]?)\s+(?:minor|major)\b""").find(lower)
        val musicalKey = keyMatch?.groupValues?.get(1)?.uppercase()

        val genre = KNOWN_GENRES.firstOrNull { g ->
            Regex("""\b${Regex.escape(g)}\b""").containsMatchIn(lower)
        }?.let { g ->
            when (g) {
                "hip-hop" -> "hip hop"
                "lofi" -> "lo-fi"
                "rnb" -> "r&b"
                "dnb" -> "drum and bass"
                else -> g
            }
        }

        val artistMatch = Regex(
            """\bby\s+([a-z0-9 '&.\-]+?)(?=,|;|\s+(?:with|over|under|above|below|in|from|lossless|flac|alac|wav|dsd|hi-res|hires|24-bit|favorites?|favourites?|liked|loved|most|frequently|heavy|minor|major|key|around|between|bpm|fast|slow|chill|calm|energetic|danceable|groovy|club|party|[a-g][#b]?\s+(?:minor|major)|1[0-2][ab]|[1-9][ab]|\d{2,3}\s*(?:-|to|bpm))\b|$)""",
        ).find(lower)
        val artist = artistMatch?.groupValues?.get(1)?.trim()?.takeIf { it.length >= 2 }

        val minPlaysMatch = Regex("""(?:over|above|at\s+least|>=?)\s*(\d{1,3})\s*plays?\b""").find(lower)
        val minPlayCount = minPlaysMatch?.groupValues?.get(1)?.toIntOrNull()
            ?: if ("most played" in lower || "frequently played" in lower || "heavy rotation" in lower) 3 else null

        val minEnergy = if ("high energy" in lower || "energetic" in lower || "intense" in lower) 0.7f else null
        val minDanceability = if ("danceable" in lower || "groovy" in lower || "club" in lower || "party" in lower) 0.65f else null

        val losslessOnly = "lossless" in lower || "flac" in lower || "alac" in lower ||
            "wav" in lower || "dsd" in lower || "hi-res" in lower || "hires" in lower || "24-bit" in lower
        val favoritesOnly = "favorite" in lower || "favourite" in lower ||
            "liked" in lower || "loved" in lower

        val sortBy = when {
            "most played" in lower || "top played" in lower || minPlayCount != null -> "play_count"
            "recent" in lower || "newest" in lower || "latest" in lower -> "added_at"
            minBpm != null || maxBpm != null -> "bpm"
            minDanceability != null -> "danceability"
            else -> "title"
        }
        val ascending = sortBy != "play_count" && sortBy != "added_at"

        return SmartPlaylistQuery(
            artist = artist,
            genre = genre,
            minBpm = minBpm,
            maxBpm = maxBpm,
            minDanceability = minDanceability,
            minEnergy = minEnergy,
            musicalKey = musicalKey,
            musicalScale = scale,
            camelotKey = camelotKey,
            minPlayCount = minPlayCount,
            losslessOnly = losslessOnly,
            favoritesOnly = favoritesOnly,
            sortBy = sortBy,
            ascending = ascending,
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
            clauses += "LOWER(COALESCE(ar.name, '')) LIKE LOWER(?)"
            args += "%$it%"
        }
        query.album?.takeIf { it.isNotBlank() }?.let {
            clauses += "LOWER(COALESCE(al.title, '')) LIKE LOWER(?)"
            args += "%$it%"
        }
        query.genre?.takeIf { it.isNotBlank() }?.let {
            clauses += "LOWER(COALESCE(t.genre, '')) LIKE LOWER(?)"
            args += "%$it%"
        }
        // Only apply numeric acoustic bounds when actively narrowed so unanalyzed NULL rows match default queries.
        query.minBpm?.takeIf { it > 0f }?.let {
            clauses += "t.bpm IS NOT NULL AND t.bpm >= ?"
            args += it
        }
        query.maxBpm?.takeIf { it in 1f..299f }?.let {
            clauses += "t.bpm IS NOT NULL AND t.bpm <= ?"
            args += it
        }
        query.minDanceability?.takeIf { it > 0f }?.let {
            clauses += "t.danceability IS NOT NULL AND t.danceability >= ?"
            args += it
        }
        query.maxDanceability?.takeIf { it in 0.01f..0.99f }?.let {
            clauses += "t.danceability IS NOT NULL AND t.danceability <= ?"
            args += it
        }
        query.minEnergy?.takeIf { it > 0f }?.let {
            clauses += "t.energy IS NOT NULL AND t.energy >= ?"
            args += it
        }
        query.musicalKey?.takeIf { it.isNotBlank() }?.let {
            clauses += "UPPER(COALESCE(t.musical_key, '')) = UPPER(?)"
            args += it
        }
        query.musicalScale?.takeIf { it.isNotBlank() }?.let {
            clauses += "LOWER(COALESCE(t.musical_scale, '')) = LOWER(?)"
            args += it
        }
        query.camelotKey?.takeIf { it.isNotBlank() }?.let {
            clauses += "UPPER(COALESCE(t.camelot_key, '')) = UPPER(?)"
            args += it
        }
        query.minPlayCount?.takeIf { it > 0 }?.let {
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
            "artist" -> "COALESCE(ar.name, '') COLLATE NOCASE"
            "album" -> "COALESCE(al.title, '') COLLATE NOCASE"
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
            LEFT JOIN artists ar ON ar.id = t.artist_id
            LEFT JOIN albums al ON al.id = t.album_id
            $whereSql
            ORDER BY $orderColumn $direction
            LIMIT ? OFFSET ?
        """.trimIndent()

        args += limit.coerceIn(1, 1000)
        args += offset.coerceAtLeast(0)

        return libraryDao.queryTrackIdsRaw(SimpleSQLiteQuery(sql, args.toTypedArray()))
    }

    companion object {
        private val KNOWN_GENRES = listOf(
            "drum and bass", "hip hop", "hip-hop", "electronic", "classical",
            "soundtrack", "synthwave", "ambient", "dubstep", "techno", "trance",
            "country", "reggae", "indie", "metal", "house", "blues", "jazz",
            "rock", "folk", "soul", "funk", "lo-fi", "lofi", "r&b", "rnb", "edm", "pop",
        )
    }
}
