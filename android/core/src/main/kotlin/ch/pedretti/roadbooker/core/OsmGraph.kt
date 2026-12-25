package ch.pedretti.roadbooker.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot

data class OsmFeature(
    val lat: Double,
    val lon: Double,
    val highway: String? = null,
    val surface: String? = null,
    val tracktype: String? = null,
    val maxspeedKph: Int? = null,
    val name: String? = null,
    val ref: String? = null,
    val hazards: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
    val segLat1: Double? = null,
    val segLon1: Double? = null,
    val segLat2: Double? = null,
    val segLon2: Double? = null,
    val segBearing: Double? = null,
    val isJunction: Boolean = false,
    val branchBearings: List<BranchBearing> = emptyList(),
    val isLandmark: Boolean = false,
    val landmarkKind: String? = null,
) {
    val hasSegment: Boolean
        get() = segLat1 != null && segLon1 != null && segLat2 != null && segLon2 != null
}

object OsmGraph {
    private val json = Json { ignoreUnknownKeys = true }

    val keepHighways = setOf(
        "primary", "secondary", "tertiary", "unclassified", "residential",
        "track", "path", "bridleway", "cycleway", "footway",
    )
    private val roadHighways = setOf("primary", "secondary", "tertiary", "unclassified", "residential")
    private val trackHighways = setOf("track", "cycleway")
    private val maxspeedRegex = Regex("\\d+")

    val landmarkPriority = mapOf(
        "FORD" to 100, "BRIDGE" to 95, "GATE" to 92, "GRID" to 90, "RAILWAY" to 88,
        "FUEL" to 85, "CHURCH" to 80, "VILLAGE" to 78, "RUINS" to 75, "POWERLINE" to 70,
        "TOWER" to 68, "WATER" to 65, "SPRING" to 64, "PEAK" to 62, "QUARRY" to 60,
        "MONUMENT" to 58, "CEMETERY" to 55, "CAMP" to 52, "HUT" to 50, "CLIFF" to 48,
        "BUILDING" to 40, "FOREST" to 35, "TREE" to 30, "FENCE" to 25,
    )
    private val wideLandmarkKinds = setOf("VILLAGE", "PEAK", "FUEL", "CHURCH")

    fun surfaceKindFor(highway: String?, tracktype: String? = null): TrackSurfaceKind {
        if (tracktype == "grade4" || tracktype == "grade5") return TrackSurfaceKind.OFF_TRACK
        if (highway in roadHighways) return TrackSurfaceKind.ROAD
        if (highway in trackHighways) return TrackSurfaceKind.TRACK
        return TrackSurfaceKind.OFF_TRACK
    }

    fun classifyLandmark(tags: Map<String, String>): String? {
        if (tags["ford"] == "yes") return "FORD"
        if (tags["bridge"] == "yes") return "BRIDGE"
        when (tags["barrier"]) {
            "gate", "lift_gate" -> return "GATE"
            "cattle_grid" -> return "GRID"
            "fence", "wall" -> return "FENCE"
        }
        when (tags["amenity"]) {
            "fuel" -> return "FUEL"
            "place_of_worship" -> return "CHURCH"
            "drinking_water" -> return "SPRING"
            "shelter" -> return "HUT"
        }
        if (tags["railway"] in setOf("rail", "narrow_gauge")) return "RAILWAY"
        when (tags["power"]) {
            "tower" -> return "TOWER"
            "line", "minor_line" -> return "POWERLINE"
        }
        val historic = tags["historic"]
        if (historic in setOf("ruins", "castle", "bunker") || tags["building"] == "ruins") return "RUINS"
        if (historic in setOf("monument", "memorial")) return "MONUMENT"
        when (tags["tourism"]) {
            "camp_site" -> return "CAMP"
            "alpine_hut" -> return "HUT"
        }
        if (tags["place"] in setOf("village", "hamlet", "town")) return "VILLAGE"
        val waterway = tags["waterway"]
        val natural = tags["natural"]
        if (waterway in setOf("river", "stream", "canal") || natural == "water") return "WATER"
        if (natural == "spring") return "SPRING"
        if (natural == "peak") return "PEAK"
        if (natural in setOf("cliff", "bare_rock", "rock")) return "CLIFF"
        when (tags["landuse"]) {
            "quarry" -> return "QUARRY"
            "cemetery" -> return "CEMETERY"
            "forest" -> return "FOREST"
        }
        if (natural == "wood") return "FOREST"
        if (natural == "tree") return "TREE"
        val building = tags["building"]
        if (!building.isNullOrBlank() && building != "no") return "BUILDING"
        return null
    }

