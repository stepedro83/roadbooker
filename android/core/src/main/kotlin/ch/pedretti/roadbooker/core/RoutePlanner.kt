package ch.pedretti.roadbooker.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

@Serializable
enum class RouteProfile(val label: String, val subtitle: String) {
    ENDURO_TRAIL("Enduro / Dirt", "Trails & gravel, no highways"),
    BACKROADS("Scenic Moto", "Secondary roads, no highways"),
    FAST_ROAD("Fast Road", "Fastest road route"),
    DIRECT_CAP("Direct CAP", "Offline straight bearing"),
}

@Serializable
data class DestinationCandidate(
    val shortName: String,
    val displayName: String,
    val lat: Double,
    val lon: Double,
    val distanceKm: Double? = null,
)

data class ResolvedNavigationRequest(
    val destination: DestinationCandidate,
    val waypoints: List<Pair<Double, Double>> = emptyList(),
)

data class PlannedRoute(
    val title: String,
    val profile: RouteProfile,
    val provider: String,
    val distanceKm: Double,
    val points: List<RawPoint>,
    val destination: DestinationCandidate,
)

object RoutePlanner {
    private val json = Json { ignoreUnknownKeys = true }
    private val coordRegex = Regex("""^\s*(-?\d+(?:\.\d+)?)\s*[,;\s]\s*(-?\d+(?:\.\d+)?)\s*$""")

    fun parseCoordinatesOrNull(query: String): DestinationCandidate? {
        val m = coordRegex.matchEntire(query.trim()) ?: return null
        val lat = m.groupValues[1].toDoubleOrNull() ?: return null
        val lon = m.groupValues[2].toDoubleOrNull() ?: return null
        if (!lat.isFinite() || !lon.isFinite() || abs(lat) > 90.0 || abs(lon) > 180.0) return null
        val label = String.format(Locale.US, "%.4f, %.4f", lat, lon)
        return DestinationCandidate(
            shortName = label,
            displayName = "Coordinates ($label)",
            lat = lat,
            lon = lon,
        )
    }

    /** Decode Valhalla's 6-decimal-place encoded polyline (precision 1e-6). */
    fun decodePolyline6(encoded: String): List<RawPoint> {
        val result = ArrayList<RawPoint>(encoded.length / 4)
        var index = 0
        var lat = 0L
        var lon = 0L
        val len = encoded.length
        while (index < len) {
            var shift = 0
            var acc = 0L
            while (index < len) {
                val b = encoded[index++].code - 63
                acc = acc or ((b and 0x1F).toLong() shl shift)
                shift += 5
                if (b < 0x20) break
            }
            val dLat = if ((acc and 1L) != 0L) (acc shr 1).inv() else (acc shr 1)
            lat += dLat

            shift = 0
            acc = 0L
            while (index < len) {
                val b = encoded[index++].code - 63
                acc = acc or ((b and 0x1F).toLong() shl shift)
                shift += 5
                if (b < 0x20) break
            }
            val dLon = if ((acc and 1L) != 0L) (acc shr 1).inv() else (acc shr 1)
            lon += dLon

            result.add(RawPoint(lat = lat / 1_000_000.0, lon = lon / 1_000_000.0))
        }
        return result
    }

    fun parseNominatimJson(
        body: String,
        originLat: Double? = null,
        originLon: Double? = null,
    ): List<DestinationCandidate> {
        val arr = json.parseToJsonElement(body).jsonArray
        val out = mutableListOf<DestinationCandidate>()
        for (item in arr) {
            val obj = item.jsonObject
            val lat = obj["lat"]?.jsonPrimitive?.doubleOrNull ?: continue
            val lon = obj["lon"]?.jsonPrimitive?.doubleOrNull ?: continue
            val display = obj["display_name"]?.jsonPrimitive?.content?.trim().orEmpty()
            val name = obj["name"]?.jsonPrimitive?.content?.trim()?.ifBlank { null }
                ?: display.substringBefore(',').trim().ifBlank { String.format(Locale.US, "%.4f, %.4f", lat, lon) }
            val dist = if (originLat != null && originLon != null) {
                haversineKm(originLat, originLon, lat, lon)
            } else {
                null
            }
            out.add(
                DestinationCandidate(
                    shortName = name,
                    displayName = display.ifBlank { name },
                    lat = lat,
                    lon = lon,
                    distanceKm = dist,
                )
            )
        }
        return out
    }

