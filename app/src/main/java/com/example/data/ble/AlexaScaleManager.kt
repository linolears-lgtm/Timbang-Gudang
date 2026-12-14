package com.example.data.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.domain.BleConnectionStatus
import com.example.domain.BleDiscoveredDevice
import com.example.domain.BleReading
import com.example.domain.BleScaleUuids
import com.example.domain.MacAddressUtils
import com.example.domain.SavedScale
import com.example.domain.ScaleDivisorMode
import com.example.domain.UniversalScaleStreamBuffer
import com.example.domain.UniversalWeightParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

data class BleRuntimeState(
    val connectionStatus: BleConnectionStatus = BleConnectionStatus.DISCONNECTED,
    val connectedScaleId: String? = null,
    val liveReading: BleReading? = null,
    val lastRawText: String = "",
    val activeServiceUuid: String? = null,
    val activeCharacteristicUuid: String? = null,
    val probingStatusText: String? = null,
    val isScanning: Boolean = false,
    val discoveredDevices: List<BleDiscoveredDevice> = emptyList(),
    val errorMessage: String? = null
)

/**
 * Universal Brand-Agnostic BLE Weight Scale Manager:
 * - Scans all named BLE devices & devices advertising known scale UUIDs (0xFFB0/0xFFE0/0xFFF0/0x181D)
 * - Priority-checks saved UUIDs and standard serial/weight pairs (FFB0->FFB2, FFE0->FFE1, FFF0->FFF1/FFF4, 181D->2A9D)
 * - Sequential fallback auto-probe via onDescriptorWrite with 2-second no-data watchdog across all non-standard services
 * - Supports Android 13+ and legacy GATT callbacks, 100ms buffer flush timeout, and clean disconnect()+close() lifecycle
 */