    private fun parseMaxspeedKph(raw: String?, highway: String?): Int? {
        if (raw != null) {
            val v = maxspeedRegex.find(raw)?.value?.toIntOrNull()
            if (v != null && v in 5..200) return v
        }
        return if (highway == "residential") 30 else null
    }

    private fun extractTags(obj: JsonObject): Map<String, String> {
        val tagsObj = obj["tags"]?.jsonObject ?: return emptyMap()
        return tagsObj.mapValues { (_, v) -> v.jsonPrimitive.content }
    }

    private data class IncidentEntry(
        val wayId: Long,
        val bearing: Double,
        val surfaceKind: TrackSurfaceKind,
        val meta: OsmFeature,
    )

    private fun dedupeBranches(branches: List<BranchBearing>, minSepDeg: Double = 12.0): List<BranchBearing> {
        val prio = mapOf(
            TrackSurfaceKind.ROAD to 3,
            TrackSurfaceKind.TRACK to 2,
            TrackSurfaceKind.OFF_TRACK to 1,
        )
        val sorted = branches.sortedByDescending { prio[it.surfaceKind] ?: 0 }
        val kept = mutableListOf<BranchBearing>()
        for (b in sorted) {
            if (kept.none { abs(headingDeltaDeg(it.bearingDeg, b.bearingDeg)) < minSepDeg }) {
                kept.add(BranchBearing((b.bearingDeg + 360.0) % 360.0, b.surfaceKind))
            }
        }
        return kept.sortedBy { it.bearingDeg }
    }

