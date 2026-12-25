package ch.pedretti.roadbooker.core

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs

object GpxParser {
    private val wpPrefixMap = mapOf(
        "WPV" to WaypointType.WPV,
        "WPE" to WaypointType.WPE,
        "WPM" to WaypointType.WPM,
        "WPS" to WaypointType.WPS,
        "WPC" to WaypointType.WPC,
        "WPN" to WaypointType.WPN,
    )

    fun parse(xmlBytes: ByteArray, sourceName: String = "<memory>"): GpxData {
        val cleanBytes = if (
            xmlBytes.size >= 3 &&
            xmlBytes[0] == 0xEF.toByte() &&
            xmlBytes[1] == 0xBB.toByte() &&
            xmlBytes[2] == 0xBF.toByte()
        ) {
            xmlBytes.copyOfRange(3, xmlBytes.size)
        } else {
            xmlBytes
        }
        val preview = cleanBytes.toString(Charsets.UTF_8)
        if (preview.contains("<!DOCTYPE", ignoreCase = true) || preview.contains("<!ENTITY", ignoreCase = true)) {
            throw IllegalArgumentException("DOCTYPE/ENTITY declarations are not allowed in GPX ($sourceName)")
        }

        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isValidating = false
            isExpandEntityReferences = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }
        val doc = try {
            val builder = factory.newDocumentBuilder()
            builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
            builder.parse(ByteArrayInputStream(cleanBytes))
        } catch (exc: Exception) {
            throw IllegalArgumentException("Malformed GPX XML ($sourceName): ${exc.message}", exc)
        }
        val root = doc.documentElement
            ?: throw IllegalArgumentException("Empty GPX document ($sourceName)")
        val rootOk = root.localName?.equals("gpx", ignoreCase = true) == true ||
            root.tagName.equals("gpx", ignoreCase = true) ||
            root.tagName.endsWith(":gpx", true)
        if (!rootOk) {
            throw IllegalArgumentException("Not a valid GPX root element: <${root.tagName}>")
        }

        val tracks = mutableListOf<List<RawPoint>>()
        val trkNodes = root.getElementsByTagNameNS("*", "trk")
        for (i in 0 until trkNodes.length) {
            val trkEl = trkNodes.item(i) as? Element ?: continue
            val pts = mutableListOf<RawPoint>()
            val trkpts = trkEl.getElementsByTagNameNS("*", "trkpt")
            for (j in 0 until trkpts.length) {
                val ptEl = trkpts.item(j) as? Element ?: continue
                parseRawPoint(ptEl)?.let { pts.add(it) }
            }
            if (pts.isNotEmpty()) tracks.add(pts)
        }

        val routes = mutableListOf<List<RawPoint>>()
        if (tracks.isEmpty()) {
            val rteNodes = root.getElementsByTagNameNS("*", "rte")
            for (i in 0 until rteNodes.length) {
                val rteEl = rteNodes.item(i) as? Element ?: continue
                val pts = mutableListOf<RawPoint>()
                val rtepts = rteEl.getElementsByTagNameNS("*", "rtept")
                for (j in 0 until rtepts.length) {
                    val ptEl = rtepts.item(j) as? Element ?: continue
                    parseRawPoint(ptEl)?.let { pts.add(it) }
                }
                if (pts.isNotEmpty()) routes.add(pts)
            }
        }

        require(tracks.isNotEmpty() || routes.isNotEmpty()) {
            "No valid track or route points found in GPX ($sourceName)"
        }

        val waypoints = mutableListOf<Waypoint>()
        val wptNodes = root.getElementsByTagNameNS("*", "wpt")
        for (i in 0 until wptNodes.length) {
            val wptEl = wptNodes.item(i) as? Element ?: continue
            parseWaypoint(wptEl, waypoints.size + 1)?.let { waypoints.add(it) }
        }

        return GpxData(
            sourceName = sourceName,
            tracks = tracks,
            waypoints = waypoints,
            routes = routes,
        )
    }

    private fun parseRawPoint(el: Element): RawPoint? {
        val lat = el.getAttribute("lat").toDoubleOrNull() ?: return null
        val lon = el.getAttribute("lon").toDoubleOrNull() ?: return null
        if (!lat.isFinite() || !lon.isFinite() || abs(lat) > 90.0 || abs(lon) > 180.0) return null
        return RawPoint(
            lat = lat,
            lon = lon,
            ele = childText(el, "ele")?.toDoubleOrNull()?.takeIf { it.isFinite() },
            speedMps = childText(el, "speed")?.toDoubleOrNull()?.takeIf { it.isFinite() },
            courseDeg = childText(el, "course")?.toDoubleOrNull()?.takeIf { it.isFinite() },
        )
    }

    private fun inferWaypointType(name: String, comment: String?): WaypointType {
        for (token in listOf(name, comment.orEmpty())) {
            val first = token.trim().split(Regex("\\s+")).firstOrNull().orEmpty()
            val code = if (first.length >= 3) first.substring(0, 3).uppercase() else first.uppercase()
            wpPrefixMap[code]?.let { return it }
        }
        return WaypointType.WPV
    }

    private fun parseWaypoint(el: Element, seqNum: Int): Waypoint? {
        val lat = el.getAttribute("lat").toDoubleOrNull() ?: return null
        val lon = el.getAttribute("lon").toDoubleOrNull() ?: return null
        if (!lat.isFinite() || !lon.isFinite() || abs(lat) > 90.0 || abs(lon) > 180.0) return null
        val name = childText(el, "name").orEmpty()
        val comment = childText(el, "cmt")?.ifBlank { null } ?: childText(el, "desc")?.ifBlank { null }
        val ele = childText(el, "ele")?.toDoubleOrNull()?.takeIf { it.isFinite() }
        val wpType = inferWaypointType(name, comment)
        val (openR, valR) = wpType.defaultRadii()
        return Waypoint(
            name = name,
            lat = lat,
            lon = lon,
            wpType = wpType,
            number = seqNum.toString(),
            ele = ele,
            comment = comment,
            openRadiusM = openR,
            validateRadiusM = valR,
        )
    }

    private fun childText(parent: Element, tag: String): String? {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType == Node.ELEMENT_NODE) {
                val el = node as Element
                if (el.localName == tag || el.tagName == tag || el.tagName.endsWith(":$tag")) {
                    return el.textContent?.trim()
                }
            }
        }
        return null
    }
}
