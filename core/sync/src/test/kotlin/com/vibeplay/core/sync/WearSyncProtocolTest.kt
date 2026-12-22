package com.vibeplay.core.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearSyncProtocolTest {

    @Test
    fun libraryPageRoundTripsCleanly() {
        val req = LibraryPageRequest(
            type = BrowseType.SONGS,
            parentId = "al1",
            offset = 10,
            limit = 25,
            query = "flac",
        )
        val decodedReq = WearSyncCodec.decodeOrNull<LibraryPageRequest>(WearSyncCodec.encode(req))
        assertEquals(req, decodedReq)

        val resp = LibraryPageResponse(
            items = listOf(
                WearBrowseItem(
                    id = "t1",
                    type = BrowseType.SONGS,
                    title = "Test Song",
                    subtitle = "Test Artist",
                    isPlayable = true,
                    badgeText = "FLAC · 24/96",
                ),
            ),
            totalCount = 1,
        )
        val decodedResp = WearSyncCodec.decodeOrNull<LibraryPageResponse>(WearSyncCodec.encode(resp))
        assertNotNull(decodedResp)
        assertEquals(1, decodedResp!!.items.size)
        assertEquals("FLAC · 24/96", decodedResp.items.first().badgeText)
    }

    @Test
    fun playbackAndTransportAndOutputPayloadsRoundTrip() {
        val state = WearPlaybackState(
            trackId = "t1",
            title = "Midnight Test",
            artist = "Aura",
            isPlaying = true,
            positionMs = 45_000L,
            durationMs = 240_000L,
            activeOutputName = "FiiO KA15",
            formatBadge = "24/96 · KA15",
            isBitPerfect = true,
            isConnected = true,
        )
        assertEquals(state, WearSyncCodec.decodeOrNull<WearPlaybackState>(WearSyncCodec.encode(state)))

        val playReq = PlayItemRequest(BrowseType.PLAYLISTS, "pl1", shuffle = true)
        assertEquals(playReq, WearSyncCodec.decodeOrNull<PlayItemRequest>(WearSyncCodec.encode(playReq)))

        val txReq = TransportRequest(TransportAction.SEEK, seekPositionMs = 12_345L)
        assertEquals(txReq, WearSyncCodec.decodeOrNull<TransportRequest>(WearSyncCodec.encode(txReq)))

        val devices = OutputDevicesResponse(
            listOf(WearOutputDevice("usb:1", "FiiO KA15", "USB_DAC", isActive = true)),
        )
        val decodedDevices = WearSyncCodec.decodeOrNull<OutputDevicesResponse>(WearSyncCodec.encode(devices))
        assertTrue(decodedDevices?.devices?.firstOrNull()?.isActive == true)
    }

    @Test
    fun corruptBytesReturnNullSafely() {
        assertNull(WearSyncCodec.decodeOrNull<WearPlaybackState>(ByteArray(0)))
        assertNull(WearSyncCodec.decodeOrNull<WearPlaybackState>("{bad-json".toByteArray()))
    }
}