    fun extractOsmGraph(overpassJson: String): List<OsmFeature> {
        val root = try {
            json.parseToJsonElement(overpassJson).jsonObject
        } catch (_: Exception) {
            return emptyList()
        }
        val elements = root["elements"]?.jsonArray ?: return emptyList()

        val nodeCoords = HashMap<Long, Pair<Double, Double>>(elements.size)
        for (rawEl in elements) {
            val el = rawEl as? JsonObject ?: continue
            if (el["type"]?.jsonPrimitive?.content != "node") continue
            val nid = el["id"]?.jsonPrimitive?.longOrNull ?: continue
            val lat = el["lat"]?.jsonPrimitive?.doubleOrNull ?: continue
            val lon = el["lon"]?.jsonPrimitive?.doubleOrNull ?: continue
            nodeCoords[nid] = lat to lon
        }

        val features = mutableListOf<OsmFeature>()
        val incident = HashMap<Long, MutableList<IncidentEntry>>()

        // Pass 1: POIs, barriers, fords, and `out center` landmarks
        for (rawEl in elements) {
            val el = rawEl as? JsonObject ?: continue
            val type = el["type"]?.jsonPrimitive?.content ?: continue
            val tags = extractTags(el)
            if (tags.isEmpty()) continue

            val (lat, lon) = when {
                type == "node" -> {
                    val la = el["lat"]?.jsonPrimitive?.doubleOrNull ?: continue
                    val lo = el["lon"]?.jsonPrimitive?.doubleOrNull ?: continue
                    la to lo
                }
                (type == "way" || type == "relation") && el["center"] is JsonObject -> {
                    val c = el["center"]!!.jsonObject
                    val la = c["lat"]?.jsonPrimitive?.doubleOrNull ?: continue
                    val lo = c["lon"]?.jsonPrimitive?.doubleOrNull ?: continue
                    la to lo
                }
                else -> continue
            }

            val hazards = mutableListOf<String>()
            val notes = mutableListOf<String>()
            when (tags["barrier"]) {
                "gate", "lift_gate" -> hazards.add("GATE")
                "cattle_grid" -> hazards.add("GRID")
            }
            if (tags["ford"] == "yes") hazards.add("FORD")
            if (tags["bridge"] == "yes") notes.add("BRIDGE")

            val lmKind = classifyLandmark(tags)
            if (lmKind != null && tags["highway"] == null) {
                features.add(
                    OsmFeature(
                        lat = lat,
                        lon = lon,
                        name = tags["name"],
                        hazards = hazards,
                        notes = notes,
                        isLandmark = true,
                        landmarkKind = lmKind,
                    )
                )
            } else if (type == "node" && (hazards.isNotEmpty() || notes.isNotEmpty())) {
                features.add(
                    OsmFeature(
                        lat = lat,
                        lon = lon,
                        name = tags["name"],
                        ref = tags["ref"],
                        hazards = hazards,
                        notes = notes,
                    )
                )
            }
        }

        // Pass 2: Highway ways -> segments + junction incident edges
        for (rawEl in elements) {
            val el = rawEl as? JsonObject ?: continue
            if (el["type"]?.jsonPrimitive?.content != "way") continue
            val tags = extractTags(el)
            val highway = tags["highway"] ?: continue
            if (highway !in keepHighways) continue
            val nodesArr = el["nodes"]?.jsonArray ?: continue
            if (nodesArr.size < 2) continue

            val wid = el["id"]?.jsonPrimitive?.longOrNull ?: 0L
            val tracktype = tags["tracktype"]
            val surfKind = surfaceKindFor(highway, tracktype)
            val hazards = mutableListOf<String>()
            val notes = mutableListOf<String>()
            if (tags["ford"] == "yes") hazards.add("FORD")
            if (tags["bridge"] == "yes") notes.add("BRIDGE")
            if (tracktype == "grade4" || tracktype == "grade5") notes.add("ROUGH")
            val maxspeed = parseMaxspeedKph(tags["maxspeed"], highway)

            val meta = OsmFeature(
                lat = 0.0,
                lon = 0.0,
                highway = highway,
                surface = tags["surface"],
                tracktype = tracktype,
                maxspeedKph = maxspeed,
                name = tags["name"],
                ref = tags["ref"],
                hazards = hazards,
                notes = notes,
            )

            val coords = ArrayList<Triple<Long, Double, Double>>(nodesArr.size)
            for (nRaw in nodesArr) {
                val nid = nRaw.jsonPrimitive.longOrNull ?: continue
                val c = nodeCoords[nid] ?: continue
                coords.add(Triple(nid, c.first, c.second))
            }
            if (coords.size < 2) continue

            for (i in 0 until coords.size - 1) {
                val (n1, lat1, lon1) = coords[i]
                val (n2, lat2, lon2) = coords[i + 1]
                if (lat1 == lat2 && lon1 == lon2) continue
                val bFwd = bearingDeg(lat1, lon1, lat2, lon2)
                val bRev = bearingDeg(lat2, lon2, lat1, lon1)
                features.add(
                    meta.copy(
                        lat = (lat1 + lat2) / 2.0,
                        lon = (lon1 + lon2) / 2.0,
                        segLat1 = lat1,
                        segLon1 = lon1,
                        segLat2 = lat2,
                        segLon2 = lon2,
                        segBearing = bFwd,
                    )
                )
                incident.getOrPut(n1) { mutableListOf() }.add(IncidentEntry(wid, bFwd, surfKind, meta))
                incident.getOrPut(n2) { mutableListOf() }.add(IncidentEntry(wid, bRev, surfKind, meta))
            }
        }

        // Pass 3: True junctions
        val prio = mapOf(
            TrackSurfaceKind.ROAD to 3,
            TrackSurfaceKind.TRACK to 2,
            TrackSurfaceKind.OFF_TRACK to 1,
        )
        for ((nid, entries) in incident) {
            val (lat, lon) = nodeCoords[nid] ?: continue
            val deduped = dedupeBranches(entries.map { BranchBearing(it.bearing, it.surfaceKind) })
            val distinctWays = entries.map { it.wayId }.toSet().size
            var isJunction = entries.size >= 3
            if (!isJunction && distinctWays >= 2 && deduped.size >= 2) {
                val turnFromStraight = abs(abs(headingDeltaDeg(deduped[0].bearingDeg, deduped[1].bearingDeg)) - 180.0)
                if (turnFromStraight > 15.0) isJunction = true
            }
            if (!isJunction || deduped.size < 2) continue
            val primaryMeta = entries.maxBy { prio[it.surfaceKind] ?: 0 }.meta
            features.add(
                primaryMeta.copy(
                    lat = lat,
                    lon = lon,
                    isJunction = true,
                    branchBearings = deduped,
                )
            )
        }

        return features
    }

