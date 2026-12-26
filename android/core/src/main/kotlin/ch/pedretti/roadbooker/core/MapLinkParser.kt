package ch.pedretti.roadbooker.core

import java.net.URI
import java.net.URLDecoder
import kotlin.math.abs

data class ParsedNavigationTarget(
    val label: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val query: String? = null,
    val waypoints: List<Pair<Double, Double>> = emptyList(),
    val shortUrlToExpand: String? = null,
) {
    val hasCoordinates: Boolean get() = lat != null && lon != null
}

/**
 * Pure-Kotlin parser for navigation intents and shared map links:
 * - geo: URIs (geo:lat,lon, geo:0,0?q=lat,lon(Label), geo:0,0?q=Place)
 * - google.navigation: URIs (google.navigation:q=lat,lon or place)
 * - Google Maps URLs (short maps.app.goo.gl, consent redirects, /maps/place/, /maps/dir/, /maps/search/)
 * - OpenStreetMap & Apple Maps URLs
 * - Plain coordinates or text query fallback
 */
object MapLinkParser {
    private val urlRegex = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val latLonRegex = Regex("""^\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*$""")
    private val latLonLabelRegex = Regex("""^\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*\((.*)\)\s*$""")
    private val pin3d4dRegex = Regex("""!3d(-?\d+(?:\.\d+)?)!4d(-?\d+(?:\.\d+)?)""")
    private val dir1d2dRegex = Regex("""!1d(-?\d+(?:\.\d+)?)!2d(-?\d+(?:\.\d+)?)""")
    private val atLatLonRegex = Regex("""@(-?\d+(?:\.\d+)?),(-?\d+(?:\.\d+)?)""")
    private val osmHashRegex = Regex("""#map=\d+/(-?\d+(?:\.\d+)?)/(-?\d+(?:\.\d+)?)""")

    private val originPlaceholders = setOf(
        "current location",
        "my location",
        "la tua posizione",
        "tua posizione",
        "standort",
        "mein standort",
        "aktueller standort",
        "votre position",
        "ma position",
        "tu ubicación",
        "tu ubicacion",
        "mi ubicación",
        "mi ubicacion",
    )

    fun extractFirstUrl(text: String): String? {
        val m = urlRegex.find(text) ?: return null
        return m.value.trimEnd('.', ',', ';', ')', ']')
    }

    fun isAllowedRedirectHost(host: String): Boolean {
        val h = host.lowercase()
        return h == "maps.app.goo.gl" ||
            h == "goo.gl" ||
            h == "g.co" ||
            h.startsWith("consent.google.") ||
            h.startsWith("maps.google.") ||
            h.startsWith("google.") ||
            h.startsWith("www.google.")
    }

    fun isExpandableMapShortUrl(url: String): Boolean {
        val uri = safeUri(url) ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.lowercase() ?: return false
        val path = uri.rawPath.orEmpty()
        return when (host) {
            "maps.app.goo.gl", "g.co" -> true
            "goo.gl" -> path.startsWith("/maps")
            else -> false
        }
    }

    fun unwrapConsentUrl(url: String): String {
        val uri = safeUri(url) ?: return url
        val host = uri.host?.lowercase() ?: return url
        if (!host.startsWith("consent.google.")) return url
        val cont = parseQueryParams(uri.rawQuery)["continue"]
        return if (!cont.isNullOrBlank() && cont.startsWith("http", ignoreCase = true)) {
            cont
        } else {
            url
        }
    }

    private fun safeUri(raw: String): URI? =
        runCatching { URI(raw) }.getOrNull()
            ?: runCatching {
                URI(
                    raw.replace("|", "%7C")
                        .replace(" ", "%20")
                        .replace("^", "%5E")
                        .replace("{", "%7B")
                        .replace("}", "%7D")
                )
            }.getOrNull()

