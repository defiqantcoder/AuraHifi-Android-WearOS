package com.vibeplay.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AndroidDacMonitorLookupTest {

    private fun candidate(
        id: String,
        productName: String?,
        type: OutputType,
    ) = AndroidDacMonitor.AudioDeviceCandidate(
        id = id,
        productName = productName,
        outputType = type,
        payload = id,
    )

    @Test
    fun exactAudioIdMatch_takesPrecedenceOverUsbDevices() {
        val audioMap = linkedMapOf(
            "audio:1" to candidate("audio:1", "Phone Speaker", OutputType.SPEAKER),
            "audio:2" to candidate("audio:2", "FiiO KA15", OutputType.USB_DAC),
        )
        val usbNames = linkedMapOf("usb:100" to "FiiO KA15")

        assertEquals(
            "audio:1",
            AndroidDacMonitor.resolveAudioDeviceForId("audio:1", audioMap, usbNames),
        )
    }

    @Test
    fun unknownAudioId_returnsNullInsteadOfFallingBackToUsbDac() {
        val audioMap = linkedMapOf(
            "audio:1" to candidate("audio:1", "Phone Speaker", OutputType.SPEAKER),
            "audio:2" to candidate("audio:2", "FiiO KA15", OutputType.USB_DAC),
        )
        val usbNames = linkedMapOf("usb:100" to "FiiO KA15")

        assertNull(AndroidDacMonitor.resolveAudioDeviceForId("audio:99", audioMap, usbNames))
        assertNull(AndroidDacMonitor.resolveAudioDeviceForId("usb:999", audioMap, usbNames))
    }

    @Test
    fun multipleUsbDacs_matchStrictlyByRequestedProductName() {
        val audioMap = linkedMapOf(
            "audio:10" to candidate("audio:10", "FiiO KA15", OutputType.USB_DAC),
            "audio:11" to candidate("audio:11", "Qudelix 5K", OutputType.USB_DAC),
        )
        val usbNames = linkedMapOf(
            "usb:1" to "FiiO KA15",
            "usb:2" to "Qudelix 5K",
            "usb:3" to "Unknown Dongle",
        )

        assertEquals("audio:10", AndroidDacMonitor.resolveAudioDeviceForId("usb:1", audioMap, usbNames))
        assertEquals("audio:11", AndroidDacMonitor.resolveAudioDeviceForId("usb:2", audioMap, usbNames))
        assertNull(AndroidDacMonitor.resolveAudioDeviceForId("usb:3", audioMap, usbNames))
    }

    @Test
    fun singleUsbDac_allowsUnambiguousFallbackWhenProductNamesDiffer() {
        val audioMap = linkedMapOf(
            "audio:1" to candidate("audio:1", "Phone Speaker", OutputType.SPEAKER),
            "audio:10" to candidate("audio:10", "USB-Audio - DAC", OutputType.USB_DAC),
        )
        val usbNames = linkedMapOf("usb:1" to "FiiO KA15")

        assertEquals("audio:10", AndroidDacMonitor.resolveAudioDeviceForId("usb:1", audioMap, usbNames))
    }
}