    fun pointToSegmentMeters(
        plat: Double,
        plon: Double,
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double,
    ): Double {
        val cosLat = cos(Math.toRadians(plat))
        val ax = (lon1 - plon) * 111320.0 * cosLat
        val ay = (lat1 - plat) * 111320.0
        val bx = (lon2 - plon) * 111320.0 * cosLat
        val by = (lat2 - plat) * 111320.0
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        if (lenSq == 0.0) return hypot(ax, ay)
        val t = (-(ax * dx + ay * dy) / lenSq).coerceIn(0.0, 1.0)
        return hypot(ax + t * dx, ay + t * dy)
    }

    private class SpatialGrid(features: List<OsmFeature>, private val cellDeg: Double = 0.005) {
        private val buckets = HashMap<Long, MutableList<Int>>()
        private val items = features

        init {
            for (idx in features.indices) {
                val f = features[idx]
                val keys = LinkedHashSet<Long>()
                if (f.hasSegment) {
                    keys.add(key(f.segLat1!!, f.segLon1!!))
                    keys.add(key(f.segLat2!!, f.segLon2!!))
                    keys.add(key((f.segLat1 + f.segLat2) / 2.0, (f.segLon1 + f.segLon2) / 2.0))
                } else {
                    keys.add(key(f.lat, f.lon))
                }
                for (k in keys) buckets.getOrPut(k) { mutableListOf() }.add(idx)
            }
        }

        private fun key(lat: Double, lon: Double): Long {
            val cy = floor(lat / cellDeg).toLong()
            val cx = floor(lon / cellDeg).toLong()
            return (cy shl 32) or (cx and 0xffffffffL)
        }

        fun queryNearby(lat: Double, lon: Double): List<OsmFeature> {
            val cy = floor(lat / cellDeg).toLong()
            val cx = floor(lon / cellDeg).toLong()
            val seen = HashSet<Int>()
            val out = mutableListOf<OsmFeature>()
            for (dy in -1L..1L) {
                for (dx in -1L..1L) {
                    val k = ((cy + dy) shl 32) or ((cx + dx) and 0xffffffffL)
                    val b = buckets[k] ?: continue
                    for (idx in b) {
                        if (seen.add(idx)) out.add(items[idx])
                    }
                }
            }
            return out
        }
    }

