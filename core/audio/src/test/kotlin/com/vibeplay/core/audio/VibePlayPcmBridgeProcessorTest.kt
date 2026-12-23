package com.vibeplay.core.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(UnstableApi::class)
class VibePlayPcmBridgeProcessorTest {

    private data class FakeDirectUsbSession(
        override val deviceId: String = "usb:1",
        override val deviceName: String = "Test USB DAC",
        override val nativeSessionHandle: Long = 99L,
        override val sampleRateHz: Int = 48_000,
        override val bitDepth: Int = 16,
    ) : DirectUsbSession

    private class FakeGainAddon(
        override var isEnabled: Boolean,
        private val gain: Float = 0.5f,
    ) : AudioDspAddon {
        override val id: String = "fake.gain"
        override val displayName: String = "Fake Gain"
        override fun configure(sampleRateHz: Int, channelCount: Int) = Unit
        override fun processInterleavedF32(interleaved: FloatArray, frameCount: Int) {
            val count = (frameCount * 2).coerceAtMost(interleaved.size)
            for (i in 0 until count) {
                interleaved[i] *= gain
            }
        }
        override fun reset() = Unit
    }

    private fun pcm16Buffer(vararg samples: Short): ByteBuffer {
        val buf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { buf.putShort(it) }
        buf.flip()
        return buf
    }

    private fun readAllBytes(buffer: ByteBuffer): ByteArray {
        val out = ByteArray(buffer.remaining())
        buffer.get(out)
        return out
    }

    @Test
    fun whenDirectUsbfsDisabled_doesNotWriteToUsbAndDoesNotZeroAudioTrackOutput() {
        var usbWrites = 0
        val staleSession = FakeDirectUsbSession()
        val processor = VibePlayPcmBridgeProcessor(
            activeDspAddons = { emptyList() },
            replayGainLinear = { 1.0f },
            isDirectUsbfsEnabled = { false },
            directUsbSessionProvider = { staleSession },
            directUsbWriter = { _, _, len ->
                usbWrites++
                len
            },
        )
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()

        val input = pcm16Buffer(1000, -1000, 12_000, -12_000)
        val expected = input.array().copyOf()
        processor.queueInput(input)

        val output = readAllBytes(processor.output)
        assertEquals(0, usbWrites)
        assertArrayEquals(expected, output)
    }

    @Test
    fun whenDirectUsbfsEnabledAndSessionLive_writesToUsbAndZeroesAudioTrackOutput() {
        var usbWrites = 0
        var writtenBytes = 0
        val liveSession = FakeDirectUsbSession(bitDepth = 16)
        val processor = VibePlayPcmBridgeProcessor(
            activeDspAddons = { emptyList() },
            replayGainLinear = { 1.0f },
            isDirectUsbfsEnabled = { true },
            directUsbSessionProvider = { liveSession },
            directUsbWriter = { _, _, len ->
                usbWrites++
                writtenBytes += len
                len
            },
        )
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()

        val input = pcm16Buffer(4000, -4000, 8000, -8000)
        processor.queueInput(input)

        val output = readAllBytes(processor.output)
        assertEquals(1, usbWrites)
        assertEquals(8, writtenBytes)
        assertArrayEquals(ByteArray(8), output)
    }

    @Test
    fun togglingDspOrDisablingDirectUsbfs_neverLeavesAudioTrackSilentlyZeroed() {
        var directUsbfsEnabled = true
        var liveSession: DirectUsbSession? = FakeDirectUsbSession(bitDepth = 16)
        val dspAddon = FakeGainAddon(isEnabled = false, gain = 0.5f)
        var usbWrites = 0

        val processor = VibePlayPcmBridgeProcessor(
            activeDspAddons = { listOf(dspAddon) },
            replayGainLinear = { 1.0f },
            isDirectUsbfsEnabled = { directUsbfsEnabled },
            directUsbSessionProvider = { liveSession },
            directUsbWriter = { _, _, len ->
                usbWrites++
                len
            },
        )
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()

        // 1. Direct USB active -> writes to USB and zeroes AudioTrack
        processor.queueInput(pcm16Buffer(8000, -8000, 4000, -4000))
        assertArrayEquals(ByteArray(8), readAllBytes(processor.output))
        assertEquals(1, usbWrites)

        // 2. Disable experimentalDirectUsbfs (even before session reference clears) -> AudioTrack resumes non-zero
        directUsbfsEnabled = false
        val passthroughIn = pcm16Buffer(8000, -8000, 4000, -4000)
        val expectedPassthrough = passthroughIn.array().copyOf()
        processor.queueInput(passthroughIn)
        assertArrayEquals(expectedPassthrough, readAllBytes(processor.output))
        assertEquals(1, usbWrites)

        // 3. Toggle DSP ON while directUsbfs is disabled -> AudioTrack receives processed non-zero PCM
        dspAddon.isEnabled = true
        processor.queueInput(pcm16Buffer(8000, -8000, 4000, -4000))
        val dspOut = readAllBytes(processor.output)
        assertEquals(1, usbWrites)
        assertTrue("Expected non-zero processed PCM on AudioTrack", dspOut.any { it.toInt() != 0 })

        // 4. Toggle DSP OFF and re-enable directUsbfs with NO live session -> AudioTrack still receives non-zero PCM
        dspAddon.isEnabled = false
        directUsbfsEnabled = true
        liveSession = null
        val noSessionIn = pcm16Buffer(6000, -6000, 3000, -3000)
        val expectedNoSession = noSessionIn.array().copyOf()
        processor.queueInput(noSessionIn)
        assertArrayEquals(expectedNoSession, readAllBytes(processor.output))
        assertEquals(1, usbWrites)
    }
}
