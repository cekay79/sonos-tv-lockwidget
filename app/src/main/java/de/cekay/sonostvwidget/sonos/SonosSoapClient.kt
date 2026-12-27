package de.cekay.sonostvwidget.sonos

import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.IOException
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import javax.xml.parsers.DocumentBuilderFactory

class SonosUpnpException(
    val httpCode: Int,
    val upnpErrorCode: String?,
    message: String
) : IOException(message)

object SonosSoapClient {

    const val SONOS_PORT = 1400

    private const val RENDERING_CONTROL_PATH = "/MediaRenderer/RenderingControl/Control"
    private const val RENDERING_CONTROL_URN = "urn:schemas-upnp-org:service:RenderingControl:1"

    private const val GROUP_RENDERING_CONTROL_PATH = "/MediaRenderer/GroupRenderingControl/Control"
    private const val GROUP_RENDERING_CONTROL_URN = "urn:schemas-upnp-org:service:GroupRenderingControl:1"

    private const val AV_TRANSPORT_PATH = "/MediaRenderer/AVTransport/Control"
    private const val AV_TRANSPORT_URN = "urn:schemas-upnp-org:service:AVTransport:1"

    private const val ZONE_GROUP_TOPOLOGY_PATH = "/ZoneGroupTopology/Control"
    private const val ZONE_GROUP_TOPOLOGY_URN = "urn:schemas-upnp-org:service:ZoneGroupTopology:1"

    data class DeviceDescription(
        val ip: String,
        val uuid: String,
        val roomName: String,
        val modelName: String
    )

    fun buildSoapEnvelope(serviceUrn: String, action: String, innerArgsXml: String): String {
        return """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <u:$action xmlns:u="$serviceUrn">$innerArgsXml</u:$action>
  </s:Body>
</s:Envelope>"""
    }

    fun getVolume(ip: String, useGroup: Boolean = false, port: Int = SONOS_PORT): Int {
        if (useGroup) {
            try {
                val xml = postSoap(
                    ip = ip,
                    port = port,
                    controlPath = GROUP_RENDERING_CONTROL_PATH,
                    serviceUrn = GROUP_RENDERING_CONTROL_URN,
                    action = "GetGroupVolume",
                    argsXml = "<InstanceID>0</InstanceID>"
                )
                extractTagText(xml, "CurrentVolume")?.toIntOrNull()?.let {
                    return it.coerceIn(0, 100)
                }
            } catch (_: SonosUpnpException) {
                // Fall back to player RenderingControl if speaker is not group coordinator
            }
        }
        val xml = postSoap(
            ip = ip,
            port = port,
            controlPath = RENDERING_CONTROL_PATH,
            serviceUrn = RENDERING_CONTROL_URN,
            action = "GetVolume",
            argsXml = "<InstanceID>0</InstanceID><Channel>Master</Channel>"
        )
        return (extractTagText(xml, "CurrentVolume")?.toIntOrNull() ?: 0).coerceIn(0, 100)
    }

    fun setVolume(
        ip: String,
        desiredVolume: Int,
        maxLimit: Int = 100,
        useGroup: Boolean = false,
        port: Int = SONOS_PORT
    ): Int {
        val clamped = desiredVolume.coerceIn(0, maxLimit.coerceIn(10, 100))
        if (useGroup) {
            try {
                snapshotGroupVolumeSafely(ip, port)
                postSoap(
                    ip = ip,
                    port = port,
                    controlPath = GROUP_RENDERING_CONTROL_PATH,
                    serviceUrn = GROUP_RENDERING_CONTROL_URN,
                    action = "SetGroupVolume",
                    argsXml = "<InstanceID>0</InstanceID><DesiredVolume>$clamped</DesiredVolume>"
                )
                return clamped
            } catch (_: SonosUpnpException) {
                // Fall back to single-speaker RenderingControl
            }
        }
        postSoap(
            ip = ip,
            port = port,
            controlPath = RENDERING_CONTROL_PATH,
            serviceUrn = RENDERING_CONTROL_URN,
            action = "SetVolume",
            argsXml = "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredVolume>$clamped</DesiredVolume>"
        )
        return clamped
    }