    fun smoothSurfaceHysteresis(points: List<TrackPoint>, minRunM: Double): List<TrackPoint> {
        if (points.size < 5 || minRunM <= 0.0) return points

        data class Run(val start: Int, val end: Int, var kind: TrackSurfaceKind)

        val runs = mutableListOf<Run>()
        var start = 0
        for (i in 1 until points.size) {
            if (points[i].surfaceKind != points[start].surfaceKind) {
                runs.add(Run(start, i - 1, points[start].surfaceKind))
                start = i
            }
        }
        runs.add(Run(start, points.size - 1, points[start].surfaceKind))
        if (runs.size < 3) return points

        val result = points.toMutableList()
        for (rIdx in 1 until runs.size - 1) {
            val cur = runs[rIdx]
            val prev = runs[rIdx - 1]
            val next = runs[rIdx + 1]
            val runLenM = (result[cur.end].cumKm - result[cur.start].cumKm) * 1000.0
            if (runLenM >= minRunM) continue

            val shouldAbsorb = (prev.kind == next.kind) || (
                cur.kind == TrackSurfaceKind.OFF_TRACK &&
                    (prev.kind == TrackSurfaceKind.ROAD || prev.kind == TrackSurfaceKind.TRACK)
                )
            if (!shouldAbsorb) continue

            val donorOsm = result[prev.end].osm
            for (i in cur.start..cur.end) {
                val pt = result[i]
                val mergedOsm = if (donorOsm != null) {
                    val curOsm = pt.osm
                    OsmContext(
                        highway = donorOsm.highway,
                        surface = donorOsm.surface,
                        name = donorOsm.name,
                        ref = donorOsm.ref,
                        hazards = curOsm?.hazards ?: emptyList(),
                        notes = curOsm?.notes ?: emptyList(),
                        tracktype = donorOsm.tracktype,
                        maxspeedKph = donorOsm.maxspeedKph,
                        branchBearings = curOsm?.branchBearings ?: emptyList(),
                        landmarks = curOsm?.landmarks ?: emptyList(),
                    )
                } else {
                    pt.osm
                }
                result[i] = pt.copy(surfaceKind = prev.kind, osm = mergedOsm)
            }
            cur.kind = prev.kind
        }
        return result
    }

