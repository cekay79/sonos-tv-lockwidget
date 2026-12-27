package de.cekay.sonostvwidget.sonos

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class SonosSoapAndDiscoveryTest {

    private lateinit var serverSocket: ServerSocket
    private val executor = Executors.newCachedThreadPool()
    private val running = AtomicBoolean(true)
    private var mockPort: Int = 0

    private val currentVolume = AtomicInteger(24)
    private val currentMute = AtomicBoolean(false)
    private val currentNightMode = AtomicBoolean(false)
    private val currentDialogLevel = AtomicBoolean(false)
    private val supportArcUltraSpeechTag = AtomicBoolean(false)
    private val currentTransportUri = AtomicReference("x-sonos-spotify:track123")

    @Before
    fun setUp() {
        serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        mockPort = serverSocket.localPort
        executor.submit {
            while (running.get() && !serverSocket.isClosed) {
                try {
                    val client = serverSocket.accept()
                    executor.submit { handleClient(client) }
                } catch (_: Throwable) {
                    break
                }
            }
        }
    }

    @After
    fun tearDown() {
        running.set(false)
        try {
            serverSocket.close()
        } catch (_: Throwable) {
        }
        executor.shutdownNow()
    }

    @Test
    fun `volume relative adjustment and safety max limit work end-to-end over SOAP`() {
        assertEquals(24, SonosSoapClient.getVolume("127.0.0.1", port = mockPort))

        val afterUp = SonosSoapClient.adjustRelativeVolume("127.0.0.1", delta = +5, maxLimit = 70, port = mockPort)
        assertEquals(29, afterUp)

        // Attempt to exceed safety cap (70%) via +50 jump -> must clamp to 70%
        val clamped = SonosSoapClient.adjustRelativeVolume("127.0.0.1", delta = +50, maxLimit = 70, port = mockPort)
        assertEquals(70, clamped)
        assertEquals(70, SonosSoapClient.getVolume("127.0.0.1", port = mockPort))

        // Group volume falls back gracefully on UPnP error 701
        val fallbackVol = SonosSoapClient.adjustRelativeVolume(
            "127.0.0.1",
            delta = -10,
            maxLimit = 70,
            useGroup = true,
            port = mockPort
        )
        assertEquals(60, fallbackVol)
    }

    @Test
    fun `mute night mode speech enhancement fallback and TV HDMI input switching work`() {
        assertFalse(SonosSoapClient.getMute("127.0.0.1", port = mockPort))
        assertTrue(SonosSoapClient.setMute("127.0.0.1", desiredMute = true, port = mockPort))
        assertTrue(SonosSoapClient.getMute("127.0.0.1", port = mockPort))

        // Night mode
        assertEquals(false, SonosSoapClient.getNightMode("127.0.0.1", port = mockPort))
        assertTrue(SonosSoapClient.setNightMode("127.0.0.1", enabled = true, port = mockPort))
        assertEquals(true, SonosSoapClient.getNightMode("127.0.0.1", port = mockPort))

        // Classic Beam/Arc Speech Enhancement fallback (SpeechEnhanceEnabled 701 -> DialogLevel)
        supportArcUltraSpeechTag.set(false)
        assertEquals(false, SonosSoapClient.getSpeechEnhancement("127.0.0.1", port = mockPort))
        assertTrue(SonosSoapClient.setSpeechEnhancement("127.0.0.1", enabled = true, port = mockPort))
        assertEquals(true, SonosSoapClient.getSpeechEnhancement("127.0.0.1", port = mockPort))

        // Arc Ultra SpeechEnhanceEnabled primary tag
        supportArcUltraSpeechTag.set(true)
        assertFalse(SonosSoapClient.setSpeechEnhancement("127.0.0.1", enabled = false, port = mockPort))
        assertEquals(false, SonosSoapClient.getSpeechEnhancement("127.0.0.1", port = mockPort))

        // Switch from Spotify back to TV HDMI/SPDIF input
        val initialUri = SonosSoapClient.getCurrentTransportUri("127.0.0.1", port = mockPort)
        assertFalse(SonosSoapClient.classifyTransportLabel(initialUri, true).first)

        SonosSoapClient.switchToTvInput("127.0.0.1", "uuid:RINCON_347E5C9129B101400", port = mockPort)
        val tvUri = SonosSoapClient.getCurrentTransportUri("127.0.0.1", port = mockPort)
        assertEquals("x-sonos-htastream:RINCON_347E5C9129B101400:spdif", tvUri)
        assertTrue(SonosSoapClient.classifyTransportLabel(tvUri, true).first)
    }

    @Test
    fun `zone group topology filters invisible subwoofers and sorts TV soundbar first`() {
        val desc = SonosSoapClient.fetchDeviceDescription("127.0.0.1", port = mockPort)
        assertNotNull(desc)
        assertEquals("Wohnzimmer", desc!!.roomName)
        assertEquals("Sonos Beam", desc.modelName)
        assertEquals("RINCON_347E5C9129B101400", desc.uuid)

        val topology = SonosSoapClient.fetchZoneGroupTopology("127.0.0.1", port = mockPort)
        assertEquals(2, topology.size) // Invisible Sub filtered out!

        val sorted = SonosDiscovery.sortTvSoundbarsFirst(topology)
        assertEquals("Wohnzimmer", sorted[0].roomName)
        assertTrue(sorted[0].isTvSoundbar)
        assertEquals("192.168.178.45", sorted[0].ip)
        assertEquals("Küche", sorted[1].roomName)
    }

    @Test
    fun `ssdp packet parser extracts Sonos ZonePlayer IP cleanly`() {
        val rawSsdp = """
            HTTP/1.1 200 OK
            CACHE-CONTROL: max-age = 1800
            EXT:
            LOCATION: http://192.168.178.45:1400/xml/device_description.xml
            SERVER: Linux UPnP/1.0 Sonos/86.7-77050 (ZPS14)
            ST: urn:schemas-upnp-org:device:ZonePlayer:1
            USN: uuid:RINCON_347E5C9129B101400::urn:schemas-upnp-org:device:ZonePlayer:1
        """.trimIndent()

        val ip = SonosDiscovery.parseSsdpPacketForSonosIp(rawSsdp, "192.168.178.99")
        assertEquals("192.168.178.45", ip)
        assertEquals("192.168.178.45", SonosDiscovery.sanitizeIpInput("http://192.168.178.45:1400/status"))
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 2000
            val input = BufferedInputStream(s.getInputStream())
            val headerBytes = ByteArrayOutputStream()
            var prev3 = -1
            var prev2 = -1
            var prev1 = -1
            while (true) {
                val b = input.read()
                if (b == -1) break
                headerBytes.write(b)
                if (prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) {
                    break
                }
                prev3 = prev2
                prev2 = prev1
                prev1 = b
            }

            val headerText = headerBytes.toString(Charsets.UTF_8.name())
            val lines = headerText.split("\r\n")
            val reqLine = lines.firstOrNull().orEmpty().split(" ")
            val path = reqLine.getOrNull(1).orEmpty()

            val headers = lines.drop(1)
                .filter { it.contains(":") }
                .associate {
                    val k = it.substringBefore(":").trim().lowercase()
                    val v = it.substringAfter(":").trim()
                    k to v
                }

            val contentLen = headers["content-length"]?.toIntOrNull() ?: 0
            val bodyBytes = ByteArray(contentLen)
            var readTotal = 0
            while (readTotal < contentLen) {
                val n = input.read(bodyBytes, readTotal, contentLen - readTotal)
                if (n <= 0) break
                readTotal += n
            }
            val body = String(bodyBytes, 0, readTotal, Charsets.UTF_8)
            val soapAction = headers["soapaction"].orEmpty().trim('"')

            val (status, respXml) = routeRequest(path, soapAction, body)
            val respBytes = respXml.toByteArray(Charsets.UTF_8)
            val statusText = if (status == 200) "OK" else "Internal Server Error"
            val httpResp = "HTTP/1.1 $status $statusText\r\n" +
                "Content-Type: text/xml; charset=\"utf-8\"\r\n" +
                "Content-Length: ${respBytes.size}\r\n" +
                "Connection: close\r\n\r\n"

            val out = s.getOutputStream()
            out.write(httpResp.toByteArray(Charsets.US_ASCII))
            out.write(respBytes)
            out.flush()
        }
    }

    private fun routeRequest(path: String, action: String, body: String): Pair<Int, String> {
        return when (path) {
            "/xml/device_description.xml" -> 200 to """<?xml version="1.0" encoding="utf-8" ?>
<root xmlns="urn:schemas-upnp-org:device-1-0">
  <device>
    <deviceType>urn:schemas-upnp-org:device:ZonePlayer:1</deviceType>
    <roomName>Wohnzimmer</roomName>
    <displayName>Beam</displayName>
    <modelName>Sonos Beam</modelName>
    <UDN>uuid:RINCON_347E5C9129B101400</UDN>
  </device>
</root>"""

            "/MediaRenderer/RenderingControl/Control" -> when {
                action.endsWith("#GetVolume") ->
                    soapOk("GetVolumeResponse", "urn:schemas-upnp-org:service:RenderingControl:1", "<CurrentVolume>${currentVolume.get()}</CurrentVolume>")
                action.endsWith("#SetVolume") -> {
                    val desired = SonosSoapClient.extractTagText(body, "DesiredVolume")!!.toInt()
                    currentVolume.set(desired.coerceIn(0, 100))
                    soapOk("SetVolumeResponse", "urn:schemas-upnp-org:service:RenderingControl:1", "")
                }
                action.endsWith("#SetRelativeVolume") -> {
                    val adj = SonosSoapClient.extractTagText(body, "Adjustment")!!.toInt()
                    val updated = (currentVolume.get() + adj).coerceIn(0, 100)
                    currentVolume.set(updated)
                    soapOk("SetRelativeVolumeResponse", "urn:schemas-upnp-org:service:RenderingControl:1", "<NewVolume>$updated</NewVolume>")
                }
                action.endsWith("#GetMute") -> {
                    val m = if (currentMute.get()) "1" else "0"
                    soapOk("GetMuteResponse", "urn:schemas-upnp-org:service:RenderingControl:1", "<CurrentMute>$m</CurrentMute>")
                }
                action.endsWith("#SetMute") -> {
                    currentMute.set(SonosSoapClient.extractTagText(body, "DesiredMute") == "1")
                    soapOk("SetMuteResponse", "urn:schemas-upnp-org:service:RenderingControl:1", "")
                }
                action.endsWith("#GetEQ") -> {
                    when (SonosSoapClient.extractTagText(body, "EQType")) {
                        "NightMode" -> soapOk("GetEQResponse", "urn:schemas-upnp-org:service:RenderingControl:1", "<CurrentValue>${if (currentNightMode.get()) "1" else "0"}</CurrentValue>")
                        "SpeechEnhanceEnabled" -> if (supportArcUltraSpeechTag.get()) {
                            soapOk("GetEQResponse", "urn:schemas-upnp-org:service:RenderingControl:1", "<CurrentValue>${if (currentDialogLevel.get()) "1" else "0"}</CurrentValue>")
                        } else upnpFault(701)
                        "DialogLevel" -> soapOk("GetEQResponse", "urn:schemas-upnp-org:service:RenderingControl:1", "<CurrentValue>${if (currentDialogLevel.get()) "1" else "0"}</CurrentValue>")
                        else -> upnpFault(402)
                    }
                }
                action.endsWith("#SetEQ") -> {
                    val desired = SonosSoapClient.extractTagText(body, "DesiredValue") == "1"
                    when (SonosSoapClient.extractTagText(body, "EQType")) {
                        "NightMode" -> {
                            currentNightMode.set(desired)
                            soapOk("SetEQResponse", "urn:schemas-upnp-org:service:RenderingControl:1", "")
                        }
                        "SpeechEnhanceEnabled" -> if (supportArcUltraSpeechTag.get()) {
                            currentDialogLevel.set(desired)
                            soapOk("SetEQResponse", "urn:schemas-upnp-org:service:RenderingControl:1", "")
                        } else upnpFault(701)
                        "DialogLevel" -> {
                            currentDialogLevel.set(desired)
                            soapOk("SetEQResponse", "urn:schemas-upnp-org:service:RenderingControl:1", "")
                        }
                        else -> upnpFault(402)
                    }
                }
                else -> upnpFault(401)
            }

            "/MediaRenderer/GroupRenderingControl/Control" -> upnpFault(701)

            "/MediaRenderer/AVTransport/Control" -> when {
                action.endsWith("#GetMediaInfo") ->
                    soapOk("GetMediaInfoResponse", "urn:schemas-upnp-org:service:AVTransport:1", "<NrTracks>1</NrTracks><CurrentURI>${currentTransportUri.get()}</CurrentURI>")
                action.endsWith("#SetAVTransportURI") -> {
                    currentTransportUri.set(SonosSoapClient.extractTagText(body, "CurrentURI").orEmpty())
                    soapOk("SetAVTransportURIResponse", "urn:schemas-upnp-org:service:AVTransport:1", "")
                }
                action.endsWith("#Play") ->
                    soapOk("PlayResponse", "urn:schemas-upnp-org:service:AVTransport:1", "")
                else -> upnpFault(401)
            }

            "/ZoneGroupTopology/Control" -> {
                val innerTopology = """
                    <ZoneGroupState>
                      <ZoneGroups>
                        <ZoneGroup Coordinator="RINCON_347E5C9129B101400" ID="RINCON_347E5C9129B101400:42">
                          <ZoneGroupMember UUID="RINCON_347E5C9129B101400"
                              Location="http://192.168.178.45:1400/xml/device_description.xml"
                              ZoneName="Wohnzimmer"
                              Invisible="0"
                              HTSatChanMapSet="RINCON_347E5C9129B101400:LF,RF;RINCON_SUB123:SW" />
                          <ZoneGroupMember UUID="RINCON_SUB123"
                              Location="http://192.168.178.46:1400/xml/device_description.xml"
                              ZoneName="Wohnzimmer"
                              Invisible="1" />
                        </ZoneGroup>
                        <ZoneGroup Coordinator="RINCON_KITCHEN999" ID="RINCON_KITCHEN999:7">
                          <ZoneGroupMember UUID="RINCON_KITCHEN999"
                              Location="http://192.168.178.50:1400/xml/device_description.xml"
                              ZoneName="Küche"
                              Invisible="0" />
                        </ZoneGroup>
                      </ZoneGroups>
                    </ZoneGroupState>
                """.trimIndent()
                val escaped = innerTopology
                    .replace("&", "&amp;")
                    .replace("<", "&lt;")
                    .replace(">", "&gt;")
                    .replace("\"", "&quot;")
                soapOk("GetZoneGroupStateResponse", "urn:schemas-upnp-org:service:ZoneGroupTopology:1", "<ZoneGroupState>$escaped</ZoneGroupState>")
            }

            else -> upnpFault(404)
        }
    }

    private fun soapOk(responseTag: String, urn: String, innerXml: String): Pair<Int, String> {
        return 200 to """<?xml version="1.0"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <u:$responseTag xmlns:u="$urn">$innerXml</u:$responseTag>
  </s:Body>
</s:Envelope>"""
    }

    private fun upnpFault(errorCode: Int): Pair<Int, String> {
        return 500 to """<?xml version="1.0"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
  <s:Body>
    <s:Fault>
      <detail><UPnPError><errorCode>$errorCode</errorCode></UPnPError></detail>
    </s:Fault>
  </s:Body>
</s:Envelope>"""
    }
}
