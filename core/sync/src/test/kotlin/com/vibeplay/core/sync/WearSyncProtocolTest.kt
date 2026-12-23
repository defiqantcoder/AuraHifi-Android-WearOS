package com.vibeplay.core.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun decodePlaybackStateResponse_treatsNullEmptyOrCorruptAsDisconnected() {
        assertFalse(DataLayerWearSyncClient.decodePlaybackStateResponse(null).isConnected)
        assertFalse(DataLayerWearSyncClient.decodePlaybackStateResponse(ByteArray(0)).isConnected)
        assertFalse(DataLayerWearSyncClient.decodePlaybackStateResponse("{bad-json".toByteArray()).isConnected)

        val valid = WearPlaybackState(
            trackId = "t9",
            title = "Connected Track",
            isPlaying = true,
            isConnected = false,
        )
        val decoded = DataLayerWearSyncClient.decodePlaybackStateResponse(WearSyncCodec.encode(valid))
        assertTrue(decoded.isConnected)
        assertEquals("t9", decoded.trackId)
    }

    @Test
    fun compactThumbnailFieldsRoundTripWithinDataLayerBudget() {
        val tinyThumb = "AQIDBA==" // 4-byte sample base64
        val state = WearPlaybackState(
            trackId = "t1",
            title = "Thumb Song",
            artist = "Aura",
            isPlaying = true,
            isConnected = true,
            thumbnailB64 = tinyThumb,
        )
        val encodedState = WearSyncCodec.encode(state)
        assertTrue(encodedState.size < 16 * 1024)
        assertEquals(tinyThumb, WearSyncCodec.decodeOrNull<WearPlaybackState>(encodedState)?.thumbnailB64)

        val items = List(DataLayerWearSyncClient.MAX_BROWSE_THUMBS_PER_PAGE) { i ->
            WearBrowseItem(
                id = "al$i",
                type = BrowseType.ALBUMS,
                title = "Album $i",
                subtitle = "Artist $i",
                isPlayable = false,
                thumbnailB64 = tinyThumb,
            )
        }
        val encodedPage = WearSyncCodec.encode(LibraryPageResponse(items, items.size))
        assertTrue("Encoded page must stay well under Wear 100 KB Data Layer cap", encodedPage.size < 64 * 1024)
        assertEquals(tinyThumb, WearSyncCodec.decodeOrNull<LibraryPageResponse>(encodedPage)?.items?.first()?.thumbnailB64)
    }
}
