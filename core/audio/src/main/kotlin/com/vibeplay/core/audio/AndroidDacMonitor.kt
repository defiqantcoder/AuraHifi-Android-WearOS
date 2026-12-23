package com.vibeplay.core.audio

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import androidx.core.content.ContextCompat
import com.vibeplay.core.model.AudioOutputDefaults
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Read-only view of an active direct USB UAC2 session, decoupled from Android's [UsbDeviceConnection]
 * so PCM bridge routing can be unit-tested on the JVM.
 */
interface DirectUsbSession {
    val deviceId: String
    val deviceName: String
    val nativeSessionHandle: Long
    val sampleRateHz: Int
    val bitDepth: Int
}

/**
 * Holds a live [UsbDeviceConnection] alongside its native `:native:uac2-transport` session handle.
 * The Kotlin [UsbDeviceConnection] MUST remain open until native URB teardown finishes.
 */
data class ActiveUsbDirectSession(
    override val deviceId: String,
    override val deviceName: String,
    val connection: UsbDeviceConnection,
    override val nativeSessionHandle: Long,
    override val sampleRateHz: Int,
    override val bitDepth: Int,
) : DirectUsbSession

/**
 * Production Android implementation of [DacMonitor] bridging `AudioManager` + `UsbManager`.
 *
 * Key USB host guarantees:
 * 1. Requests USB permission using a mutable [PendingIntent] on Android 12+ (`FLAG_MUTABLE`).
 * 2. Opens [UsbDeviceConnection] and duplicates the FD via `ParcelFileDescriptor.dup()`
 *    WITHOUT calling `claimInterface()` in Kotlin first so Rust `usbfs` can detach/claim cleanly.
 * 3. Keeps [UsbDeviceConnection] alive until [closeDirectUsbSession] finishes native teardown.
 */