    fun parseValhallaJson(
        body: String,
        profile: RouteProfile,
        dest: DestinationCandidate,
    ): PlannedRoute {
        val root = json.parseToJsonElement(body).jsonObject
        val trip = root["trip"]?.jsonObject ?: throw IllegalArgumentException("Missing Valhalla 'trip'")
        val legs = trip["legs"]?.jsonArray ?: throw IllegalArgumentException("Missing Valhalla 'legs'")
        val pts = mutableListOf<RawPoint>()
        for (legEl in legs) {
            val shape = legEl.jsonObject["shape"]?.jsonPrimitive?.content ?: continue
            val decoded = decodePolyline6(shape)
            if (decoded.isEmpty()) continue
            if (pts.isNotEmpty() && pts.last() == decoded.first()) {
                pts.addAll(decoded.drop(1))
            } else {
                pts.addAll(decoded)
            }
        }
        require(pts.size >= 2) { "Valhalla returned fewer than 2 points" }
        val distKm = trip["summary"]?.jsonObject?.get("length")?.jsonPrimitive?.doubleOrNull
            ?: polylineDistanceKm(pts)
        return PlannedRoute(
            title = "Route to ${dest.shortName}",
            profile = profile,
            provider = "Valhalla",
            distanceKm = distKm,
            points = pts,
            destination = dest,
        )
    }

    fun parseOsrmJson(
        body: String,
        profile: RouteProfile,
        dest: DestinationCandidate,
        providerName: String = "OSRM",
    ): PlannedRoute {
        val root = json.parseToJsonElement(body).jsonObject
        val code = root["code"]?.jsonPrimitive?.content
        if (code != null && !code.equals("Ok", ignoreCase = true)) {
            throw IllegalArgumentException("OSRM error code: $code")
        }
        val routes = root["routes"]?.jsonArray ?: throw IllegalArgumentException("Missing OSRM 'routes'")
        require(routes.isNotEmpty()) { "OSRM returned no routes" }
        val r0 = routes[0].jsonObject
        val coords = r0["geometry"]?.jsonObject?.get("coordinates")?.jsonArray
            ?: throw IllegalArgumentException("Missing OSRM geometry coordinates")
        val pts = mutableListOf<RawPoint>()
        for (c in coords) {
            val pair = c.jsonArray
            if (pair.size < 2) continue
            val lon = pair[0].jsonPrimitive.doubleOrNull ?: continue
            val lat = pair[1].jsonPrimitive.doubleOrNull ?: continue
            pts.add(RawPoint(lat = lat, lon = lon))
        }
        require(pts.size >= 2) { "OSRM returned fewer than 2 points" }
        val distKm = r0["distance"]?.jsonPrimitive?.doubleOrNull?.div(1000.0)
            ?: polylineDistanceKm(pts)
        return PlannedRoute(
            title = "Route to ${dest.shortName}",
            profile = profile,
            provider = providerName,
            distanceKm = distKm,
            points = pts,
            destination = dest,
        )
    }

    fun buildDirectCapRoute(
        originLat: Double,
        originLon: Double,
        dest: DestinationCandidate,
        viaWaypoints: List<Pair<Double, Double>> = emptyList(),
    ): PlannedRoute {
        val stops = buildList {
            add(originLat to originLon)
            addAll(viaWaypoints)
            add(dest.lat to dest.lon)
        }
        val pts = mutableListOf<RawPoint>()
        var totalKm = 0.0
        for (s in 0 until stops.size - 1) {
            val (aLat, aLon) = stops[s]
            val (bLat, bLon) = stops[s + 1]
            val segKm = haversineKm(aLat, aLon, bLat, bLon)
            totalKm += segKm
            val steps = max(1, ceil(segKm / 0.2).toInt().coerceAtMost(250))
            val startI = if (s == 0) 0 else 1
            for (i in startI..steps) {
                val t = i.toDouble() / steps.toDouble()
                pts.add(
                    RawPoint(
                        lat = aLat + (bLat - aLat) * t,
                        lon = aLon + (bLon - aLon) * t,
                    )
                )
            }
        }
        return PlannedRoute(
            title = "Direct CAP to ${dest.shortName}",
            profile = RouteProfile.DIRECT_CAP,
            provider = "Direct CAP (offline)",
            distanceKm = totalKm,
            points = pts,
            destination = dest,
        )
    }

    private fun polylineDistanceKm(pts: List<RawPoint>): Double {
        var total = 0.0
        for (i in 0 until pts.size - 1) {
            total += haversineKm(pts[i].lat, pts[i].lon, pts[i + 1].lat, pts[i + 1].lon)
        }
        return total
    }

    private fun xmlEsc(value: String): String =
        value.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")

