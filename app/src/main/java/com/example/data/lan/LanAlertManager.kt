package com.example.data.lan

import android.content.Context
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import com.example.data.notification.NotificationHelper
import com.example.domain.LanAlert
import com.example.domain.LanPeer
import com.example.domain.OrderChecklistItem
import com.example.domain.SecurityCrypto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket

/**
 * Manages NSD (mDNS) discovery & broadcasting + authenticated local TCP/HTTP alert server/client
 * + looping alarm sound, repeating vibration, and high-priority full-screen notification.
 */
class LanAlertManager(private val context: Context) {

    companion object {
        private const val TAG = "LanAlertManager"
        private const val SERVICE_TYPE = "_timbanggudang._tcp."
        const val ALERT_CHANNEL_ID = NotificationHelper.CHANNEL_LAN_ALERT
    }

    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _discoveredPeers = MutableStateFlow<List<LanPeer>>(emptyList())
    val discoveredPeers: StateFlow<List<LanPeer>> = _discoveredPeers.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private var serverSocket: ServerSocket? = null
    private var serverJob: Job? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    private var activeRingtone: Ringtone? = null

    // ==================== EMPLOYEE MODE: ADVERTISE + TCP SERVER ====================

    fun startEmployeeLanReceiver(
        adminUid: String,
        employeeUid: String,
        deviceLabel: String,
        lanSecret: String,
        onEndpointReady: (ip: String, port: Int) -> Unit,
        onIncomingLanAlert: (LanAlert) -> Unit
    ) {
        stopEmployeeLanReceiver()
        acquireMulticastLock()

        serverJob = scope.launch {
            try {
                val socket = ServerSocket(0)
                serverSocket = socket
                val boundPort = socket.localPort
                val localIp = findLocalIpv4Address().orEmpty()
                if (localIp.isNotBlank()) {
                    onEndpointReady(localIp, boundPort)
                }

                registerNsdService(
                    adminUid = adminUid,
                    employeeUid = employeeUid,
                    deviceLabel = deviceLabel,
                    port = boundPort
                )

                while (isActive && !socket.isClosed) {
                    val client = try {
                        socket.accept()
                    } catch (_: Exception) {
                        break
                    }
                    launch {
                        handleIncomingSocket(client, adminUid, employeeUid, deviceLabel, lanSecret, onIncomingLanAlert)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "LAN server error: ${e.message}")
            }
        }
    }

    private fun handleIncomingSocket(
        client: Socket,
        expectedAdminUid: String,
        employeeUid: String,
        deviceLabel: String,
        lanSecret: String,
        onIncomingLanAlert: (LanAlert) -> Unit
    ) {
        try {
            client.soTimeout = 3000
            val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
            val firstLine = reader.readLine() ?: return
            var contentLength = 0
            while (true) {
                val header = reader.readLine() ?: break
                if (header.isBlank()) break
                if (header.lowercase().startsWith("content-length:")) {
                    contentLength = header.substringAfter(":").trim().toIntOrNull() ?: 0
                }
            }
            val bodyStr = if (contentLength in 1..524288) {
                val buf = CharArray(contentLength)
                var read = 0
                while (read < contentLength) {
                    val n = reader.read(buf, read, contentLength - read)
                    if (n <= 0) break
                    read += n
                }
                String(buf, 0, read)
            } else {
                ""
            }

            val writer = OutputStreamWriter(client.getOutputStream(), Charsets.UTF_8)
            if (firstLine.startsWith("POST /alert") && bodyStr.isNotBlank()) {
                val json = JSONObject(bodyStr)
                val alertId = json.optString("alertId")
                val message = json.optString("message")
                val senderName = json.optString("senderName", "Admin")
                val sig = json.optString("sig")
                val alertType = json.optString("alertType", "TEXT")
                val invoiceNumber = json.optString("invoiceNumber", "")
                val recipientName = json.optString("recipientName", "")
                val imageBase64 = json.optString("imageBase64", "")
                val itemsArr = json.optJSONArray("checklistItems")
                val checklist = mutableListOf<OrderChecklistItem>()
                if (itemsArr != null) {
                    for (i in 0 until minOf(itemsArr.length(), 60)) {
                        val o = itemsArr.optJSONObject(i) ?: continue
                        val name = o.optString("name", "").trim()
                        if (name.isNotBlank()) {
                            checklist.add(
                                OrderChecklistItem(
                                    id = o.optString("id", "it_$i"),
                                    name = name,
                                    quantity = o.optString("quantity", "1"),
                                    checked = o.optBoolean("checked", false)
                                )
                            )
                        }
                    }
                }
                val expectedSig = if (lanSecret.isNotBlank()) {
                    SecurityCrypto.hmacSha256Hex(lanSecret, "$alertId|$message|$expectedAdminUid")
                } else ""

                if (alertId.isNotBlank() && message.isNotBlank() &&
                    (lanSecret.isBlank() || SecurityCrypto.constantTimeEquals(sig, expectedSig))
                ) {
                    onIncomingLanAlert(
                        LanAlert(
                            id = alertId,
                            adminUid = expectedAdminUid,
                            targetEmployeeUid = employeeUid,
                            targetDeviceLabel = deviceLabel,
                            message = message,
                            senderName = senderName,
                            deliveryChannel = "LAN",
                            status = "unread",
                            sentAtMillis = System.currentTimeMillis(),
                            alertType = if (alertType == "ORDER_INVOICE") "ORDER_INVOICE" else "TEXT",
                            invoiceNumber = invoiceNumber,
                            recipientName = recipientName,
                            checklistItems = checklist,
                            imageBase64 = imageBase64
                        )
                    )
                    val ok = """{"ok":true}"""
                    writer.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${ok.length}\r\n\r\n$ok")
                } else {
                    val err = """{"ok":false,"error":"unauthorized"}"""
                    writer.write("HTTP/1.1 403 Forbidden\r\nContent-Type: application/json\r\nContent-Length: ${err.length}\r\n\r\n$err")
                }
            } else {
                val ok = """{"status":"online"}"""
                writer.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${ok.length}\r\n\r\n$ok")
            }
            writer.flush()
        } catch (e: Exception) {
            Log.w(TAG, "Socket read failed: ${e.message}")
        } finally {
            try {
                client.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun registerNsdService(adminUid: String, employeeUid: String, deviceLabel: String, port: Int) {
        val wsHash = SecurityCrypto.workspaceShortHash(adminUid)
        val cleanName = deviceLabel.replace(Regex("[^a-zA-Z0-9_-]"), "").take(18).ifBlank { "Karyawan" }
        val info = NsdServiceInfo().apply {
            serviceName = "TG_${wsHash}_$cleanName"
            serviceType = SERVICE_TYPE
            setPort(port)
            setAttribute("ws", wsHash)
            setAttribute("uid", employeeUid.take(64))
            setAttribute("lbl", deviceLabel.take(40))
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                Log.d(TAG, "NSD registered: ${serviceInfo.serviceName}:$port")
            }
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "NSD registration failed: $errorCode")
            }
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        try {
            nsdManager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            Log.w(TAG, "registerService error: ${e.message}")
        }
    }

    fun stopEmployeeLanReceiver() {
        registrationListener?.let {
            try {
                nsdManager.unregisterService(it)
            } catch (_: Exception) {
            }
        }
        registrationListener = null
        serverJob?.cancel()
        serverJob = null
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        releaseMulticastLock()
    }

    // ==================== ADMIN MODE: DISCOVER LAN PEERS & SEND TCP ALERT ====================

    fun startAdminLanDiscovery(adminUid: String) {
        stopAdminLanDiscovery()
        acquireMulticastLock()
        _discoveredPeers.value = emptyList()
        _isScanning.value = true

        val expectedWsHash = SecurityCrypto.workspaceShortHash(adminUid)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                _isScanning.value = true
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceType != SERVICE_TYPE) return
                if (!service.serviceName.startsWith("TG_$expectedWsHash")) return
                resolvePeer(service, expectedWsHash)
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                _discoveredPeers.update { list -> list.filterNot { it.serviceName == service.serviceName } }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                _isScanning.value = false
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                _isScanning.value = false
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                _isScanning.value = false
            }
        }
        discoveryListener = listener
        try {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            Log.w(TAG, "discoverServices error: ${e.message}")
            _isScanning.value = false
        }
    }

    @Suppress("DEPRECATION")
    private fun resolvePeer(service: NsdServiceInfo, expectedWsHash: String) {
        try {
            nsdManager.resolveService(service, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    Log.w(TAG, "Resolve failed for ${serviceInfo.serviceName}: $errorCode")
                }

                override fun onServiceResolved(resolved: NsdServiceInfo) {
                    val host = resolved.host?.hostAddress ?: return
                    val port = resolved.port
                    val ws = resolved.attributes["ws"]?.toString(Charsets.UTF_8).orEmpty()
                    if (ws.isNotBlank() && ws != expectedWsHash) return
                    val uid = resolved.attributes["uid"]?.toString(Charsets.UTF_8).orEmpty()
                    val lbl = resolved.attributes["lbl"]?.toString(Charsets.UTF_8)
                        ?: resolved.serviceName.substringAfterLast("_")
                    val peer = LanPeer(
                        serviceName = resolved.serviceName,
                        employeeUid = uid,
                        deviceLabel = lbl,
                        ipAddress = host,
                        port = port,
                        isOnline = true,
                        lastSeenMillis = System.currentTimeMillis()
                    )
                    _discoveredPeers.update { current ->
                        val filtered = current.filterNot {
                            (uid.isNotBlank() && it.employeeUid == uid) || it.serviceName == peer.serviceName
                        }
                        filtered + peer
                    }
                }
            })
        } catch (e: Exception) {
            Log.w(TAG, "resolveService error: ${e.message}")
        }
    }

    fun stopAdminLanDiscovery() {
        discoveryListener?.let {
            try {
                nsdManager.stopServiceDiscovery(it)
            } catch (_: Exception) {
            }
        }
        discoveryListener = null
        _isScanning.value = false
        releaseMulticastLock()
    }

    /** Sends an HMAC-authenticated local HTTP POST /alert directly over LAN TCP socket. */
    suspend fun sendDirectLanAlert(
        ipAddress: String,
        port: Int,
        alertId: String,
        adminUid: String,
        senderName: String,
        message: String,
        lanSecret: String,
        alertType: String = "TEXT",
        invoiceNumber: String = "",
        recipientName: String = "",
        checklistItems: List<OrderChecklistItem> = emptyList(),
        imageBase64: String = ""
    ): Boolean = withContext(Dispatchers.IO) {
        if (ipAddress.isBlank() || port <= 0) return@withContext false
        try {
            val sig = if (lanSecret.isNotBlank()) {
                SecurityCrypto.hmacSha256Hex(lanSecret, "$alertId|$message|$adminUid")
            } else ""
            val body = JSONObject().apply {
                put("alertId", alertId)
                put("senderName", senderName)
                put("message", message)
                put("sig", sig)
                put("alertType", alertType)
                if (invoiceNumber.isNotBlank()) put("invoiceNumber", invoiceNumber)
                if (recipientName.isNotBlank()) put("recipientName", recipientName)
                if (checklistItems.isNotEmpty()) {
                    val arr = JSONArray()
                    checklistItems.take(60).forEach { item ->
                        arr.put(
                            JSONObject().apply {
                                put("id", item.id)
                                put("name", item.name)
                                put("quantity", item.quantity)
                                put("checked", item.checked)
                            }
                        )
                    }
                    put("checklistItems", arr)
                }
                if (imageBase64.isNotBlank()) put("imageBase64", imageBase64)
            }.toString()
            val bodyBytes = body.toByteArray(Charsets.UTF_8)

            Socket().use { socket ->
                socket.connect(InetSocketAddress(ipAddress, port), 2500)
                socket.soTimeout = 4500
                val out = socket.getOutputStream()
                val header = "POST /alert HTTP/1.1\r\n" +
                    "Host: $ipAddress:$port\r\n" +
                    "Content-Type: application/json\r\n" +
                    "Content-Length: ${bodyBytes.size}\r\n" +
                    "Connection: close\r\n\r\n"
                out.write(header.toByteArray(Charsets.UTF_8))
                out.write(bodyBytes)
                out.flush()

                val statusLine = BufferedReader(InputStreamReader(socket.getInputStream())).readLine().orEmpty()
                statusLine.contains("200")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Direct LAN send to $ipAddress:$port failed: ${e.message}")
            false
        }
    }

    // ==================== ALARM SOUND, VIBRATION & HIGH-PRIORITY NOTIFICATION ====================

    fun startInterruptFeedback(alert: LanAlert) {
        NotificationHelper.showLanInterruptNotification(context, alert)
        startAlarmSoundAndVibration()
    }

    fun stopInterruptFeedback() {
        try {
            activeRingtone?.stop()
        } catch (_: Exception) {
        }
        activeRingtone = null

        try {
            getVibrator()?.cancel()
        } catch (_: Exception) {
        }

        NotificationHelper.cancelLanInterruptNotification(context)
    }

    private fun startAlarmSoundAndVibration() {
        try {
            activeRingtone?.stop()
            val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val ringtone = RingtoneManager.getRingtone(context, alarmUri)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ringtone?.isLooping = true
            }
            ringtone?.audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            ringtone?.play()
            activeRingtone = ringtone
        } catch (e: Exception) {
            Log.w(TAG, "Ringtone play error: ${e.message}")
        }

        try {
            val vibrator = getVibrator()
            val pattern = longArrayOf(0, 500, 250, 500, 250, 700, 400)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(pattern, 0)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Vibrate error: ${e.message}")
        }
    }

    private fun getVibrator(): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private fun acquireMulticastLock() {
        try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (multicastLock == null && wm != null) {
                multicastLock = wm.createMulticastLock("timbang_gudang_nsd").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseMulticastLock() {
        try {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        } catch (_: Exception) {
        }
        multicastLock = null
    }

    fun findLocalIpv4Address(): String? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress
                        if (!ip.isNullOrBlank()) return ip
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }
}
