package ch.pedretti.roadbooker.core

import java.util.Locale
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

const val EARTH_RADIUS_KM = 6371.0088
const val EARTH_RADIUS_M = 6371008.8

private fun degToRad(deg: Double): Double = deg * PI / 180.0
private fun radToDeg(rad: Double): Double = rad * 180.0 / PI

fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val phi1 = degToRad(lat1)
    val phi2 = degToRad(lat2)
    val dPhi = degToRad(lat2 - lat1)
    val dLam = degToRad(lon2 - lon1)
    val sinPhi = sin(dPhi / 2.0)
    val sinLam = sin(dLam / 2.0)
    val a = (sinPhi * sinPhi + cos(phi1) * cos(phi2) * sinLam * sinLam).coerceIn(0.0, 1.0)
    return 2.0 * EARTH_RADIUS_KM * asin(sqrt(a))
}

fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
    haversineKm(lat1, lon1, lat2, lon2) * 1000.0

fun bearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val phi1 = degToRad(lat1)
    val phi2 = degToRad(lat2)
    val dLam = degToRad(lon2 - lon1)
    val y = sin(dLam) * cos(phi2)
    val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLam)
    return (radToDeg(atan2(y, x)) + 360.0) % 360.0
}

fun headingDeltaDeg(bIn: Double, bOut: Double): Double {
    var d = ((bOut - bIn + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
    if (d == -180.0) d = 180.0
    return d
}

fun destinationPoint(lat: Double, lon: Double, brgDeg: Double, distMeters: Double): Pair<Double, Double> {
    val ang = distMeters / EARTH_RADIUS_M
    val theta = degToRad(brgDeg)
    val phi1 = degToRad(lat)
    val lam1 = degToRad(lon)
    val sinPhi2 = (sin(phi1) * cos(ang) + cos(phi1) * sin(ang) * cos(theta)).coerceIn(-1.0, 1.0)
    val phi2 = asin(sinPhi2)
    val y = sin(theta) * sin(ang) * cos(phi1)
    val x = cos(ang) - sin(phi1) * sin(phi2)
    val lam2 = lam1 + atan2(y, x)
    val outLon = ((radToDeg(lam2) + 540.0) % 360.0) - 180.0
    return radToDeg(phi2) to outLon
}

fun formatEuropeanKm(km: Double): String {
    val safe = if (km.isFinite()) max(0.0, km) else 0.0
    return String.format(Locale.US, "%.2f", safe).replace('.', ',')
}

fun formatTimeMMSS(totalSec: Double): String {
    val s = max(0, totalSec.toInt())
    val mins = s / 60
    val secs = s % 60
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}

fun normalizeHeading360(deg: Double): Int = ((deg.roundToInt() % 360) + 360) % 360

fun normalizeTracks(gpxData: GpxData): List<Stage> {
    val rawTracks = gpxData.tracks.ifEmpty { gpxData.routes }
    require(rawTracks.isNotEmpty()) { "GPX contains no tracks or routes" }

    return rawTracks.mapIndexed { index, track ->
        require(track.size >= 2) { "Track ${index + 1} has fewer than 2 valid points" }
        val n = track.size
        val bearings = DoubleArray(n)
        for (j in 0 until n) {
            bearings[j] = if (j < n - 1) {
                bearingDeg(track[j].lat, track[j].lon, track[j + 1].lat, track[j + 1].lon)
            } else {
                if (j > 0) bearings[j - 1] else 0.0
            }
        }

        var cum = 0.0
        val points = ArrayList<TrackPoint>(n)
        for (j in 0 until n) {
            val seg = if (j == 0) 0.0 else haversineKm(
                track[j - 1].lat, track[j - 1].lon, track[j].lat, track[j].lon
            )
            cum += seg
            val delta = if (j == 0 || j == n - 1) 0.0 else headingDeltaDeg(bearings[j - 1], bearings[j])
            points.add(
                TrackPoint(
                    lat = track[j].lat,
                    lon = track[j].lon,
                    ele = track[j].ele,
                    cumKm = cum,
                    segKm = seg,
                    bearingDeg = bearings[j],
                    headingDeltaDeg = delta,
                    surfaceKind = TrackSurfaceKind.TRACK,
                )
            )
        }

        val stageWps = if (rawTracks.size == 1) {
            gpxData.waypoints
        } else {
            gpxData.waypoints.filter { wp ->
                points.any { pt -> haversineKm(wp.lat, wp.lon, pt.lat, pt.lon) <= 5.0 }
            }
        }

        Stage(
            index = index + 1,
            name = "STAGE ${index + 1}",
            distanceKm = cum,
            ssKm = cum,
            points = points,
            waypoints = stageWps,
            osmAvailable = false,
        )
    }
}

fun simplifyPoints(
    points: List<TrackPoint>,
    toleranceM: Double,
    pinnedIndices: Set<Int> = emptySet(),
): List<Int> {
    val n = points.size
    if (n == 0) return emptyList()
    if (n <= 2) return (0 until n).toList()

    val lat0 = points.sumOf { it.lat } / n
    val lon0 = points.sumOf { it.lon } / n
    val cosLat = cos(degToRad(lat0))
    val degToM = degToRad(1.0) * EARTH_RADIUS_M

    val xs = DoubleArray(n) { (points[it].lon - lon0) * degToM * cosLat }
    val ys = DoubleArray(n) { (points[it].lat - lat0) * degToM }

    val keep = BooleanArray(n)
    keep[0] = true
    keep[n - 1] = true
    for (idx in pinnedIndices) {
        if (idx in 1 until n - 1) keep[idx] = true
    }

    val stack = ArrayDeque<Pair<Int, Int>>()
    stack.addLast(0 to n - 1)
    while (stack.isNotEmpty()) {
        val (a, b) = stack.removeLast()
        val ax = xs[a]
        val ay = ys[a]
        val dx = xs[b] - ax
        val dy = ys[b] - ay
        val segLenSq = dx * dx + dy * dy

        var maxD = -1.0
        var maxI = -1
        for (i in a + 1 until b) {
            val px = xs[i]
            val py = ys[i]
            val d = if (segLenSq == 0.0) {
                hypot(px - ax, py - ay)
            } else {
                val t = min(1.0, max(0.0, ((px - ax) * dx + (py - ay) * dy) / segLenSq))
                hypot(px - (ax + t * dx), py - (ay + t * dy))
            }
            if (d > maxD) {
                maxD = d
                maxI = i
            }
        }
        if (maxD > toleranceM && maxI != -1) {
            keep[maxI] = true
            stack.addLast(a to maxI)
            stack.addLast(maxI to b)
        }
    }

    val result = ArrayList<Int>()
    for (i in 0 until n) if (keep[i]) result.add(i)
    return result
}