class UniversalScaleManager(
    context: Context,
    private val onProtocolPersisted: (scaleId: String, serviceUuid: String, characteristicUuid: String) -> Unit = { _, _, _ -> }
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val bluetoothManager: BluetoothManager? =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter

    private val streamBuffer = UniversalScaleStreamBuffer()
    private val discoveredMap = linkedMapOf<String, BleDiscoveredDevice>()

    private var activeGatt: BluetoothGatt? = null
    private var activeScale: SavedScale? = null
    private var activeDivisorMode: ScaleDivisorMode = ScaleDivisorMode.AUTO
    private var activeReverseDigits: Boolean = false
    private var userInitiatedDisconnect = false

    // Sequential GATT auto-probing state
    private var probeQueue: List<BluetoothGattCharacteristic> = emptyList()
    private var probeIndex: Int = -1
    private var lockedCharacteristicUuid: UUID? = null
    private var lockedServiceUuid: UUID? = null
    private var hasReceivedValidData: Boolean = false

    private var scanTimeoutJob: Job? = null
    private var connectJob: Job? = null
    private var probeWatchdogJob: Job? = null
    private var flushTimeoutJob: Job? = null

    private val _runtimeState = MutableStateFlow(BleRuntimeState())
    val runtimeState: StateFlow<BleRuntimeState> = _runtimeState.asStateFlow()

    fun isBleSupported(): Boolean {
        return appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) &&
            bluetoothAdapter != null
    }

    fun isBluetoothEnabled(): Boolean {
        return bluetoothAdapter?.isEnabled == true
    }

    fun requiredScanPermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    fun requiredConnectPermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            emptyArray()
        }
    }

    fun hasScanPermissions(): Boolean {
        return requiredScanPermissions().all { perm ->
            ContextCompat.checkSelfPermission(appContext, perm) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun hasConnectPermissions(): Boolean {
        return requiredConnectPermissions().all { perm ->
            ContextCompat.checkSelfPermission(appContext, perm) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun clearError() {
        _runtimeState.value = _runtimeState.value.copy(errorMessage = null)
    }

    /**
     * Updates calibration settings (Divisor & Reverse Digits) on the live connected scale
     * and immediately re-parses the last raw text so the user sees instant verification.
     */
    fun updateActiveScaleFormat(
        scaleId: String,
        divisorMode: ScaleDivisorMode,
        reverseDigits: Boolean
    ) {
        if (activeScale?.id != scaleId) return
        activeDivisorMode = divisorMode
        activeReverseDigits = reverseDigits
        activeScale = activeScale?.copy(divisorMode = divisorMode, reverseDigits = reverseDigits)

        val currentRaw = _runtimeState.value.lastRawText
        if (currentRaw.isNotBlank() && !currentRaw.startsWith("0x2A9D")) {
            val reparsed = UniversalWeightParser.parseAsciiLine(
                rawLine = currentRaw,
                divisorMode = divisorMode,
                reverseDigits = reverseDigits
            )
            if (reparsed != null) {
                _runtimeState.value = _runtimeState.value.copy(liveReading = reparsed)
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun startScan() {
        if (!isBleSupported()) {
            _runtimeState.value = _runtimeState.value.copy(
                errorMessage = "Perangkat ini tidak mendukung Bluetooth Low Energy (BLE)."
            )
            return
        }
        if (!hasScanPermissions()) {
            _runtimeState.value = _runtimeState.value.copy(
                errorMessage = "Izin Bluetooth/Perangkat Terdekat belum diberikan."
            )
            return
        }
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            _runtimeState.value = _runtimeState.value.copy(
                errorMessage = "Bluetooth belum aktif. Nyalakan Bluetooth terlebih dahulu."
            )
            return
        }
        val scanner: BluetoothLeScanner = adapter.bluetoothLeScanner ?: run {
            _runtimeState.value = _runtimeState.value.copy(
                errorMessage = "Scanner BLE tidak tersedia pada perangkat ini."
            )
            return
        }

        stopScanInternal(scanner)
        discoveredMap.clear()
        _runtimeState.value = _runtimeState.value.copy(
            isScanning = true,
            discoveredDevices = emptyList(),
            errorMessage = null
        )

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        try {
            // Brand-agnostic scan: no hardcoded device name filter
            scanner.startScan(null, settings, scanCallback)
            scanTimeoutJob?.cancel()
            scanTimeoutJob = scope.launch {
                delay(15_000L)
                stopScan()
            }
        } catch (se: SecurityException) {
            _runtimeState.value = _runtimeState.value.copy(
                isScanning = false,
                errorMessage = "Izin scan BLE ditolak: ${se.localizedMessage ?: "cek pengaturan izin"}"
            )
        } catch (ex: Exception) {
            _runtimeState.value = _runtimeState.value.copy(
                isScanning = false,
                errorMessage = "Gagal memindai BLE: ${ex.localizedMessage ?: "error sistem"}"
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        scanTimeoutJob?.cancel()
        scanTimeoutJob = null
        val scanner = bluetoothAdapter?.bluetoothLeScanner
        stopScanInternal(scanner)
        if (_runtimeState.value.isScanning) {
            _runtimeState.value = _runtimeState.value.copy(isScanning = false)
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopScanInternal(scanner: BluetoothLeScanner?) {
        try {
            if (scanner != null && hasScanPermissions()) {
                scanner.stopScan(scanCallback)
            }
        } catch (_: Exception) {
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(scale: SavedScale) {
        if (!isBleSupported()) {
            _runtimeState.value = _runtimeState.value.copy(
                connectionStatus = BleConnectionStatus.ERROR,
                errorMessage = "Perangkat ini tidak mendukung Bluetooth Low Energy (BLE)."
            )
            return
        }
        if (!hasConnectPermissions()) {
            _runtimeState.value = _runtimeState.value.copy(
                connectionStatus = BleConnectionStatus.ERROR,
                errorMessage = "Izin koneksi Bluetooth belum diberikan."
            )
            return
        }
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            _runtimeState.value = _runtimeState.value.copy(
                connectionStatus = BleConnectionStatus.ERROR,
                errorMessage = "Bluetooth mati. Aktifkan Bluetooth terlebih dahulu."
            )
            return
        }
        if (!MacAddressUtils.isValidMac(scale.macAddress)) {
            _runtimeState.value = _runtimeState.value.copy(
                connectionStatus = BleConnectionStatus.ERROR,
                errorMessage = "Format alamat MAC tidak valid: ${scale.macAddress}"
            )
            return
        }

        connectJob?.cancel()
        connectJob = scope.launch {
            stopScan()

            val hadPreviousGatt = activeGatt != null
            userInitiatedDisconnect = true
            resetProbingState()
            closeActiveGattInternal()
            if (hadPreviousGatt) {
                delay(180L)
            }

            userInitiatedDisconnect = false
            activeScale = scale
            activeDivisorMode = scale.divisorMode
            activeReverseDigits = scale.reverseDigits
            streamBuffer.clear()

            _runtimeState.value = _runtimeState.value.copy(
                connectionStatus = BleConnectionStatus.CONNECTING,
                connectedScaleId = scale.id,
                liveReading = null,
                lastRawText = "",
                activeServiceUuid = scale.serviceUuid,
                activeCharacteristicUuid = scale.notifyCharacteristicUuid,
                probingStatusText = "Menghubungkan ke ${scale.label}...",
                errorMessage = null
            )

            try {
                val device: BluetoothDevice = adapter.getRemoteDevice(scale.macAddress)
                val gatt = device.connectGatt(
                    appContext,
                    false,
                    gattCallback,
                    BluetoothDevice.TRANSPORT_LE
                )
                if (gatt == null) {
                    _runtimeState.value = _runtimeState.value.copy(
                        connectionStatus = BleConnectionStatus.ERROR,
                        connectedScaleId = null,
                        probingStatusText = null,
                        errorMessage = "Gagal membuka koneksi GATT ke ${scale.label}."
                    )
                } else {
                    activeGatt = gatt
                }
            } catch (se: SecurityException) {
                _runtimeState.value = _runtimeState.value.copy(
                    connectionStatus = BleConnectionStatus.ERROR,
                    connectedScaleId = null,
                    probingStatusText = null,
                    errorMessage = "Izin Bluetooth ditolak: ${se.localizedMessage ?: "izin diperlukan"}"
                )
            } catch (ex: Exception) {
                _runtimeState.value = _runtimeState.value.copy(
                    connectionStatus = BleConnectionStatus.ERROR,
                    connectedScaleId = null,
                    probingStatusText = null,
                    errorMessage = "Perangkat tidak dapat dijangkau: ${ex.localizedMessage ?: ""}"
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        connectJob?.cancel()
        connectJob = null
        userInitiatedDisconnect = true
        resetProbingState()
        closeActiveGattInternal()
        streamBuffer.clear()
        activeScale = null
        _runtimeState.value = _runtimeState.value.copy(
            connectionStatus = BleConnectionStatus.DISCONNECTED,
            connectedScaleId = null,
            liveReading = null,
            lastRawText = "",
            activeServiceUuid = null,
            activeCharacteristicUuid = null,
            probingStatusText = null
        )
    }

    fun release() {
        stopScan()
        disconnect()
        scope.cancel()
    }

    private fun resetProbingState() {
        probeWatchdogJob?.cancel()
        probeWatchdogJob = null
        flushTimeoutJob?.cancel()
        flushTimeoutJob = null
        probeQueue = emptyList()
        probeIndex = -1
        lockedCharacteristicUuid = null
        lockedServiceUuid = null
        hasReceivedValidData = false
    }

    @SuppressLint("MissingPermission")
    private fun closeActiveGattInternal() {
        val gatt = activeGatt ?: return
        activeGatt = null
        try {
            gatt.disconnect()
        } catch (_: Exception) {
        }
        try {
            gatt.close()
        } catch (_: Exception) {
        }
    }

    @SuppressLint("MissingPermission")
    private fun closeSpecificGatt(gatt: BluetoothGatt) {
        if (activeGatt === gatt) {
            activeGatt = null
        }
        try {
            gatt.disconnect()
        } catch (_: Exception) {
        }
        try {
            gatt.close()
        } catch (_: Exception) {
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handleScanResult(result)
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            results.forEach { handleScanResult(it) }
        }

        override fun onScanFailed(errorCode: Int) {
            scope.launch {
                _runtimeState.value = _runtimeState.value.copy(
                    isScanning = false,
                    errorMessage = "Scan BLE gagal (kode $errorCode). Pastikan Bluetooth & lokasi aktif."
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleScanResult(result: ScanResult) {
        val device = result.device ?: return
        val mac = device.address ?: return
        val record = result.scanRecord
        val advertisedUuids = record?.serviceUuids?.map { it.uuid.toString() }.orEmpty()
        val rawName = try {
            if (hasConnectPermissions()) device.name ?: record?.deviceName else record?.deviceName
        } catch (_: SecurityException) {
            record?.deviceName
        }?.trim().orEmpty()

        val hasKnownScaleUuid = advertisedUuids.any { uuidStr ->
            try {
                BleScaleUuids.shortUuidHex(UUID.fromString(uuidStr)) in BleScaleUuids.KNOWN_SCALE_SERVICE_SHORT_IDS
            } catch (_: Exception) {
                false
            }
        }

        // Brand-agnostic rule: include all named BLE devices OR devices advertising a known scale service UUID
        if (rawName.isBlank() && !hasKnownScaleUuid) return

        val displayName = rawName.ifBlank { "Timbangan BLE (${mac.takeLast(5)})" }
        val isLikely = BleScaleUuids.isLikelyScaleDevice(displayName, advertisedUuids)

        val entry = BleDiscoveredDevice(
            name = displayName,
            macAddress = mac.uppercase(Locale.US),
            rssi = result.rssi,
            isLikelyScale = isLikely,
            advertisedServiceUuids = advertisedUuids
        )

        scope.launch {
            discoveredMap[entry.macAddress] = entry
            val sorted = discoveredMap.values.sortedWith(
                compareByDescending<BleDiscoveredDevice> { it.isLikelyScale }
                    .thenByDescending { it.isBleSeriaPort }
                    .thenByDescending { it.rssi }
            )
            _runtimeState.value = _runtimeState.value.copy(discoveredDevices = sorted)
        }
    }

    private fun buildProbeQueue(gatt: BluetoothGatt, savedScale: SavedScale?): List<BluetoothGattCharacteristic> {
        val result = mutableListOf<BluetoothGattCharacteristic>()
        val seenKeys = mutableSetOf<String>()

        fun addIfEligible(ch: BluetoothGattCharacteristic?) {
            if (ch == null) return
            val props = ch.properties
            val canStream = (props and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0 ||
                (props and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
            if (!canStream) return
            val svcUuid = ch.service?.uuid ?: return
            val key = "$svcUuid::${ch.uuid}"
            if (seenKeys.add(key)) {
                result.add(ch)
            }
        }

        // 1. Saved profile UUIDs first (instant reconnect for calibrated scales)
        val savedSvc = savedScale?.serviceUuid?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        val savedChr = savedScale?.notifyCharacteristicUuid?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        if (savedSvc != null && savedChr != null) {
            addIfEligible(gatt.getService(savedSvc)?.getCharacteristic(savedChr))
        }

        // 2. Priority known scale/serial pairs: FFB0->FFB2, FFE0->FFE1, FFF0->FFF1/FFF4, 181D->2A9D
        BleScaleUuids.PRIORITY_PROTOCOL_PAIRS.forEach { (svcUuid, chrUuid) ->
            addIfEligible(gatt.getService(svcUuid)?.getCharacteristic(chrUuid))
        }

        // 3. Fallback auto-probe: all remaining non-standard services (excluding 0x1800, 0x1801, 0x180A)
        gatt.services.orEmpty().forEach { service ->
            val shortSvc = BleScaleUuids.shortUuidHex(service.uuid)
            if (shortSvc in BleScaleUuids.EXCLUDED_STANDARD_SERVICE_SHORT_IDS) return@forEach
            service.characteristics.orEmpty().forEach { ch ->
                addIfEligible(ch)
            }
        }
        return result
    }

    @SuppressLint("MissingPermission")
    private fun probeNextCharacteristic(gatt: BluetoothGatt) {
        if (activeGatt !== gatt || hasReceivedValidData) return
        probeWatchdogJob?.cancel()
        probeIndex++

        if (probeIndex >= probeQueue.size) {
            // All candidates probed; keep connection alive if at least one candidate was subscribed
            if (probeQueue.isNotEmpty()) {
                val first = probeQueue.first()
                _runtimeState.value = _runtimeState.value.copy(
                    connectionStatus = BleConnectionStatus.CONNECTED,
                    activeServiceUuid = first.service?.uuid?.toString(),
                    activeCharacteristicUuid = first.uuid.toString(),
                    probingStatusText = "Terhubung • Menunggu data dari timbangan (pastikan timbangan menyala)"
                )
            } else {
                closeSpecificGatt(gatt)
                _runtimeState.value = _runtimeState.value.copy(
                    connectionStatus = BleConnectionStatus.ERROR,
                    connectedScaleId = null,
                    probingStatusText = null,
                    errorMessage = "Tidak ditemukan karakteristik NOTIFY/INDICATE yang kompatibel pada perangkat ini."
                )
            }
            return
        }

        val ch = probeQueue[probeIndex]
        val shortSvc = ch.service?.uuid?.let { BleScaleUuids.shortUuidHex(it) } ?: "?"
        val shortChr = BleScaleUuids.shortUuidHex(ch.uuid)
        val probeLabel = "Deteksi protokol (${probeIndex + 1}/${probeQueue.size}): 0x$shortSvc → 0x$shortChr"

        _runtimeState.value = _runtimeState.value.copy(
            connectionStatus = if (probeIndex == 0) BleConnectionStatus.CONNECTED else BleConnectionStatus.PROBING,
            activeServiceUuid = ch.service?.uuid?.toString(),
            activeCharacteristicUuid = ch.uuid.toString(),
            probingStatusText = probeLabel
        )

        val registered = try {
            gatt.setCharacteristicNotification(ch, true)
        } catch (_: Exception) {
            false
        }
        if (!registered) {
            probeNextCharacteristic(gatt)
            return
        }

        val cccd = ch.getDescriptor(BleScaleUuids.CCCD_DESCRIPTOR_UUID)
        if (cccd != null) {
            val useIndication = (ch.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0 &&
                (ch.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) == 0
            val descriptorValue = if (useIndication) {
                BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            } else {
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            }
            val wrote = writeCccdDescriptor(gatt, cccd, descriptorValue)
            if (!wrote) {
                probeNextCharacteristic(gatt)
            }
            // Next step continues inside onDescriptorWrite
        } else {
            startNoDataWatchdog(gatt, ch)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startNoDataWatchdog(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic) {
        if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_READ) != 0) {
            try {
                gatt.readCharacteristic(ch)
            } catch (_: Exception) {
            }
        }
        probeWatchdogJob?.cancel()
        if (probeIndex + 1 < probeQueue.size) {
            probeWatchdogJob = scope.launch {
                delay(2_000L)
                if (activeGatt === gatt && !hasReceivedValidData) {
                    probeNextCharacteristic(gatt)
                }
            }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            scope.launch {
                if (activeGatt !== gatt) {
                    try {
                        gatt.close()
                    } catch (_: Exception) {
                    }
                    return@launch
                }

                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    _runtimeState.value = _runtimeState.value.copy(
                        probingStatusText = "Memindai layanan GATT timbangan..."
                    )
                    val startedDiscovery = try {
                        gatt.discoverServices()
                    } catch (_: Exception) {
                        false
                    }
                    if (!startedDiscovery) {
                        closeSpecificGatt(gatt)
                        _runtimeState.value = _runtimeState.value.copy(
                            connectionStatus = BleConnectionStatus.ERROR,
                            connectedScaleId = null,
                            liveReading = null,
                            probingStatusText = null,
                            errorMessage = "Gagal memulai pencarian layanan GATT timbangan."
                        )
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                    val manual = userInitiatedDisconnect
                    userInitiatedDisconnect = false
                    resetProbingState()
                    closeSpecificGatt(gatt)
                    streamBuffer.clear()
                    activeScale = null
                    val errText = when {
                        manual -> null
                        status == 133 -> "Koneksi timbangan gagal (GATT 133). Pastikan timbangan menyala & dekat, lalu coba hubungkan lagi."
                        status == 8 -> "Koneksi timbangan terputus karena di luar jangkauan."
                        status == 19 -> "Timbangan memutus koneksi."
                        status != BluetoothGatt.GATT_SUCCESS -> "Koneksi Bluetooth terputus (status $status)."
                        else -> null
                    }
                    _runtimeState.value = _runtimeState.value.copy(
                        connectionStatus = if (errText != null) BleConnectionStatus.ERROR else BleConnectionStatus.DISCONNECTED,
                        connectedScaleId = null,
                        liveReading = null,
                        lastRawText = "",
                        probingStatusText = null,
                        errorMessage = errText
                    )
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            scope.launch {
                if (activeGatt !== gatt) return@launch
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    closeSpecificGatt(gatt)
                    _runtimeState.value = _runtimeState.value.copy(
                        connectionStatus = BleConnectionStatus.ERROR,
                        connectedScaleId = null,
                        probingStatusText = null,
                        errorMessage = "Gagal membaca layanan timbangan (status $status)."
                    )
                    return@launch
                }

                probeQueue = buildProbeQueue(gatt, activeScale)
                probeIndex = -1
                hasReceivedValidData = false
                lockedServiceUuid = null
                lockedCharacteristicUuid = null
                probeNextCharacteristic(gatt)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            scope.launch {
                if (activeGatt !== gatt) return@launch
                if (descriptor.uuid != BleScaleUuids.CCCD_DESCRIPTOR_UUID) return@launch
                val ch = descriptor.characteristic
                if (status == BluetoothGatt.GATT_SUCCESS && ch != null) {
                    if (!hasReceivedValidData) {
                        startNoDataWatchdog(gatt, ch)
                    }
                } else if (!hasReceivedValidData) {
                    // Sequential fallback to next characteristic candidate on descriptor write failure
                    probeNextCharacteristic(gatt)
                }
            }
        }

        // Android 13 (API 33)+ callback
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            processIncomingPacket(gatt, characteristic, value)
        }

        // Android 12 (API 32) and below callback
        @Deprecated("Deprecated in API 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                val bytes = characteristic.value ?: return
                processIncomingPacket(gatt, characteristic, bytes)
            }
        }

        // Android 13 (API 33)+ read callback
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                processIncomingPacket(gatt, characteristic, value)
            }
        }

        // Android 12 (API 32) and below read callback
        @Deprecated("Deprecated in API 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
                status == BluetoothGatt.GATT_SUCCESS
            ) {
                val bytes = characteristic.value ?: return
                processIncomingPacket(gatt, characteristic, bytes)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeCccdDescriptor(
        gatt: BluetoothGatt,
        descriptor: BluetoothGattDescriptor,
        value: ByteArray
    ): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(descriptor, value) == android.bluetooth.BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                descriptor.value = value
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(descriptor)
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun processIncomingPacket(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        bytes: ByteArray
    ) {
        if (activeGatt !== gatt || bytes.isEmpty()) return
        val lockedChr = lockedCharacteristicUuid
        if (lockedChr != null && lockedChr != characteristic.uuid) return

        // 1. Standard Bluetooth SIG 0x2A9D binary Weight Scale Measurement check
        if (characteristic.uuid == BleScaleUuids.CHAR_WEIGHT_MEASUREMENT_2A9D) {
            val stdReading = UniversalWeightParser.parseStandardWeightMeasurement2A9D(bytes)
            if (stdReading != null) {
                deliverReading(gatt, characteristic, stdReading.rawText, stdReading)
                return
            }
        }

        // 2. Universal ASCII stream buffer (control byte strip + CR/LF split)
        val (lastRawFrame, parsedReadings) = streamBuffer.appendBytes(
            bytes = bytes,
            divisorMode = activeDivisorMode,
            reverseDigits = activeReverseDigits
        )
        val latest = parsedReadings.lastOrNull()
        if (latest != null) {
            flushTimeoutJob?.cancel()
            deliverReading(gatt, characteristic, latest.rawText, latest)
            return
        }

        if (!lastRawFrame.isNullOrBlank()) {
            scope.launch {
                if (activeGatt === gatt) {
                    _runtimeState.value = _runtimeState.value.copy(lastRawText = lastRawFrame)
                }
            }
        }

        // 3. 100ms timeout flush if packet arrived without CR/LF
        if (streamBuffer.hasPendingData()) {
            flushTimeoutJob?.cancel()
            flushTimeoutJob = scope.launch {
                delay(100L)
                if (activeGatt !== gatt) return@launch
                val (flushedRaw, flushedReading) = streamBuffer.flushPending(
                    divisorMode = activeDivisorMode,
                    reverseDigits = activeReverseDigits
                )
                if (flushedReading != null) {
                    deliverReading(gatt, characteristic, flushedReading.rawText, flushedReading)
                } else if (!flushedRaw.isNullOrBlank()) {
                    _runtimeState.value = _runtimeState.value.copy(lastRawText = flushedRaw)
                }
            }
        }
    }

    private fun deliverReading(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        rawText: String,
        reading: BleReading
    ) {
        scope.launch {
            if (activeGatt !== gatt) return@launch
            val svcUuid = characteristic.service?.uuid
            if (!hasReceivedValidData) {
                hasReceivedValidData = true
                probeWatchdogJob?.cancel()
                lockedServiceUuid = svcUuid
                lockedCharacteristicUuid = characteristic.uuid

                val scale = activeScale
                if (scale != null && svcUuid != null) {
                    val svcStr = svcUuid.toString()
                    val chrStr = characteristic.uuid.toString()
                    if (scale.serviceUuid != svcStr || scale.notifyCharacteristicUuid != chrStr) {
                        activeScale = scale.copy(
                            serviceUuid = svcStr,
                            notifyCharacteristicUuid = chrStr
                        )
                        onProtocolPersisted(scale.id, svcStr, chrStr)
                    }
                }
            }

            _runtimeState.value = _runtimeState.value.copy(
                connectionStatus = BleConnectionStatus.CONNECTED,
                liveReading = reading,
                lastRawText = rawText,
                activeServiceUuid = svcUuid?.toString() ?: _runtimeState.value.activeServiceUuid,
                activeCharacteristicUuid = characteristic.uuid.toString(),
                probingStatusText = null,
                errorMessage = null
            )
        }
    }
}

typealias AlexaScaleManager = UniversalScaleManager
