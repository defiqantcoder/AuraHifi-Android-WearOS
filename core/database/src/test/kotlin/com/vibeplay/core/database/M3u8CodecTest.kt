package com.vibeplay.core.database

import com.vibeplay.core.database.entity.AlbumEntity
import com.vibeplay.core.database.entity.ArtistEntity
import com.vibeplay.core.database.entity.TrackEntity
import com.vibeplay.core.model.Track
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class M3u8CodecTest {

    private fun sampleTrack(
        id: String,
        uri: String,
        title: String,
        artistName: String = "",
        durationMs: Long = 215_400L,
    ) = Track(
        id = id,
        uri = uri,
        title = title,
        artistId = "art-1",
        artistName = artistName,
        albumId = "alb-1",
        albumTitle = "Test Album",
        durationMs = durationMs,
        addedAtMs = 1_000L,
    )

    @Test
    fun exportAndParse_roundTripPreservesDurationTitleAndLocation() {
        val tracks = listOf(
            sampleTrack(
                id = "t1",
                uri = "content://media/external/audio/101",
                title = "Midnight City",
                artistName = "M83",
                durationMs = 243_800L,
            ),
            sampleTrack(
                id = "t2",
                uri = "/storage/emulated/0/Music/Ambient/Drift.flac",
                title = "Drift",
                artistName = "",
                durationMs = 180_000L,
            ),
        )

        val exported = M3u8Codec.export(tracks)
        assertTrue(exported.startsWith("#EXTM3U"))

        val parsed = M3u8Codec.parse(exported)
        assertEquals(2, parsed.size)

        assertEquals(243, parsed[0].durationSeconds)
        assertEquals("M83 - Midnight City", parsed[0].displayTitle)
        assertEquals("content://media/external/audio/101", parsed[0].location)

        assertEquals(180, parsed[1].durationSeconds)
        assertEquals("Drift", parsed[1].displayTitle)
        assertEquals("/storage/emulated/0/Music/Ambient/Drift.flac", parsed[1].location)
    }

    @Test
    fun export_coercesNegativeDurationToZero() {
        val exported = M3u8Codec.export(
            listOf(sampleTrack(id = "t1", uri = "file:///a.flac", title = "A", durationMs = -5_000L)),
        )
        val parsed = M3u8Codec.parse(exported)
        assertEquals(1, parsed.size)
        assertEquals(0, parsed[0].durationSeconds)
    }

    @Test
    fun parse_ignoresCommentsBlankLinesAndPreservesCommasInTitle() {
        val raw = """
            #extm3u
            # Custom header comment
            #EXT-X-VERSION:3

            #extinf:195, Earth, Wind & Fire - September
            /music/september.flac

            # Standalone location without EXTINF
            /music/untagged.wav

            #EXTINF:bad_num, Fallback Duration
            /music/fallback.flac
        """.trimIndent()

        val parsed = M3u8Codec.parse(raw)
        assertEquals(3, parsed.size)

        assertEquals(195, parsed[0].durationSeconds)
        assertEquals("Earth, Wind & Fire - September", parsed[0].displayTitle)
        assertEquals("/music/september.flac", parsed[0].location)

        assertEquals(-1, parsed[1].durationSeconds)
        assertEquals("", parsed[1].displayTitle)
        assertEquals("/music/untagged.wav", parsed[1].location)

        assertEquals(-1, parsed[2].durationSeconds)
        assertEquals("Fallback Duration", parsed[2].displayTitle)
        assertEquals("/music/fallback.flac", parsed[2].location)
    }

    @Test
    fun playlistManager_importAndExportResolvesExactUriAndFilenameFallback() = runTest {
        val libraryDao = FakeLibraryDao()
        val playlistDao = FakePlaylistDao(trackProvider = { libraryDao.tracks })
        val manager = PlaylistManager(playlistDao = playlistDao, libraryDao = libraryDao)

        libraryDao.upsertArtists(listOf(ArtistEntity(id = "a1", name = "Daft Punk")))
        libraryDao.upsertAlbums(listOf(AlbumEntity(id = "al1", title = "Discovery", artistId = "a1")))
        libraryDao.upsertTracks(
            listOf(
                TrackEntity(
                    id = "t1",
                    uri = "content://vibeplay/tree/music/01_One_More_Time.flac",
                    title = "One More Time",
                    artistId = "a1",
                    albumId = "al1",
                    durationMs = 320_000L,
                    addedAtMs = 1L,
                ),
                TrackEntity(
                    id = "t2",
                    uri = "content://vibeplay/tree/music/02_Aerodynamic.flac",
                    title = "Aerodynamic",
                    artistId = "a1",
                    albumId = "al1",
                    durationMs = 212_000L,
                    addedAtMs = 2L,
                ),
            ),
        )

        val m3u8Input = """
            #EXTM3U
            #EXTINF:320,Daft Punk - One More Time
            content://vibeplay/tree/music/01_One_More_Time.flac
            #EXTINF:212,Daft Punk - Aerodynamic
            /sdcard/Downloads/02_aerodynamic.flac
            #EXTINF:100,Missing Track
            /sdcard/Music/does_not_exist.flac
        """.trimIndent()

        val importedId = manager.importPlaylistFromM3u8("Imported Mix", m3u8Input)
        val importedTracks = playlistDao.getPlaylistTracksOnce(importedId)
        assertEquals(listOf("t1", "t2"), importedTracks.map { it.id })

        val exported = manager.exportPlaylistToM3u8(importedId)
        val reparsed = M3u8Codec.parse(exported)
        assertEquals(2, reparsed.size)
        assertEquals("Daft Punk - One More Time", reparsed[0].displayTitle)
        assertEquals("content://vibeplay/tree/music/01_One_More_Time.flac", reparsed[0].location)
        assertEquals("Daft Punk - Aerodynamic", reparsed[1].displayTitle)
        assertEquals("content://vibeplay/tree/music/02_Aerodynamic.flac", reparsed[1].location)
    }
}