    fun parse(rawInput: String): ParsedNavigationTarget {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return ParsedNavigationTarget()

        val lower = trimmed.lowercase()
        if (lower.startsWith("geo:")) {
            return parseGeoUri(trimmed)
        }
        if (lower.startsWith("google.navigation:")) {
            return parseGoogleNavigationUri(trimmed)
        }

        val url = extractFirstUrl(trimmed)
        if (url != null) {
            val outsideText = trimmed.replace(url, " ")
                .lines()
                .map { it.trim().trimEnd('-', '–', '—', ':', ',', ';', '|') }
                .firstOrNull { it.isNotBlank() }
                ?.takeIf { !it.startsWith("http", ignoreCase = true) }
            return parseWebMapUrl(url, fallbackLabel = outsideText)
        }

        RoutePlanner.parseCoordinatesOrNull(trimmed)?.let { c ->
            return ParsedNavigationTarget(label = c.shortName, lat = c.lat, lon = c.lon)
        }

        return ParsedNavigationTarget(query = trimmed)
    }

    private fun parseGeoUri(raw: String): ParsedNavigationTarget {
        val withoutScheme = raw.substring(raw.indexOf(':') + 1)
        val pathPart = withoutScheme.substringBefore('?').trim()
        val queryPart = if ('?' in withoutScheme) withoutScheme.substringAfter('?') else ""
        val params = parseQueryParams(queryPart)

        val baseCoords = parseLatLon(pathPart)
        val nonZeroBase = baseCoords?.takeIf { abs(it.first) >= 1e-5 || abs(it.second) >= 1e-5 }

        val q = params["q"]?.trim()?.takeIf { it.isNotEmpty() }
        if (q != null) {
            latLonLabelRegex.matchEntire(q)?.let { m ->
                val lat = m.groupValues[1].toDoubleOrNull()
                val lon = m.groupValues[2].toDoubleOrNull()
                val lbl = m.groupValues[3].trim().ifBlank { null }
                if (lat != null && lon != null && isValidCoord(lat, lon)) {
                    return ParsedNavigationTarget(label = lbl, lat = lat, lon = lon)
                }
            }
            parseLatLon(q)?.let { (lat, lon) ->
                return ParsedNavigationTarget(label = params["label"]?.ifBlank { null }, lat = lat, lon = lon)
            }
            if (nonZeroBase != null) {
                return ParsedNavigationTarget(
                    label = q,
                    lat = nonZeroBase.first,
                    lon = nonZeroBase.second,
                )
            }
            return ParsedNavigationTarget(query = q)
        }

        if (baseCoords != null) {
            return ParsedNavigationTarget(lat = baseCoords.first, lon = baseCoords.second)
        }
        return ParsedNavigationTarget(query = pathPart.ifBlank { null })
    }

    private fun parseGoogleNavigationUri(raw: String): ParsedNavigationTarget {
        val body = raw.substring(raw.indexOf(':') + 1)
        val params = parseQueryParams(body)
        val q = params["q"]?.trim()?.takeIf { it.isNotEmpty() } ?: return ParsedNavigationTarget()
        parseLatLon(q)?.let { (lat, lon) ->
            return ParsedNavigationTarget(lat = lat, lon = lon)
        }
        return ParsedNavigationTarget(query = q)
    }