    fun toGpxXml(route: PlannedRoute): ByteArray {
        val sb = StringBuilder(route.points.size * 64 + 512)
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<gpx version=\"1.1\" creator=\"Roadbooker FIM\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        val destLat = String.format(Locale.US, "%.6f", route.destination.lat)
        val destLon = String.format(Locale.US, "%.6f", route.destination.lon)
        sb.append("  <wpt lat=\"").append(destLat).append("\" lon=\"").append(destLon).append("\">\n")
        sb.append("    <name>WPE ").append(xmlEsc(route.destination.shortName)).append("</name>\n")
        sb.append("    <cmt>").append(xmlEsc("${route.profile.label} via ${route.provider}")).append("</cmt>\n")
        sb.append("  </wpt>\n")
        sb.append("  <trk>\n")
        sb.append("    <name>").append(xmlEsc(route.title)).append("</name>\n")
        sb.append("    <trkseg>\n")
        for (p in route.points) {
            val la = String.format(Locale.US, "%.6f", p.lat)
            val lo = String.format(Locale.US, "%.6f", p.lon)
            sb.append("      <trkpt lat=\"").append(la).append("\" lon=\"").append(lo).append("\"/>\n")
        }
        sb.append("    </trkseg>\n")
        sb.append("  </trk>\n")
        sb.append("</gpx>\n")
        return sb.toString().toByteArray(Charsets.UTF_8)
    }
}

object RoutePlannerClient {
    private const val USER_AGENT = "RoadbookerFIM/0.1.8 (ch.pedretti.roadbooker; Android)"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000