    fun adjustRelativeVolume(
        ip: String,
        delta: Int,
        maxLimit: Int = 100,
        useGroup: Boolean = false,
        port: Int = SONOS_PORT
    ): Int {
        val cap = maxLimit.coerceIn(10, 100)
        val boundedDelta = delta.coerceIn(-100, 100)

        if (useGroup) {
            try {
                snapshotGroupVolumeSafely(ip, port)
                val xml = postSoap(
                    ip = ip,
                    port = port,
                    controlPath = GROUP_RENDERING_CONTROL_PATH,
                    serviceUrn = GROUP_RENDERING_CONTROL_URN,
                    action = "SetRelativeGroupVolume",
                    argsXml = "<InstanceID>0</InstanceID><Adjustment>$boundedDelta</Adjustment>"
                )
                val newVol = (extractTagText(xml, "NewVolume")?.toIntOrNull() ?: getVolume(ip, true, port))
                    .coerceIn(0, 100)
                if (boundedDelta > 0 && newVol > cap) {
                    return setVolume(ip, cap, cap, useGroup = true, port = port)
                }
                return newVol
            } catch (_: SonosUpnpException) {
                // Fall back to single-speaker RenderingControl
            }
        }

        val xml = postSoap(
            ip = ip,
            port = port,
            controlPath = RENDERING_CONTROL_PATH,
            serviceUrn = RENDERING_CONTROL_URN,
            action = "SetRelativeVolume",
            argsXml = "<InstanceID>0</InstanceID><Channel>Master</Channel><Adjustment>$boundedDelta</Adjustment>"
        )
        val newVol = (extractTagText(xml, "NewVolume")?.toIntOrNull() ?: getVolume(ip, false, port))
            .coerceIn(0, 100)
        if (boundedDelta > 0 && newVol > cap) {
            return setVolume(ip, cap, cap, useGroup = false, port = port)
        }
        return newVol
    }

    fun getMute(ip: String, useGroup: Boolean = false, port: Int = SONOS_PORT): Boolean {
        if (useGroup) {
            try {
                val xml = postSoap(
                    ip = ip,
                    port = port,
                    controlPath = GROUP_RENDERING_CONTROL_PATH,
                    serviceUrn = GROUP_RENDERING_CONTROL_URN,
                    action = "GetGroupMute",
                    argsXml = "<InstanceID>0</InstanceID>"
                )
                extractTagText(xml, "CurrentMute")?.let {
                    return it == "1" || it.equals("true", ignoreCase = true)
                }
            } catch (_: SonosUpnpException) {
            }
        }
        val xml = postSoap(
            ip = ip,
            port = port,
            controlPath = RENDERING_CONTROL_PATH,
            serviceUrn = RENDERING_CONTROL_URN,
            action = "GetMute",
            argsXml = "<InstanceID>0</InstanceID><Channel>Master</Channel>"
        )
        val raw = extractTagText(xml, "CurrentMute").orEmpty()
        return raw == "1" || raw.equals("true", ignoreCase = true)
    }

    fun setMute(ip: String, desiredMute: Boolean, useGroup: Boolean = false, port: Int = SONOS_PORT): Boolean {
        val flag = if (desiredMute) "1" else "0"
        if (useGroup) {
            try {
                postSoap(
                    ip = ip,
                    port = port,
                    controlPath = GROUP_RENDERING_CONTROL_PATH,
                    serviceUrn = GROUP_RENDERING_CONTROL_URN,
                    action = "SetGroupMute",
                    argsXml = "<InstanceID>0</InstanceID><DesiredMute>$flag</DesiredMute>"
                )
                return desiredMute
            } catch (_: SonosUpnpException) {
            }
        }
        postSoap(
            ip = ip,
            port = port,
            controlPath = RENDERING_CONTROL_PATH,
            serviceUrn = RENDERING_CONTROL_URN,
            action = "SetMute",
            argsXml = "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredMute>$flag</DesiredMute>"
        )
        return desiredMute
    }

    fun getNightMode(ip: String, port: Int = SONOS_PORT): Boolean? {
        return try {
            val xml = postSoap(
                ip = ip,
                port = port,
                controlPath = RENDERING_CONTROL_PATH,
                serviceUrn = RENDERING_CONTROL_URN,
                action = "GetEQ",
                argsXml = "<InstanceID>0</InstanceID><EQType>NightMode</EQType>"
            )
            val v = extractTagText(xml, "CurrentValue") ?: return null
            v == "1" || v.equals("true", ignoreCase = true)
        } catch (_: Throwable) {
            null
        }
    }

