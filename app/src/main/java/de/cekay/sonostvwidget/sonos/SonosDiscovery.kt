package de.cekay.sonostvwidget.sonos

import android.content.Context
import android.net.wifi.WifiManager
import de.cekay.sonostvwidget.logging.LogLevel
import de.cekay.sonostvwidget.logging.RemoteDebugLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException

object SonosDiscovery {

    private const val SSDP_MULTICAST_HOST = "239.255.255.250"
    private const val SSDP_PORT = 1900

    private val SSDP_SEARCH_PAYLOAD = (
        "M-SEARCH * HTTP/1.1\r\n" +
            "HOST: $SSDP_MULTICAST_HOST:$SSDP_PORT\r\n" +
            "MAN: \"ssdp:discover\"\r\n" +
            "MX: 1\r\n" +
            "ST: urn:schemas-upnp-org:device:ZonePlayer:1\r\n\r\n"
        ).toByteArray(Charsets.US_ASCII)

    /**
     * 3-layer Sonos LAN discovery:
     * 1. UDP SSDP M-SEARCH (with Android WifiManager.MulticastLock)
     * 2. ZoneGroupTopology query + device_description.xml model enrichment
     * 3. Parallel /24 TCP port 1400 subnet scan fallback if multicast is filtered by router
     */
    suspend fun discoverSpeakers(context: Context): List<SonosSpeaker> = withContext(Dispatchers.IO) {
        val multicastLock = acquireMulticastLockSafely(context)
        try {
            val responderIps = LinkedHashSet<String>()
            val cachedIp = SonosPreferences.getConfig(context).speakerIp
            if (cachedIp.isNotBlank()) {
                responderIps.add(cachedIp)
            }

            responderIps.addAll(runSsdpSearch(timeoutMs = 1500))

            var topologySpeakers = queryTopologyFromCandidates(responderIps)

            if (topologySpeakers.isEmpty()) {
                RemoteDebugLogger.log(
                    LogLevel.INFO,
                    "SonosDiscovery",
                    "SSDP lieferte keine Antwort — starte schnellen /24 Port-1400 WLAN-Scan..."
                )
                val scannedIp = scanLocalSubnetForFirstSonos(context)
                if (scannedIp != null) {
                    responderIps.add(scannedIp)
                    topologySpeakers = queryTopologyFromCandidates(listOf(scannedIp))
                }
            }

            val baseList = if (topologySpeakers.isNotEmpty()) {
                topologySpeakers
            } else {
                // Direct device_description fallback if ZoneGroupTopology is unavailable
                enrichDirectResponders(responderIps)
            }

            val enriched = enrichModelsAndTvDetection(baseList)
            sortTvSoundbarsFirst(enriched).also { found ->
                RemoteDebugLogger.log(
                    LogLevel.INFO,
                    "SonosDiscovery",
                    "${found.size} Sonos-Raum/Räume gefunden: ${
                        found.joinToString { "${it.roomName} (${it.modelName} @ ${it.ip}${if (it.isTvSoundbar) ", TV" else ""})" }
                    }"
                )
            }
        } finally {
            releaseMulticastLockSafely(multicastLock)
        }
    }

    suspend fun probeSingleIp(rawIpOrHost: String): SonosSpeaker? = withContext(Dispatchers.IO) {
        val cleanIp = sanitizeIpInput(rawIpOrHost)
        if (cleanIp.isBlank()) return@withContext null

        val desc = SonosSoapClient.fetchDeviceDescription(cleanIp, timeoutMs = 1800)
            ?: return@withContext null
        val currentUri = SonosSoapClient.getCurrentTransportUri(cleanIp)
        val nightModeSupported = SonosSoapClient.getNightMode(cleanIp) != null

        val topologyMatch = try {
            SonosSoapClient.fetchZoneGroupTopology(cleanIp)
                .firstOrNull { it.uuid == desc.uuid || it.ip == cleanIp }
        } catch (_: Throwable) {
            null
        }

        val isTv = nightModeSupported ||
            (topologyMatch?.isTvSoundbar == true) ||
            SonosSpeaker.detectTvCapableModel(
                modelName = desc.modelName,
                roomName = desc.roomName,
                currentUri = currentUri
            )

        SonosSpeaker(
            uuid = desc.uuid.ifBlank { topologyMatch?.uuid.orEmpty() },
            roomName = desc.roomName.ifBlank { topologyMatch?.roomName ?: "Sonos ($cleanIp)" },
            ip = cleanIp,
            coordinatorIp = topologyMatch?.coordinatorIp ?: cleanIp,
            coordinatorUuid = topologyMatch?.coordinatorUuid ?: desc.uuid,
            modelName = desc.modelName,
            isTvSoundbar = isTv,
            groupMemberCount = topologyMatch?.groupMemberCount ?: 1
        )
    }

    fun sanitizeIpInput(raw: String): String {
        return raw.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .substringBefore("/")
            .substringBefore(":")
            .trim()
    }

    fun parseSsdpPacketForSonosIp(packetText: String, fallbackAddress: String): String? {
        val looksLikeSonos = packetText.contains("Sonos", ignoreCase = true) ||
            packetText.contains("ZonePlayer", ignoreCase = true) ||
            packetText.contains(":1400/", ignoreCase = true)
        if (!looksLikeSonos) return null

        val locationLine = packetText.lineSequence()
            .firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }
            ?.substringAfter(":")
            ?.trim()
            .orEmpty()

        val extracted = SonosSoapClient.extractIpFromLocation(locationLine)
        return extracted.ifBlank { fallbackAddress.takeIf { it.isNotBlank() } }
    }

    fun sortTvSoundbarsFirst(speakers: List<SonosSpeaker>): List<SonosSpeaker> {
        return speakers.sortedWith(
            compareByDescending<SonosSpeaker> { it.isTvSoundbar }
                .thenBy { it.roomName.lowercase() }
        )
    }

    private fun runSsdpSearch(timeoutMs: Int): Set<String> {
        val foundIps = LinkedHashSet<String>()
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply {
                reuseAddress = true
                broadcast = true
                soTimeout = 350
            }
            val targetAddr = InetAddress.getByName(SSDP_MULTICAST_HOST)
            val packet = DatagramPacket(
                SSDP_SEARCH_PAYLOAD,
                SSDP_SEARCH_PAYLOAD.size,
                targetAddr,
                SSDP_PORT
            )

            // Send 2 bursts spaced slightly apart to cover UDP loss on Wi-Fi
            repeat(2) { attempt ->
                try {
                    socket.send(packet)
                } catch (_: Throwable) {
                }
                if (attempt == 0) {
                    collectUdpReplies(socket, durationMs = 300, into = foundIps)
                }
            }
            collectUdpReplies(socket, durationMs = (timeoutMs - 300).coerceAtLeast(400), into = foundIps)
        } catch (_: Throwable) {
        } finally {
            try {
                socket?.close()
            } catch (_: Throwable) {
            }
        }
        return foundIps
    }

    private fun collectUdpReplies(
        socket: DatagramSocket,
        durationMs: Int,
        into: MutableSet<String>
    ) {
        val deadline = System.currentTimeMillis() + durationMs
        val buf = ByteArray(2048)
        while (System.currentTimeMillis() < deadline) {
            try {
                val recv = DatagramPacket(buf, buf.size)
                socket.receive(recv)
                val text = String(recv.data, 0, recv.length, Charsets.UTF_8)
                val senderIp = recv.address?.hostAddress.orEmpty()
                parseSsdpPacketForSonosIp(text, senderIp)?.let { into.add(it) }
            } catch (_: SocketTimeoutException) {
                // Loop until deadline
            } catch (_: Throwable) {
                break
            }
        }
    }

    private fun queryTopologyFromCandidates(ips: Collection<String>): List<SonosSpeaker> {
        for (ip in ips) {
            try {
                val speakers = SonosSoapClient.fetchZoneGroupTopology(ip)
                if (speakers.isNotEmpty()) {
                    return speakers
                }
            } catch (_: Throwable) {
            }
        }
        return emptyList()
    }

    private suspend fun enrichDirectResponders(ips: Collection<String>): List<SonosSpeaker> = coroutineScope {
        ips.map { ip ->
            async {
                val desc = SonosSoapClient.fetchDeviceDescription(ip, timeoutMs = 1000) ?: return@async null
                SonosSpeaker(
                    uuid = desc.uuid,
                    roomName = desc.roomName,
                    ip = ip,
                    modelName = desc.modelName,
                    isTvSoundbar = SonosSpeaker.detectTvCapableModel(
                        modelName = desc.modelName,
                        roomName = desc.roomName
                    )
                )
            }
        }.awaitAll().filterNotNull().distinctBy { it.uuid.ifBlank { it.ip } }
    }

    private suspend fun enrichModelsAndTvDetection(speakers: List<SonosSpeaker>): List<SonosSpeaker> = coroutineScope {
        speakers.map { speaker ->
            async {
                val desc = SonosSoapClient.fetchDeviceDescription(speaker.ip, timeoutMs = 900)
                val currentUri = SonosSoapClient.getCurrentTransportUri(speaker.ip)
                val realModel = desc?.modelName?.takeIf { it.isNotBlank() } ?: speaker.modelName
                val isTv = speaker.isTvSoundbar ||
                    SonosSpeaker.detectTvCapableModel(
                        modelName = realModel,
                        roomName = speaker.roomName,
                        currentUri = currentUri
                    ) ||
                    (SonosSoapClient.getNightMode(speaker.ip) != null)
                speaker.copy(
                    modelName = realModel,
                    isTvSoundbar = isTv
                )
            }
        }.awaitAll()
    }

    private suspend fun scanLocalSubnetForFirstSonos(context: Context): String? = coroutineScope {
        val localIp = findLocalWifiIpv4(context) ?: return@coroutineScope null
        val prefix = localIp.substringBeforeLast(".", missingDelimiterValue = "")
        if (prefix.isBlank()) return@coroutineScope null

        val semaphore = Semaphore(36)
        val candidates = (1..254).map { host -> "$prefix.$host" }.filter { it != localIp }

        val hits = candidates.map { candidateIp ->
            async {
                semaphore.withPermit {
                    if (!isTcpPortOpen(candidateIp, SonosSoapClient.SONOS_PORT, timeoutMs = 240)) {
                        return@withPermit null
                    }
                    val desc = SonosSoapClient.fetchDeviceDescription(candidateIp, timeoutMs = 800)
                    if (desc != null) candidateIp else null
                }
            }
        }.awaitAll().filterNotNull()

        hits.firstOrNull()
    }

    private fun isTcpPortOpen(ip: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(ip, port), timeoutMs)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun findLocalWifiIpv4(context: Context): String? {
        try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            val ipInt = wm?.connectionInfo?.ipAddress ?: 0
            if (ipInt != 0) {
                val b1 = ipInt and 0xff
                val b2 = (ipInt shr 8) and 0xff
                val b3 = (ipInt shr 16) and 0xff
                val b4 = (ipInt shr 24) and 0xff
                val formatted = "$b1.$b2.$b3.$b4"
                if (formatted != "0.0.0.0" && !formatted.startsWith("127.")) {
                    return formatted
                }
            }
        } catch (_: Throwable) {
        }

        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            for (nif in interfaces.toList()) {
                if (!nif.isUp || nif.isLoopback || nif.isPointToPoint) continue
                for (addr in nif.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        return addr.hostAddress
                    }
                }
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun acquireMulticastLockSafely(context: Context): WifiManager.MulticastLock? {
        return try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            wm?.createMulticastLock("sonos_ssdp_lock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun releaseMulticastLockSafely(lock: WifiManager.MulticastLock?) {
        try {
            if (lock?.isHeld == true) {
                lock.release()
            }
        } catch (_: Throwable) {
        }
    }
}