    private fun parseWebMapUrl(rawUrl: String, fallbackLabel: String?): ParsedNavigationTarget {
        val unwrapped = unwrapConsentUrl(rawUrl)
        if (isExpandableMapShortUrl(unwrapped)) {
            return ParsedNavigationTarget(label = fallbackLabel, shortUrlToExpand = unwrapped)
        }

        val uri = safeUri(unwrapped)
            ?: return ParsedNavigationTarget(label = fallbackLabel, query = fallbackLabel)
        val host = uri.host?.lowercase().orEmpty()
        val rawPath = uri.rawPath.orEmpty()
        val params = parseQueryParams(uri.rawQuery)

        // OpenStreetMap URLs
        if (host.contains("openstreetmap.org")) {
            val mlat = params["mlat"]?.toDoubleOrNull()
            val mlon = params["mlon"]?.toDoubleOrNull()
            if (mlat != null && mlon != null && isValidCoord(mlat, mlon)) {
                return ParsedNavigationTarget(label = fallbackLabel, lat = mlat, lon = mlon)
            }
            val frag = uri.rawFragment.orEmpty()
            osmHashRegex.find(frag)?.let { m ->
                val lat = m.groupValues[1].toDoubleOrNull()
                val lon = m.groupValues[2].toDoubleOrNull()
                if (lat != null && lon != null && isValidCoord(lat, lon)) {
                    return ParsedNavigationTarget(label = fallbackLabel, lat = lat, lon = lon)
                }
            }
        }

        // Apple Maps URLs
        if (host.contains("maps.apple.com")) {
            val appleLabel = params["q"]?.takeIf { it.isNotBlank() && parseLatLon(it) == null } ?: fallbackLabel
            val coord = listOfNotNull(params["daddr"], params["ll"], params["q"])
                .firstNotNullOfOrNull { parseLatLon(it) }
            if (coord != null) {
                return ParsedNavigationTarget(label = appleLabel, lat = coord.first, lon = coord.second)
            }
            val appleQuery = params["daddr"]?.ifBlank { null } ?: params["q"]?.ifBlank { null } ?: fallbackLabel
            return ParsedNavigationTarget(label = appleLabel, query = appleQuery)
        }

        // Google Maps directions: /maps/dir/...
        if (rawPath.contains("/maps/dir", ignoreCase = true) || params.containsKey("destination")) {
            return parseGoogleDirections(unwrapped, rawPath, params, fallbackLabel)
        }

        // Google Maps place / pin / search
        val placeLabel = extractPlaceLabel(rawPath) ?: fallbackLabel

        // 1. Prefer exact pin coordinates (!3d<LAT>!4d<LON>)
        pin3d4dRegex.findAll(unwrapped).lastOrNull()?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lon = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null && isValidCoord(lat, lon)) {
                return ParsedNavigationTarget(label = placeLabel, lat = lat, lon = lon)
            }
        }

        // 2. Query params: daddr, destination, query, q, ll
        val queryParamKeys = listOf("daddr", "destination", "query", "q", "ll")
        for (key in queryParamKeys) {
            val v = params[key]?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            parseLatLon(v)?.let { (lat, lon) ->
                return ParsedNavigationTarget(label = placeLabel, lat = lat, lon = lon)
            }
        }

        // 3. Viewport @lat,lon
        atLatLonRegex.find(unwrapped)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lon = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null && isValidCoord(lat, lon)) {
                return ParsedNavigationTarget(label = placeLabel, lat = lat, lon = lon)
            }
        }

        // 4. Text fallback from query params or place label
        val textQuery = listOf("daddr", "destination", "query", "q")
            .firstNotNullOfOrNull { params[it]?.trim()?.takeIf { v -> v.isNotEmpty() } }
            ?: placeLabel
        return ParsedNavigationTarget(label = placeLabel, query = textQuery)
    }

    private fun parseGoogleDirections(
        fullUrl: String,
        rawPath: String,
        params: Map<String, String>,
        fallbackLabel: String?,
    ): ParsedNavigationTarget {
        // API v1 query params: ?api=1&destination=...&waypoints=lat,lon|lat,lon
        val destParam = params["destination"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: params["daddr"]?.trim()?.takeIf { it.isNotEmpty() }
        if (destParam != null) {
            val wps = params["waypoints"]
                ?.split('|')
                ?.mapNotNull { parseLatLon(it.trim()) }
                .orEmpty()
            parseLatLon(destParam)?.let { (lat, lon) ->
                return ParsedNavigationTarget(
                    label = fallbackLabel,
                    lat = lat,
                    lon = lon,
                    waypoints = wps,
                )
            }
            return ParsedNavigationTarget(
                label = fallbackLabel,
                query = destParam,
                waypoints = wps,
            )
        }

        // Path-based: /maps/dir/<seg0>/<seg1>/.../@.../data=...!1d<LON>!2d<LAT>
        val dirMarker = rawPath.indexOf("/maps/dir/", ignoreCase = true)
        val rawSegments = if (dirMarker >= 0) {
            rawPath.substring(dirMarker + "/maps/dir/".length)
                .split('/')
                .takeWhile { !it.startsWith('@') && !it.startsWith("data=") }
        } else {
            emptyList()
        }

        val firstSegDecoded = rawSegments.firstOrNull()?.let { decodePathSegment(it) }.orEmpty()
        val hasExplicitOrigin = firstSegDecoded.isNotBlank() &&
            firstSegDecoded.lowercase() !in originPlaceholders

        val dataPairs = dir1d2dRegex.findAll(fullUrl).mapNotNull { m ->
            val lon = m.groupValues[1].toDoubleOrNull()
            val lat = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null && isValidCoord(lat, lon)) lat to lon else null
        }.toList()

        val decodedStops = rawSegments.map { decodePathSegment(it) }
            .filter { it.isNotBlank() && it.lowercase() !in originPlaceholders }

        val destLabel = decodedStops.lastOrNull()
            ?.takeIf { parseLatLon(it) == null }
            ?: fallbackLabel

        if (dataPairs.isNotEmpty()) {
            val routeStops = if (hasExplicitOrigin && dataPairs.size >= 2) {
                dataPairs.drop(1)
            } else {
                dataPairs
            }
            val destCoord = routeStops.last()
            val intermediateWps = if (routeStops.size > 1) routeStops.dropLast(1) else emptyList()
            return ParsedNavigationTarget(
                label = destLabel,
                lat = destCoord.first,
                lon = destCoord.second,
                waypoints = intermediateWps,
            )
        }

        // No !1d!2d pairs: fall back to segment coordinates or text destination
        val nonOriginSegments = if (hasExplicitOrigin && rawSegments.size >= 2) {
            rawSegments.drop(1).map { decodePathSegment(it) }.filter { it.isNotBlank() }
        } else {
            decodedStops
        }
        val destSeg = nonOriginSegments.lastOrNull()
        val midWps = if (nonOriginSegments.size > 1) {
            nonOriginSegments.dropLast(1).mapNotNull { parseLatLon(it) }
        } else {
            emptyList()
        }
        if (destSeg != null) {
            parseLatLon(destSeg)?.let { (lat, lon) ->
                return ParsedNavigationTarget(
                    label = fallbackLabel,
                    lat = lat,
                    lon = lon,
                    waypoints = midWps,
                )
            }
        }

        // Fallback to @lat,lon if present
        atLatLonRegex.find(fullUrl)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lon = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null && isValidCoord(lat, lon)) {
                return ParsedNavigationTarget(
                    label = destLabel,
                    lat = lat,
                    lon = lon,
                    waypoints = midWps,
                )
            }
        }

        return ParsedNavigationTarget(
            label = destLabel,
            query = destSeg ?: fallbackLabel,
            waypoints = midWps,
        )
    }

    private fun extractPlaceLabel(rawPath: String): String? {
        val marker = rawPath.indexOf("/maps/place/", ignoreCase = true)
        if (marker < 0) return null
        val seg = rawPath.substring(marker + "/maps/place/".length).substringBefore('/')
        val decoded = decodePathSegment(seg)
        return decoded.takeIf { it.isNotBlank() && parseLatLon(it) == null }
    }

    private fun decodePathSegment(segment: String): String =
        runCatching { URLDecoder.decode(segment.replace('+', ' '), "UTF-8") }
            .getOrDefault(segment)
            .trim()

    private fun parseQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isBlank()) continue
            val idx = pair.indexOf('=')
            val key = if (idx >= 0) pair.substring(0, idx) else pair
            val rawVal = if (idx >= 0) pair.substring(idx + 1) else ""
            val decodedKey = runCatching { URLDecoder.decode(key, "UTF-8") }.getOrDefault(key).lowercase()
            val decodedVal = runCatching { URLDecoder.decode(rawVal, "UTF-8") }.getOrDefault(rawVal)
            out[decodedKey] = decodedVal
        }
        return out
    }

    private fun parseLatLon(text: String): Pair<Double, Double>? {
        val m = latLonRegex.matchEntire(text.trim()) ?: return null
        val lat = m.groupValues[1].toDoubleOrNull() ?: return null
        val lon = m.groupValues[2].toDoubleOrNull() ?: return null
        return if (isValidCoord(lat, lon)) lat to lon else null
    }

    private fun isValidCoord(lat: Double, lon: Double): Boolean =
        lat.isFinite() && lon.isFinite() && abs(lat) <= 90.0 && abs(lon) <= 180.0
}