    fun setNightMode(ip: String, enabled: Boolean, port: Int = SONOS_PORT): Boolean {
        val flag = if (enabled) "1" else "0"
        postSoap(
            ip = ip,
            port = port,
            controlPath = RENDERING_CONTROL_PATH,
            serviceUrn = RENDERING_CONTROL_URN,
            action = "SetEQ",
            argsXml = "<InstanceID>0</InstanceID><EQType>NightMode</EQType><DesiredValue>$flag</DesiredValue>"
        )
        return enabled
    }

    /**
     * Supports both Arc Ultra (`SpeechEnhanceEnabled`) and classic Sonos HT soundbars
     * (`DialogLevel` 0/1 on Beam, Arc, Ray, Playbar, Playbase, Amp).
     */
    fun getSpeechEnhancement(ip: String, port: Int = SONOS_PORT): Boolean? {
        try {
            val ultraXml = postSoap(
                ip = ip,
                port = port,
                controlPath = RENDERING_CONTROL_PATH,
                serviceUrn = RENDERING_CONTROL_URN,
                action = "GetEQ",
                argsXml = "<InstanceID>0</InstanceID><EQType>SpeechEnhanceEnabled</EQType>"
            )
            extractTagText(ultraXml, "CurrentValue")?.let { v ->
                return v == "1" || v.equals("true", ignoreCase = true)
            }
        } catch (_: Throwable) {
        }

        return try {
            val classicXml = postSoap(
                ip = ip,
                port = port,
                controlPath = RENDERING_CONTROL_PATH,
                serviceUrn = RENDERING_CONTROL_URN,
                action = "GetEQ",
                argsXml = "<InstanceID>0</InstanceID><EQType>DialogLevel</EQType>"
            )
            val v = extractTagText(classicXml, "CurrentValue") ?: return null
            v == "1" || v.equals("true", ignoreCase = true)
        } catch (_: Throwable) {
            null
        }
    }

    fun setSpeechEnhancement(ip: String, enabled: Boolean, port: Int = SONOS_PORT): Boolean {
        val flag = if (enabled) "1" else "0"
        try {
            postSoap(
                ip = ip,
                port = port,
                controlPath = RENDERING_CONTROL_PATH,
                serviceUrn = RENDERING_CONTROL_URN,
                action = "SetEQ",
                argsXml = "<InstanceID>0</InstanceID><EQType>SpeechEnhanceEnabled</EQType><DesiredValue>$flag</DesiredValue>"
            )
            return enabled
        } catch (_: Throwable) {
        }

        postSoap(
            ip = ip,
            port = port,
            controlPath = RENDERING_CONTROL_PATH,
            serviceUrn = RENDERING_CONTROL_URN,
            action = "SetEQ",
            argsXml = "<InstanceID>0</InstanceID><EQType>DialogLevel</EQType><DesiredValue>$flag</DesiredValue>"
        )
        return enabled
    }

    fun getCurrentTransportUri(ip: String, port: Int = SONOS_PORT): String {
        return try {
            val xml = postSoap(
                ip = ip,
                port = port,
                controlPath = AV_TRANSPORT_PATH,
                serviceUrn = AV_TRANSPORT_URN,
                action = "GetMediaInfo",
                argsXml = "<InstanceID>0</InstanceID>"
            )
            extractTagText(xml, "CurrentURI").orEmpty()
        } catch (_: Throwable) {
            ""
        }
    }

    fun switchToTvInput(ip: String, speakerUuid: String, port: Int = SONOS_PORT) {
        val cleanUuid = speakerUuid.removePrefix("uuid:").trim()
        if (cleanUuid.isBlank()) {
            throw IllegalStateException("Speaker-UUID fehlt für TV-Eingangsumschaltung.")
        }
        val tvUri = "x-sonos-htastream:$cleanUuid:spdif"
        postSoap(
            ip = ip,
            port = port,
            controlPath = AV_TRANSPORT_PATH,
            serviceUrn = AV_TRANSPORT_URN,
            action = "SetAVTransportURI",
            argsXml = "<InstanceID>0</InstanceID><CurrentURI>$tvUri</CurrentURI><CurrentURIMetaData></CurrentURIMetaData>"
        )
        try {
            postSoap(
                ip = ip,
                port = port,
                controlPath = AV_TRANSPORT_PATH,
                serviceUrn = AV_TRANSPORT_URN,
                action = "Play",
                argsXml = "<InstanceID>0</InstanceID><Speed>1</Speed>"
            )
        } catch (_: Throwable) {
            // TV stream starts automatically once HDMI ARC/eARC or optical signal is active
        }
    }