class AndroidDacMonitor(
    private val context: Context,
    private val onOutputDisconnected: (reason: String) -> Unit = {},
) : DacMonitor {

    internal data class AudioDeviceCandidate<T>(
        val id: String,
        val productName: String?,
        val outputType: OutputType?,
        val payload: T,
    )

    companion object {
        const val ACTION_USB_PERMISSION = "com.vibeplay.aurahifi.USB_PERMISSION"
        private val DEFAULT_UAC2_RATES = listOf(44_100, 48_000, 88_200, 96_000, 176_400, 192_000, 384_000)

        /**
         * Resolves the Android `AudioDeviceInfo` strictly scoped to [deviceId]:
         * 1. Exact ID match in [audioDevices] first (e.g. `audio:12`).
         * 2. If [deviceId] is a known `usb:<id>` entry in [usbProductNamesById], match a USB
         *    audio output with the same product name; only fall back to a USB audio output when
         *    there is unambiguously a single USB device in both maps.
         * 3. Never fall back to an unrelated USB DAC when [deviceId] is unknown or non-USB.
         */
        internal fun <T> resolveAudioDeviceForId(
            deviceId: String,
            audioDevices: Map<String, AudioDeviceCandidate<T>>,
            usbProductNamesById: Map<String, String?>,
        ): T? {
            audioDevices[deviceId]?.let { return it.payload }

            if (!usbProductNamesById.containsKey(deviceId)) return null

            val usbCandidates = audioDevices.values.filter { it.outputType == OutputType.USB_DAC }
            if (usbCandidates.isEmpty()) return null

            val requestedName = usbProductNamesById[deviceId]?.trim()?.takeIf { it.isNotEmpty() }
            if (requestedName != null) {
                usbCandidates.firstOrNull {
                    it.productName?.trim()?.equals(requestedName, ignoreCase = true) == true
                }?.let { return it.payload }
            }

            return if (usbProductNamesById.size == 1 && usbCandidates.size == 1) {
                usbCandidates.single().payload
            } else {
                null
            }
        }
    }

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val usbManager = appContext.getSystemService(Context.USB_SERVICE) as UsbManager

    private val _devices = MutableStateFlow<List<DacDevice>>(emptyList())
    override val devices: StateFlow<List<DacDevice>> = _devices.asStateFlow()

    private val _activeDevice = MutableStateFlow<DacDevice?>(null)
    override val activeDevice: StateFlow<DacDevice?> = _activeDevice.asStateFlow()

    private val usbDeviceMap = LinkedHashMap<String, UsbDevice>()
    private val audioDeviceInfoMap = LinkedHashMap<String, AudioDeviceInfo>()

    @Volatile
    private var activeDirectSession: ActiveUsbDirectSession? = null

    private var registered = false

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            refresh()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            val removedIds = removedDevices.map { "audio:${it.id}" }.toSet()
            val currentActive = _activeDevice.value
            refresh()
            if (currentActive != null && currentActive.id in removedIds) {
                onOutputDisconnected("Audio device disconnected: ${currentActive.name}")
            }
        }
    }

    private val hardwareReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_USB_PERMISSION -> {
                    refresh()
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    refresh()
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val detached = getUsbDeviceExtra(intent)
                    val detachedId = detached?.let { usbId(it) }
                    if (detachedId != null && activeDirectSession?.deviceId == detachedId) {
                        closeDirectUsbSession()
                        onOutputDisconnected("USB DAC detached: ${detached.productName ?: detached.deviceName}")
                    } else if (detachedId != null && _activeDevice.value?.id == detachedId) {
                        onOutputDisconnected("USB DAC detached: ${detached.productName ?: detached.deviceName}")
                    }
                    refresh()
                }
                AudioManager.ACTION_AUDIO_BECOMING_NOISY -> {
                    onOutputDisconnected("Headphones or audio output disconnected")
                }
            }
        }
    }

    fun startMonitoring() {
        if (registered) return
        registered = true
        audioManager.registerAudioDeviceCallback(audioDeviceCallback, Handler(Looper.getMainLooper()))

        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        }
        ContextCompat.registerReceiver(
            appContext,
            hardwareReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        refresh()
    }

    fun stopMonitoring() {
        if (!registered) return
        registered = false
        closeDirectUsbSession()
        runCatching { audioManager.unregisterAudioDeviceCallback(audioDeviceCallback) }
        runCatching { appContext.unregisterReceiver(hardwareReceiver) }
    }

    override fun refresh() {
        usbDeviceMap.clear()
        audioDeviceInfoMap.clear()
        val discovered = mutableListOf<DacDevice>()

        // 1. Inspect direct USB Audio Class devices via UsbManager
        usbManager.deviceList.values
            .filter { isUsbAudioDevice(it) }
            .forEach { usb ->
                val id = usbId(usb)
                usbDeviceMap[id] = usb
                val vidPid = "%04X:%04X".format(usb.vendorId, usb.productId)
                discovered += DacDevice(
                    id = id,
                    name = usb.productName?.takeIf { it.isNotBlank() } ?: "USB DAC ($vidPid)",
                    type = OutputType.USB_DAC,
                    supportedSampleRatesHz = DEFAULT_UAC2_RATES,
                    supportsExclusiveMode = true,
                    isUsbPermissionGranted = usbManager.hasPermission(usb),
                    vendorName = usb.manufacturerName,
                    usbVidPid = vidPid,
                    supportedBitDepths = listOf(16, 24, 32),
                    supportsHardwareVolume = true,
                )
            }

        // 2. Inspect Android AudioManager output devices
        audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).forEach { info ->
            val outputType = mapAudioDeviceType(info.type) ?: return@forEach
            val id = "audio:${info.id}"
            audioDeviceInfoMap[id] = info
            val rates = info.sampleRates.toList().ifEmpty { listOf(48_000) }
            val name = info.productName?.toString()?.takeIf { it.isNotBlank() }
                ?: defaultOutputName(outputType)

            // Avoid duplicating a USB DAC already surfaced by UsbManager if names match
            val duplicateUsb = outputType == OutputType.USB_DAC && discovered.any {
                it.type == OutputType.USB_DAC && it.name.equals(name, ignoreCase = true)
            }
            if (!duplicateUsb) {
                discovered += DacDevice(
                    id = id,
                    name = name,
                    type = outputType,
                    supportedSampleRatesHz = rates,
                    supportsExclusiveMode = outputType == OutputType.USB_DAC,
                    isUsbPermissionGranted = false,
                )
            }
        }

        _devices.value = discovered

        val previous = _activeDevice.value
        val nextActive = when {
            previous != null && discovered.any { it.id == previous.id } ->
                discovered.first { it.id == previous.id }
            discovered.any { it.type == OutputType.USB_DAC } ->
                discovered.first { it.type == OutputType.USB_DAC }
            discovered.any { it.type == OutputType.WIRED_HEADSET } ->
                discovered.first { it.type == OutputType.WIRED_HEADSET }
            discovered.any { it.type == OutputType.BLUETOOTH } ->
                discovered.first { it.type == OutputType.BLUETOOTH }
            else -> discovered.firstOrNull()
        }
        _activeDevice.value = nextActive
    }

    fun selectActiveDevice(deviceId: String): DacDevice? {
        val target = _devices.value.firstOrNull { it.id == deviceId } ?: return null
        _activeDevice.value = target
        return target
    }

    fun findAudioDeviceInfo(deviceId: String): AudioDeviceInfo? {
        val candidates = audioDeviceInfoMap.mapValues { (id, info) ->
            AudioDeviceCandidate(
                id = id,
                productName = info.productName?.toString(),
                outputType = mapAudioDeviceType(info.type),
                payload = info,
            )
        }
        val usbNames = usbDeviceMap.mapValues { (_, usb) -> usb.productName }
        return resolveAudioDeviceForId(
            deviceId = deviceId,
            audioDevices = candidates,
            usbProductNamesById = usbNames,
        )
    }

    override fun requestUsbPermission(deviceId: String) {
        val usbDevice = usbDeviceMap[deviceId] ?: return
        if (usbManager.hasPermission(usbDevice)) {
            refresh()
            return
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val intent = Intent(ACTION_USB_PERMISSION).apply {
            setPackage(appContext.packageName)
        }
        val pendingIntent = PendingIntent.getBroadcast(appContext, usbDevice.deviceId, intent, flags)
        usbManager.requestPermission(usbDevice, pendingIntent)
    }

    /**
     * Opens a direct UAC2 native session for [deviceId] using a duplicated FD WITHOUT calling
     * `UsbDeviceConnection.claimInterface()` in Kotlin.
     */
    @Synchronized
    fun openDirectUsbSession(
        deviceId: String,
        sampleRateHz: Int,
        bitDepth: Int,
    ): ActiveUsbDirectSession? {
        val usbDevice = usbDeviceMap[deviceId] ?: return null
        if (!usbManager.hasPermission(usbDevice)) {
            requestUsbPermission(deviceId)
            return null
        }

        // Reuse if already open at identical rate/bit depth
        activeDirectSession?.let { existing ->
            if (existing.deviceId == deviceId &&
                existing.sampleRateHz == sampleRateHz &&
                existing.bitDepth == bitDepth
            ) {
                return existing
            }
            closeDirectUsbSession()
        }

        val connection = usbManager.openDevice(usbDevice) ?: return null
        // IMPORTANT: Do NOT call connection.claimInterface() in Kotlin.
        // Duplicate the underlying FD so Rust usbfs owns its own descriptor cleanly while
        // Kotlin retains `connection` open until native teardown finishes.
        val dupFd = runCatching {
            ParcelFileDescriptor.fromFd(connection.fileDescriptor).detachFd()
        }.getOrElse {
            connection.close()
            return null
        }

        val nativeHandle = NativeUac2Bridge.openSession(dupFd, sampleRateHz, bitDepth)
        if (nativeHandle <= 0L) {
            runCatching { ParcelFileDescriptor.adoptFd(dupFd).close() }
            connection.close()
            return null
        }

        // Enforce safe startup attenuation floor (-40 dB) before audio starts
        NativeUac2Bridge.setVolumeDb(nativeHandle, -40.0f)

        val session = ActiveUsbDirectSession(
            deviceId = deviceId,
            deviceName = usbDevice.productName ?: "USB DAC",
            connection = connection,
            nativeSessionHandle = nativeHandle,
            sampleRateHz = sampleRateHz,
            bitDepth = bitDepth,
        )
        activeDirectSession = session
        return session
    }

    fun currentDirectSession(): ActiveUsbDirectSession? = activeDirectSession

    /**
     * Tears down native UAC2 URBs FIRST, and only THEN closes Kotlin's [UsbDeviceConnection].
     */
    @Synchronized
    fun closeDirectUsbSession() {
        val session = activeDirectSession ?: return
        activeDirectSession = null
        runCatching { NativeUac2Bridge.closeSession(session.nativeSessionHandle) }
        runCatching { session.connection.close() }
    }

    private fun isUsbAudioDevice(device: UsbDevice): Boolean {
        if (device.deviceClass == UsbConstants.USB_CLASS_AUDIO) return true
        for (i in 0 until device.interfaceCount) {
            if (device.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_AUDIO) {
                return true
            }
        }
        return false
    }

    private fun usbId(device: UsbDevice): String = "usb:${device.deviceId}"

    private fun mapAudioDeviceType(type: Int): OutputType? = when (type) {
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_ACCESSORY,
        -> OutputType.USB_DAC
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_LINE_ANALOG,
        AudioDeviceInfo.TYPE_LINE_DIGITAL,
        -> OutputType.WIRED_HEADSET
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER,
        -> OutputType.BLUETOOTH
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> OutputType.SPEAKER
        else -> null
    }

    private fun defaultOutputName(type: OutputType): String = when (type) {
        OutputType.USB_DAC -> AudioOutputDefaults.USB_AUDIO_DAC
        OutputType.WIRED_HEADSET -> AudioOutputDefaults.WIRED_HEADPHONES
        OutputType.BLUETOOTH -> AudioOutputDefaults.BLUETOOTH_AUDIO
        OutputType.SPEAKER -> AudioOutputDefaults.PHONE_SPEAKER
    }

    @Suppress("DEPRECATION")
    private fun getUsbDeviceExtra(intent: Intent): UsbDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }
}