    fun searchDestinations(
        query: String,
        nearLat: Double? = null,
        nearLon: Double? = null,
    ): List<DestinationCandidate> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        RoutePlanner.parseCoordinatesOrNull(trimmed)?.let { coord ->
            val dist = if (nearLat != null && nearLon != null) {
                haversineKm(nearLat, nearLon, coord.lat, coord.lon)
            } else {
                null
            }
            return listOf(coord.copy(distanceKm = dist))
        }
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val viewbox = if (nearLat != null && nearLon != null) {
            val minLon = String.format(Locale.US, "%.4f", nearLon - 1.5)
            val maxLat = String.format(Locale.US, "%.4f", nearLat + 1.5)
            val maxLon = String.format(Locale.US, "%.4f", nearLon + 1.5)
            val minLat = String.format(Locale.US, "%.4f", nearLat - 1.5)
            "&viewbox=$minLon,$maxLat,$maxLon,$minLat"
        } else {
            ""
        }
        val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=5&q=$encoded$viewbox"
        val body = httpGet(url)
        return RoutePlanner.parseNominatimJson(body, nearLat, nearLon)
    }

    fun expandShortMapUrl(shortUrl: String): String {
        var current = MapLinkParser.unwrapConsentUrl(shortUrl.trim())
        val htmlUrlRegex = Regex("""https://(?:www\.)?google\.[a-z.]+/maps/(?:place|dir|search)/[^\s"'<>]+""")
        val htmlPinRegex = Regex("""!3d(-?\d+(?:\.\d+)?)!4d(-?\d+(?:\.\d+)?)""")
        val htmlCenterRegex = Regex("""center=(-?\d+(?:\.\d+)?)(?:%2C|,)(-?\d+(?:\.\d+)?)""")
        val htmlTitleRegex = Regex("""<meta\s+property=["']og:title["']\s+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)

        repeat(8) {
            val uri = runCatching { URI(current) }.getOrNull() ?: return current
            val scheme = uri.scheme?.lowercase() ?: return current
            val host = uri.host?.lowercase() ?: return current
            if ((scheme != "http" && scheme != "https") || !MapLinkParser.isAllowedRedirectHost(host)) {
                return current
            }
            val conn = (uri.toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*")
            }
            try {
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location")?.trim()?.takeIf { it.isNotEmpty() } ?: return current
                    val nextRaw = runCatching { uri.resolve(loc).toString() }.getOrDefault(loc)
                    val next = MapLinkParser.unwrapConsentUrl(nextRaw)
                    val parsedNext = MapLinkParser.parse(next)
                    current = next
                    if (parsedNext.shortUrlToExpand == null &&
                        (parsedNext.hasCoordinates || next.contains("/maps/place/") || next.contains("/maps/dir/"))
                    ) {
                        val nextUri = runCatching { URI(next) }.getOrNull()
                        val nextHost = nextUri?.host?.lowercase().orEmpty()
                        if (!nextHost.startsWith("consent.google.") && parsedNext.hasCoordinates) {
                            return next
                        }
                    }
                } else {
                    val parsedNow = MapLinkParser.parse(current)
                    if (parsedNow.hasCoordinates) return current
                    if (code in 200..299) {
                        val buf = CharArray(32_768)
                        val len = conn.inputStream?.let { stream ->
                            InputStreamReader(stream, Charsets.UTF_8).use { r ->
                                var total = 0
                                while (total < buf.size) {
                                    val n = r.read(buf, total, buf.size - total)
                                    if (n <= 0) break
                                    total += n
                                }
                                total
                            }
                        } ?: 0
                        if (len > 0) {
                            val html = String(buf, 0, len)
                            htmlUrlRegex.find(html)?.value?.let { found ->
                                val unescaped = found.replace("&amp;", "&")
                                if (MapLinkParser.parse(unescaped).hasCoordinates) return unescaped
                            }
                            val title = htmlTitleRegex.find(html)?.groupValues?.get(1)
                                ?.replace("&amp;", "&")
                                ?.substringBefore(" - Google Maps")
                                ?.trim()
                                ?.takeIf { it.isNotBlank() }
                            htmlPinRegex.find(html)?.let { m ->
                                val lat = m.groupValues[1]
                                val lon = m.groupValues[2]
                                val labelPart = title?.let { "${URLEncoder.encode(it, "UTF-8")}/" }.orEmpty()
                                return "https://www.google.com/maps/place/${labelPart}@$lat,${lon},15z/data=!3d$lat!4d$lon"
                            }
                            htmlCenterRegex.find(html)?.let { m ->
                                val lat = m.groupValues[1]
                                val lon = m.groupValues[2]
                                return if (title != null) {
                                    "https://www.google.com/maps/search/?api=1&query=$lat,$lon"
                                } else {
                                    "https://www.google.com/maps/?q=$lat,$lon"
                                }
                            }
                        }
                    }
                    return current
                }
            } finally {
                conn.disconnect()
            }
        }
        return current
    }

    fun resolveNavigationTarget(
        rawInput: String,
        originLat: Double? = null,
        originLon: Double? = null,
    ): ResolvedNavigationRequest {
        var parsed = MapLinkParser.parse(rawInput)
        val fallbackLabel = parsed.label
        if (parsed.shortUrlToExpand != null) {
            val expanded = expandShortMapUrl(parsed.shortUrlToExpand)
            val reparsed = MapLinkParser.parse(expanded)
            parsed = if (reparsed.label == null && fallbackLabel != null) {
                reparsed.copy(label = fallbackLabel)
            } else {
                reparsed
            }
        }

        if (parsed.hasCoordinates) {
            val lat = parsed.lat!!
            val lon = parsed.lon!!
            val coordLabel = String.format(Locale.US, "%.4f, %.4f", lat, lon)
            val name = parsed.label?.trim()?.ifBlank { null } ?: coordLabel
            val dist = if (originLat != null && originLon != null) {
                haversineKm(originLat, originLon, lat, lon)
            } else {
                null
            }
            return ResolvedNavigationRequest(
                destination = DestinationCandidate(
                    shortName = name,
                    displayName = if (name == coordLabel) "Coordinates ($coordLabel)" else "$name ($coordLabel)",
                    lat = lat,
                    lon = lon,
                    distanceKm = dist,
                ),
                waypoints = parsed.waypoints,
            )
        }

        val query = parsed.query?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IllegalArgumentException("No destination found in shared link")
        val found = searchDestinations(query, originLat, originLon).firstOrNull()
            ?: throw IllegalArgumentException("Destination not found: $query")
        return ResolvedNavigationRequest(destination = found, waypoints = parsed.waypoints)
    }

    fun planRoute(
        originLat: Double,
        originLon: Double,
        dest: DestinationCandidate,
        profile: RouteProfile,
        viaWaypoints: List<Pair<Double, Double>> = emptyList(),
    ): PlannedRoute {
        if (profile == RouteProfile.DIRECT_CAP) {
            return RoutePlanner.buildDirectCapRoute(originLat, originLon, dest, viaWaypoints)
        }
        val errors = mutableListOf<String>()
        when (profile) {
            RouteProfile.ENDURO_TRAIL -> {
                runCatching { fetchValhalla(originLat, originLon, dest, profile, "motorcycle", 0.0, 1.0, 1.0, viaWaypoints) }
                    .onSuccess { return it }
                    .onFailure { errors.add("Valhalla: ${it.message}") }
                runCatching {
                    val coordChain = buildCoordChain(originLat, originLon, dest, viaWaypoints)
                    val url = "https://routing.openstreetmap.de/routed-bike/route/v1/driving/" +
                        coordChain +
                        "?overview=full&geometries=geojson"
                    RoutePlanner.parseOsrmJson(httpGet(url), profile, dest, providerName = "OSRM Trail/Bike")
                }.onSuccess { return it }
                    .onFailure { errors.add("OSRM Bike: ${it.message}") }
                runCatching { fetchOsrmDriving(originLat, originLon, dest, profile, viaWaypoints) }
                    .onSuccess { return it }
                    .onFailure { errors.add("OSRM: ${it.message}") }
            }
            RouteProfile.BACKROADS -> {
                runCatching { fetchValhalla(originLat, originLon, dest, profile, "motorcycle", 0.0, 0.3, 0.3, viaWaypoints) }
                    .onSuccess { return it }
                    .onFailure { errors.add("Valhalla: ${it.message}") }
                runCatching { fetchOsrmDriving(originLat, originLon, dest, profile, viaWaypoints) }
                    .onSuccess { return it }
                    .onFailure { errors.add("OSRM: ${it.message}") }
            }
            RouteProfile.FAST_ROAD -> {
                runCatching { fetchOsrmDriving(originLat, originLon, dest, profile, viaWaypoints) }
                    .onSuccess { return it }
                    .onFailure { errors.add("OSRM: ${it.message}") }
                runCatching { fetchValhalla(originLat, originLon, dest, profile, "auto", 1.0, 0.0, 0.0, viaWaypoints) }
                    .onSuccess { return it }
                    .onFailure { errors.add("Valhalla: ${it.message}") }
            }
            RouteProfile.DIRECT_CAP -> Unit
        }
        throw IllegalStateException("Routing failed (${errors.joinToString("; ")})")
    }

    private fun buildCoordChain(
        originLat: Double,
        originLon: Double,
        dest: DestinationCandidate,
        viaWaypoints: List<Pair<Double, Double>>,
    ): String = buildList {
        add(originLat to originLon)
        addAll(viaWaypoints)
        add(dest.lat to dest.lon)
    }.joinToString(";") { (lat, lon) ->
        String.format(Locale.US, "%.6f,%.6f", lon, lat)
    }

    private fun fetchValhalla(
        originLat: Double,
        originLon: Double,
        dest: DestinationCandidate,
        profile: RouteProfile,
        costing: String,
        useHighways: Double,
        useTrails: Double,
        useTracks: Double,
        viaWaypoints: List<Pair<Double, Double>> = emptyList(),
    ): PlannedRoute {
        val options = if (costing == "motorcycle") {
            "\"costing_options\":{\"motorcycle\":{\"use_highways\":$useHighways,\"use_trails\":$useTrails,\"use_tracks\":$useTracks,\"use_tolls\":0.0}},"
        } else {
            ""
        }
        val locationsJson = buildList {
            add(originLat to originLon)
            addAll(viaWaypoints)
            add(dest.lat to dest.lon)
        }.joinToString(",") { (lat, lon) ->
            String.format(Locale.US, "{\"lat\":%.6f,\"lon\":%.6f}", lat, lon)
        }
        val payload = "{\"locations\":[$locationsJson],\"costing\":\"$costing\",${options}\"units\":\"kilometers\"}"
        val body = httpPostJson("https://valhalla1.openstreetmap.de/route", payload)
        return RoutePlanner.parseValhallaJson(body, profile, dest)
    }

    private fun fetchOsrmDriving(
        originLat: Double,
        originLon: Double,
        dest: DestinationCandidate,
        profile: RouteProfile,
        viaWaypoints: List<Pair<Double, Double>> = emptyList(),
    ): PlannedRoute {
        val url = "https://router.project-osrm.org/route/v1/driving/" +
            buildCoordChain(originLat, originLon, dest, viaWaypoints) +
            "?overview=full&geometries=geojson"
        return RoutePlanner.parseOsrmJson(httpGet(url), profile, dest, providerName = "OSRM")
    }

    private fun httpGet(urlStr: String): String {
        val conn = (URI(urlStr).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
        }
        return readResponse(conn)
    }

    private fun httpPostJson(urlStr: String, jsonBody: String): String {
        val conn = (URI(urlStr).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }
        conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
        return readResponse(conn)
    }

    private fun readResponse(conn: HttpURLConnection): String = try {
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() } }.orEmpty()
        if (code !in 200..299) {
            throw IllegalStateException("HTTP $code: ${text.take(180)}")
        }
        text
    } finally {
        conn.disconnect()
    }
}