    fun fetchDeviceDescription(ip: String, timeoutMs: Int = 1200, port: Int = SONOS_PORT): DeviceDescription? {
        val url = "http://$ip:$port/xml/device_description.xml"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            useCaches = false
            setRequestProperty("Connection", "close")
        }
        return try {
            if (conn.responseCode !in 200..299) return null
            val xml = conn.inputStream.bufferedReader().use { it.readText() }
            parseDeviceDescriptionXml(ip, xml)
        } catch (_: Throwable) {
            null
        } finally {
            conn.disconnect()
        }
    }

    fun parseDeviceDescriptionXml(ip: String, xml: String): DeviceDescription? {
        if (!xml.contains("Sonos", ignoreCase = true) && !xml.contains("ZonePlayer", ignoreCase = true)) {
            return null
        }
        val roomName = extractTagText(xml, "roomName")?.trim().orEmpty()
        val modelName = extractTagText(xml, "modelName")?.trim().orEmpty()
            .ifBlank { extractTagText(xml, "displayName")?.trim().orEmpty() }
            .ifBlank { "Sonos Speaker" }
        val udnRaw = extractTagText(xml, "UDN")?.trim().orEmpty()
        val uuid = udnRaw.removePrefix("uuid:").trim()
        if (roomName.isBlank() && uuid.isBlank()) return null
        return DeviceDescription(
            ip = ip,
            uuid = uuid,
            roomName = roomName.ifBlank { modelName },
            modelName = modelName
        )
    }

    fun fetchZoneGroupTopology(ip: String, port: Int = SONOS_PORT): List<SonosSpeaker> {
        val outerXml = postSoap(
            ip = ip,
            port = port,
            controlPath = ZONE_GROUP_TOPOLOGY_PATH,
            serviceUrn = ZONE_GROUP_TOPOLOGY_URN,
            action = "GetZoneGroupState",
            argsXml = ""
        )
        val innerEscaped = extractTagText(outerXml, "ZoneGroupState") ?: return emptyList()
        val unescaped = unescapeXmlEntities(innerEscaped)
        return parseZoneGroupStateXml(unescaped)
    }

    fun parseZoneGroupStateXml(zoneGroupXml: String): List<SonosSpeaker> {
        if (zoneGroupXml.isBlank()) return emptyList()

        data class RawMember(
            val uuid: String,
            val roomName: String,
            val ip: String,
            val invisible: Boolean,
            val hasHtSatMap: Boolean,
            val coordinatorUuid: String
        )

        val groups = mutableListOf<List<RawMember>>()

        try {
            val dbf = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                try {
                    setFeature("http://xml.org/sax/features/external-general-entities", false)
                    setFeature("http://xml.org/sax/features/external-parameter-entities", false)
                    setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
                } catch (_: Throwable) {
                }
            }
            val doc = dbf.newDocumentBuilder().parse(InputSource(StringReader(zoneGroupXml)))
            val groupNodes = doc.getElementsByTagName("ZoneGroup")
            for (gIdx in 0 until groupNodes.length) {
                val groupEl = groupNodes.item(gIdx) as? Element ?: continue
                val coordUuid = groupEl.getAttribute("Coordinator").orEmpty().trim()
                val memberNodes = groupEl.getElementsByTagName("ZoneGroupMember")
                val currentMembers = mutableListOf<RawMember>()
                for (mIdx in 0 until memberNodes.length) {
                    val memberEl = memberNodes.item(mIdx) as? Element ?: continue
                    // Only take direct ZoneGroupMember entries, ignoring nested <Satellite> nodes
                    if (memberEl.parentNode !== groupEl) continue
                    val uuid = memberEl.getAttribute("UUID").orEmpty().trim()
                    val zoneName = memberEl.getAttribute("ZoneName").orEmpty().trim()
                    val location = memberEl.getAttribute("Location").orEmpty().trim()
                    val invisible = memberEl.getAttribute("Invisible") == "1"
                    val htSatMap = memberEl.getAttribute("HTSatChanMapSet").orEmpty()
                    val channelMap = memberEl.getAttribute("ChannelMapSet").orEmpty()
                    val ip = extractIpFromLocation(location)
                    if (uuid.isNotBlank() && ip.isNotBlank()) {
                        currentMembers.add(
                            RawMember(
                                uuid = uuid,
                                roomName = zoneName.ifBlank { "Sonos ($ip)" },
                                ip = ip,
                                invisible = invisible,
                                hasHtSatMap = htSatMap.isNotBlank() || channelMap.contains("SW"),
                                coordinatorUuid = coordUuid
                            )
                        )
                    }
                }
                if (currentMembers.isNotEmpty()) {
                    groups.add(currentMembers)
                }
            }
        } catch (_: Throwable) {
            return emptyList()
        }

        val speakers = mutableListOf<SonosSpeaker>()
        for (group in groups) {
            val coordinator = group.firstOrNull { it.uuid == group.first().coordinatorUuid }
                ?: group.firstOrNull { !it.invisible }
                ?: group.first()
            val visibleMembers = group.filter { !it.invisible }
            val visibleCount = visibleMembers.size.coerceAtLeast(1)

            for (member in visibleMembers) {
                speakers.add(
                    SonosSpeaker(
                        uuid = member.uuid,
                        roomName = member.roomName,
                        ip = member.ip,
                        coordinatorIp = coordinator.ip,
                        coordinatorUuid = coordinator.uuid,
                        modelName = if (member.hasHtSatMap) "Sonos Heimkino / TV" else "Sonos Speaker",
                        isTvSoundbar = SonosSpeaker.detectTvCapableModel(
                            modelName = "",
                            roomName = member.roomName,
                            hasHomeTheaterMap = member.hasHtSatMap
                        ),
                        groupMemberCount = visibleCount
                    )
                )
            }
        }
        return speakers.distinctBy { it.uuid }
    }

    fun classifyTransportLabel(currentUri: String, isTvSoundbar: Boolean): Pair<Boolean, String> {
        val lower = currentUri.lowercase()
        return when {
            lower.startsWith("x-sonos-htastream:") -> true to "TV-Ton aktiv (HDMI / Optisch)"
            lower.startsWith("x-rincon-stream:") -> true to "Line-In Eingang aktiv"
            lower.startsWith("x-rincon:") -> false to "In Sonos-Gruppe gekoppelt"
            lower.isNotBlank() -> false to "Musik / Streaming aktiv"
            isTvSoundbar -> false to "TV-Soundbar bereit"
            else -> false to "Sonos bereit"
        }
    }

    private fun snapshotGroupVolumeSafely(ip: String, port: Int = SONOS_PORT) {
        try {
            postSoap(
                ip = ip,
                port = port,
                controlPath = GROUP_RENDERING_CONTROL_PATH,
                serviceUrn = GROUP_RENDERING_CONTROL_URN,
                action = "SnapshotGroupVolume",
                argsXml = "<InstanceID>0</InstanceID>"
            )
        } catch (_: Throwable) {
        }
    }

    private fun postSoap(
        ip: String,
        port: Int = SONOS_PORT,
        controlPath: String,
        serviceUrn: String,
        action: String,
        argsXml: String,
        connectTimeoutMs: Int = 1500,
        readTimeoutMs: Int = 2200
    ): String {
        val url = "http://$ip:$port$controlPath"
        val bodyBytes = buildSoapEnvelope(serviceUrn, action, argsXml).toByteArray(Charsets.UTF_8)
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            useCaches = false
            setFixedLengthStreamingMode(bodyBytes.size)
            setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            setRequestProperty("SOAPACTION", "\"$serviceUrn#$action\"")
            setRequestProperty("Connection", "close")
        }
        return try {
            conn.outputStream.use { it.write(bodyBytes) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val errXml = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val upnpCode = extractTagText(errXml, "errorCode")
                throw SonosUpnpException(
                    httpCode = code,
                    upnpErrorCode = upnpCode,
                    message = "Sonos UPnP Fehler HTTP $code${if (upnpCode != null) " (Code $upnpCode)" else ""} bei $action"
                )
            }
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    fun extractIpFromLocation(locationUrl: String): String {
        return try {
            URL(locationUrl).host.orEmpty()
        } catch (_: Throwable) {
            Regex("""http://([0-9]+\.[0-9]+\.[0-9]+\.[0-9]+)""")
                .find(locationUrl)
                ?.groupValues
                ?.getOrNull(1)
                .orEmpty()
        }
    }

    fun extractTagText(xml: String, localTagName: String): String? {
        if (xml.isBlank()) return null
        val regex = Regex(
            """<(?:[A-Za-z0-9_]+:)?$localTagName(?:\s[^>]*)?>(.*?)</(?:[A-Za-z0-9_]+:)?$localTagName>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        return regex.find(xml)?.groupValues?.getOrNull(1)?.let { unescapeXmlEntities(it.trim()) }
    }

    fun unescapeXmlEntities(input: String): String {
        if (!input.contains('&')) return input
        return input
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
    }
}