    fun enrichStage(stage: Stage, features: List<OsmFeature>, config: RoadbookConfig): Stage {
        if (features.isEmpty()) return stage.copy(osmAvailable = false)

        val roadFeatures = features.filter { !it.isJunction && !it.isLandmark && it.highway != null }
        val poiFeatures = features.filter { !it.isJunction && !it.isLandmark && it.highway == null }
        val landmarkFeatures = features.filter { it.isLandmark && it.landmarkKind != null }
        val junctionFeatures = features.filter { it.branchBearings.isNotEmpty() }

        val roadGrid = SpatialGrid(roadFeatures)
        val poiGrid = SpatialGrid(poiFeatures)
        val landmarkGrid = SpatialGrid(landmarkFeatures)
        val junctionGrid = SpatialGrid(junctionFeatures)

        var prevSurface: TrackSurfaceKind? = null
        var prevHighway: String? = null
        val newPoints = ArrayList<TrackPoint>(stage.points.size)

        for (p in stage.points) {
            var best: OsmFeature? = null
            var bestScore = Double.POSITIVE_INFINITY
            for (f in roadGrid.queryNearby(p.lat, p.lon)) {
                val distM = if (f.hasSegment) {
                    val d = pointToSegmentMeters(p.lat, p.lon, f.segLat1!!, f.segLon1!!, f.segLat2!!, f.segLon2!!)
                    if (d > config.osmSnapRadiusM) continue
                    d
                } else {
                    val d = haversineMeters(p.lat, p.lon, f.lat, f.lon)
                    if (d > config.osmSearchRadiusM) continue
                    d
                }
                var score = distM
                val candSurf = surfaceKindFor(f.highway, f.tracktype)
                if (prevSurface != null && candSurf == prevSurface) {
                    score -= 15.0
                    if (f.highway == prevHighway) score -= 5.0
                }
                val segBrg = f.segBearing
                if (segBrg != null) {
                    val diffFwd = abs(headingDeltaDeg(p.bearingDeg, segBrg))
                    val diffRev = abs(headingDeltaDeg(p.bearingDeg, (segBrg + 180.0) % 360.0))
                    if (minOf(diffFwd, diffRev) <= 35.0) score -= 10.0
                }
                if (score < bestScore) {
                    bestScore = score
                    best = f
                }
            }

            var bestPoi: OsmFeature? = null
            var bestPoiDist = Double.POSITIVE_INFINITY
            val nearbyHazards = LinkedHashSet<String>()
            val nearbyNotes = LinkedHashSet<String>()
            for (pf in poiGrid.queryNearby(p.lat, p.lon)) {
                val d = haversineMeters(p.lat, p.lon, pf.lat, pf.lon)
                if (d <= config.osmSearchRadiusM && d < bestPoiDist) {
                    bestPoiDist = d
                    bestPoi = pf
                }
                if (d <= 40.0) {
                    nearbyHazards.addAll(pf.hazards)
                    nearbyNotes.addAll(pf.notes)
                }
            }

            var bestJct: OsmFeature? = null
            var bestJctDist = Double.POSITIVE_INFINITY
            for (jf in junctionGrid.queryNearby(p.lat, p.lon)) {
                val d = haversineMeters(p.lat, p.lon, jf.lat, jf.lon)
                if (d <= config.osmJunctionRadiusM && d < bestJctDist) {
                    bestJctDist = d
                    bestJct = jf
                }
            }

            val lmByKind = HashMap<String, LandmarkHint>()
            for (lf in landmarkGrid.queryNearby(p.lat, p.lon)) {
                val kind = lf.landmarkKind ?: continue
                val maxR = if (kind in wideLandmarkKinds) maxOf(config.osmLandmarkRadiusM, 350.0) else config.osmLandmarkRadiusM
                val distM = haversineMeters(p.lat, p.lon, lf.lat, lf.lon)
                if (distM > maxR) continue
                val prev = lmByKind[kind]
                if (prev == null || distM < prev.distM) {
                    lmByKind[kind] = LandmarkHint(
                        kind = kind,
                        side = "ON",
                        distM = kotlin.math.round(distM * 10.0) / 10.0,
                        name = lf.name,
                        lat = lf.lat,
                        lon = lf.lon,
                    )
                }
            }
            val attachedLms = lmByKind.values
                .sortedWith(compareByDescending<LandmarkHint> { landmarkPriority[it.kind] ?: 10 }.thenBy { it.distM })
                .take(4)

            val metaSrc = best ?: bestJct ?: bestPoi
            if (metaSrc == null && attachedLms.isEmpty()) {
                newPoints.add(p.copy(osm = null, surfaceKind = TrackSurfaceKind.OFF_TRACK))
            } else if (metaSrc == null) {
                newPoints.add(p.copy(osm = OsmContext(landmarks = attachedLms), surfaceKind = TrackSurfaceKind.OFF_TRACK))
            } else {
                val mergedHazards = (metaSrc.hazards + nearbyHazards).distinct()
                val mergedNotes = (metaSrc.notes + nearbyNotes).distinct()
                val surf = surfaceKindFor(metaSrc.highway, metaSrc.tracktype)
                prevSurface = surf
                prevHighway = metaSrc.highway
                newPoints.add(
                    p.copy(
                        surfaceKind = surf,
                        osm = OsmContext(
                            highway = metaSrc.highway,
                            surface = metaSrc.surface,
                            name = metaSrc.name,
                            ref = metaSrc.ref,
                            hazards = mergedHazards,
                            notes = mergedNotes,
                            tracktype = metaSrc.tracktype,
                            maxspeedKph = metaSrc.maxspeedKph,
                            branchBearings = bestJct?.branchBearings ?: emptyList(),
                            landmarks = attachedLms,
                        ),
                    )
                )
            }
        }

        val smoothed = smoothSurfaceHysteresis(newPoints, config.surfaceHysteresisM)
        return stage.copy(points = smoothed, osmAvailable = true)
    }
}
