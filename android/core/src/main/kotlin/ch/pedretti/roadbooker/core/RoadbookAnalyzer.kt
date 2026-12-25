package ch.pedretti.roadbooker.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

object RoadbookAnalyzer {
    private val speedRegex = Regex("\\d+")
    private val crossingLandmarkKinds = setOf("FORD", "GATE", "GRID", "BRIDGE", "RAILWAY", "FUEL")
    private val surfaceNoteTokens = setOf("SAND", "GRAVEL", "MUD", "SOFT", "ROCK", "PEBBLESTONE")
    private val wideLandmarkKinds = setOf("VILLAGE", "PEAK", "FUEL", "CHURCH")
    private val landmarkLabels = mapOf(
        "BUILDING" to "HOUSE",
        "WATER" to "STREAM",
        "POWERLINE" to "POWER LINE",
    )

    private fun turnSymbolFor(delta: Double, thresholdDeg: Double): Pair<String, String>? {
        if (abs(delta) < thresholdDeg) return null
        return when {
            delta < -120.0 -> "HAIRPIN_LEFT" to "TIGHT L"
            delta < -60.0 -> "TURN_LEFT" to "L"
            delta < 0.0 -> "TURN_SLIGHT_LEFT" to "KEEP L"
            delta > 120.0 -> "HAIRPIN_RIGHT" to "TIGHT R"
            delta > 60.0 -> "TURN_RIGHT" to "R"
            else -> "TURN_SLIGHT_RIGHT" to "KEEP R"
        }
    }

    private fun buildTulipBranches(
        branchBearings: List<BranchBearing>,
        bIn: Double,
        bOut: Double,
        currSurface: TrackSurfaceKind,
    ): List<TulipBranch> {
        if (branchBearings.isEmpty()) return emptyList()
        val backBearing = (bIn + 180.0) % 360.0
        val candidates = mutableListOf<Triple<Double, Double, TrackSurfaceKind>>()
        for (bb in branchBearings) {
            if (abs(headingDeltaDeg(backBearing, bb.bearingDeg)) <= 25.0) continue
            candidates.add(Triple(bb.bearingDeg, headingDeltaDeg(bIn, bb.bearingDeg), bb.surfaceKind))
        }
        if (candidates.isEmpty()) return emptyList()

        var bestIdx = -1
        var bestDiff = Double.POSITIVE_INFINITY
        candidates.forEachIndexed { idx, (brg, _, _) ->
            val diff = abs(headingDeltaDeg(brg, bOut))
            if (diff <= 30.0 && diff < bestDiff) {
                bestDiff = diff
                bestIdx = idx
            }
        }

        val branches = candidates.mapIndexed { idx, (_, rel, surf) ->
            TulipBranch(angleDeg = rel, surfaceKind = surf, isTaken = (idx == bestIdx))
        }.toMutableList()
        if (bestIdx == -1) {
            branches.add(TulipBranch(angleDeg = headingDeltaDeg(bIn, bOut), surfaceKind = currSurface, isTaken = true))
        }
        if (branches.none { !it.isTaken }) return emptyList()
        return branches.sortedBy { it.angleDeg }
    }

    private fun collectTulipLandmarks(stage: Stage, idx: Int, bIn: Double): List<LandmarkHint> {
        val curr = stage.points[idx]
        val byKind = HashMap<String, LandmarkHint>()
        val start = max(0, idx - 3)
        val end = min(stage.points.size, idx + 4)
        for (j in start until end) {
            val cand = stage.points[j]
            val lms = cand.osm?.landmarks ?: continue
            if (abs(cand.cumKm - curr.cumKm) > 0.15) continue
            for (lm in lms) {
                val lat = lm.lat ?: continue
                val lon = lm.lon ?: continue
                val distM = haversineMeters(curr.lat, curr.lon, lat, lon)
                if (distM > 180.0 && lm.kind !in wideLandmarkKinds) continue
                val side = if (lm.kind in crossingLandmarkKinds && distM <= 30.0) {
                    "ON"
                } else {
                    val brg = bearingDeg(curr.lat, curr.lon, lat, lon)
                    val rel = headingDeltaDeg(bIn, brg)
                    when {
                        rel in -150.0..-20.0 -> "L"
                        rel in 20.0..150.0 -> "R"
                        abs(rel) < 20.0 -> "AHEAD"
                        rel < 0.0 -> "L"
                        else -> "R"
                    }
                }
                val prev = byKind[lm.kind]
                if (prev == null || distM < prev.distM) {
                    byKind[lm.kind] = lm.copy(side = side, distM = round(distM * 10.0) / 10.0)
                }
            }
        }
        return byKind.values
            .sortedWith(
                compareByDescending<LandmarkHint> { OsmGraph.landmarkPriority[it.kind] ?: 10 }
                    .thenBy { it.distM }
            )
            .take(3)
    }

    private fun formatLandmarkToken(lm: LandmarkHint): String {
        val label = landmarkLabels[lm.kind] ?: lm.kind
        return if (lm.side == "ON") label else "$label ${lm.side}"
    }

    private fun parseZoneSpeed(name: String, defaultKph: Int = 30): Int {
        val v = speedRegex.find(name)?.value?.toIntOrNull()
        return if (v != null && v in 5..150) v else defaultKph
    }

    fun classifyStage(stage: Stage, config: RoadbookConfig): List<RoadbookElement> {
        require(stage.points.size >= 2) { "Stage has fewer than 2 points" }

        val pinned = HashSet<Int>()
        val wpsByIndex = HashMap<Int, MutableList<Waypoint>>()
        for (wp in stage.waypoints) {
            var bestIdx = 0
            var bestDist = Double.POSITIVE_INFINITY
            stage.points.forEachIndexed { idx, pt ->
                val d = haversineKm(wp.lat, wp.lon, pt.lat, pt.lon)
                if (d < bestDist) {
                    bestDist = d
                    bestIdx = idx
                }
            }
            if (bestDist > 1.5) continue
            pinned.add(bestIdx)
            wpsByIndex.getOrPut(bestIdx) { mutableListOf() }.add(wp)
        }

        val vertices = simplifyPoints(stage.points, config.simplifyToleranceM, pinned)
            .ifEmpty { listOf(0, stage.points.lastIndex) }

        val elements = mutableListOf<RoadbookElement>()

        fun emitStartFinish(idx: Int, kind: ElementKind, symbolKey: String, notes: List<String>) {
            val pt = stage.points[idx]
            val lms = collectTulipLandmarks(stage, idx, pt.bearingDeg)
            elements.add(
                RoadbookElement(
                    kind = kind,
                    cumKm = pt.cumKm,
                    relKm = 0.0,
                    lat = pt.lat,
                    lon = pt.lon,
                    symbolKey = symbolKey,
                    bearingDeg = null,
                    surfaceKind = pt.surfaceKind,
                    waypoint = wpsByIndex[idx]?.firstOrNull(),
                    annotations = notes,
                    landmarks = lms,
                )
            )
        }

        emitStartFinish(vertices.first(), ElementKind.START, "DSS", listOf("START"))

        var inOsmSpeedZone = false
        var lastSurface = stage.points[vertices.first()].surfaceKind
        var lastOsmSurface: String? = null
        var lastRough = false

        for (i in 1 until vertices.size - 1) {
            val idx = vertices[i]
            val prev = stage.points[vertices[i - 1]]
            val curr = stage.points[idx]
            val nxt = stage.points[vertices[i + 1]]

            val bIn = bearingDeg(prev.lat, prev.lon, curr.lat, curr.lon)
            val bOut = bearingDeg(curr.lat, curr.lon, nxt.lat, nxt.lon)
            val delta = headingDeltaDeg(bIn, bOut)

            val annotations = mutableListOf<String>()
            var symbolKey = "STRAIGHT"
            var danger = DangerLevel.NONE
            var waypoint = wpsByIndex[idx]?.firstOrNull()
            var speedLimitKph: Int? = null
            var isCp = false
            var forcedKind: ElementKind? = null
            val triggers = mutableListOf<String>()

            // Local junction lookup window around simplified vertex
            var branchBearings: List<BranchBearing> = curr.osm?.branchBearings ?: emptyList()
            if (branchBearings.isEmpty()) {
                for (j in max(0, idx - 2) until min(stage.points.size, idx + 3)) {
                    val cand = stage.points[j]
                    val b = cand.osm?.branchBearings
                    if (!b.isNullOrEmpty() && abs(cand.cumKm - curr.cumKm) <= 0.06) {
                        branchBearings = b
                        break
                    }
                }
            }
            val tulipBranches = buildTulipBranches(branchBearings, bIn, bOut, curr.surfaceKind)

            val effTurnThresh = if (tulipBranches.isNotEmpty()) {
                val hasMajorSide = tulipBranches.any {
                    !it.isTaken && (it.surfaceKind == TrackSurfaceKind.ROAD || it.surfaceKind == TrackSurfaceKind.TRACK)
                }
                if (abs(delta) >= config.turnThresholdDeg || hasMajorSide) triggers.add("junction")
                config.turnThresholdDeg
            } else {
                max(config.turnThresholdDeg, config.simpleTurnThresholdDeg)
            }

            turnSymbolFor(delta, effTurnThresh)?.let { (sym, token) ->
                symbolKey = sym
                annotations.add(token)
                triggers.add("turn")
            }

            // Elevation grade
            if (prev.ele != null && curr.ele != null && (curr.cumKm - prev.cumKm) >= 0.05) {
                val segM = (curr.cumKm - prev.cumKm) * 1000.0
                val gradePct = (curr.ele - prev.ele) / segM * 100.0
                if (abs(gradePct) >= config.steepGradePct) {
                    val tok = if (gradePct > 0) "UP_HILL" else "DOWN_HILL"
                    annotations.add(tok)
                    if (symbolKey == "STRAIGHT") symbolKey = tok
                    triggers.add("grade")
                    if (abs(gradePct) >= 18.0) danger = DangerLevel.DANGER_1
                }
            }

            // OSM hazards, transition-only surface/rough notes, and maxspeed DZ/FZ
            val osm = curr.osm
            if (osm != null) {
                var isRough = false
                for (rawTok in osm.hazards + osm.notes) {
                    val tok = rawTok.trim().uppercase()
                    if (tok.isEmpty()) continue
                    if (tok == "ROUGH") {
                        isRough = true
                        continue
                    }
                    if (tok !in annotations) {
                        annotations.add(tok)
                        triggers.add("osm")
                    }
                }
                if (isRough && !lastRough && "ROUGH" !in annotations) {
                    annotations.add("ROUGH")
                    triggers.add("osm")
                }
                lastRough = isRough

                val surfU = osm.surface?.trim()?.uppercase()?.ifEmpty { null }
                if (surfU != lastOsmSurface) {
                    if (surfU in surfaceNoteTokens && surfU != null && surfU !in annotations) {
                        annotations.add(surfU)
                        triggers.add("osm")
                    }
                    lastOsmSurface = surfU
                }

                val ms = osm.maxspeedKph
                if (ms != null) {
                    if (ms <= 50 && !inOsmSpeedZone) {
                        inOsmSpeedZone = true
                        forcedKind = ElementKind.SPEED_ZONE
                        symbolKey = "DZ"
                        speedLimitKph = ms
                        val dzTok = "DZ $ms"
                        if (dzTok !in annotations) annotations.add(dzTok)
                        triggers.add("speed_zone")
                    } else if (ms > 50 && inOsmSpeedZone) {
                        inOsmSpeedZone = false
                        forcedKind = ElementKind.SPEED_ZONE
                        symbolKey = "FZ"
                        if ("FZ" !in annotations) annotations.add("FZ")
                        triggers.add("speed_zone")
                    }
                } else if (inOsmSpeedZone) {
                    inOsmSpeedZone = false
                    forcedKind = ElementKind.SPEED_ZONE
                    symbolKey = "FZ"
                    if ("FZ" !in annotations) annotations.add("FZ")
                    triggers.add("speed_zone")
                }
            }

            if (curr.surfaceKind != lastSurface) {
                if (curr.surfaceKind == TrackSurfaceKind.OFF_TRACK && "OFF_TRACK" !in annotations) {
                    annotations.add("OFF_TRACK")
                    triggers.add("surface")
                }
                lastSurface = curr.surfaceKind
            }

            if (waypoint != null) {
                val wpUpper = waypoint.name.trim().uppercase()
                when {
                    wpUpper.startsWith("DZ") -> {
                        forcedKind = ElementKind.SPEED_ZONE
                        symbolKey = "DZ"
                        speedLimitKph = parseZoneSpeed(wpUpper, 30)
                        val dzTok = "DZ $speedLimitKph"
                        if (dzTok !in annotations) annotations.add(0, dzTok)
                    }
                    wpUpper.startsWith("FZ") -> {
                        forcedKind = ElementKind.SPEED_ZONE
                        symbolKey = "FZ"
                        if ("FZ" !in annotations) annotations.add(0, "FZ")
                    }
                    wpUpper.startsWith("CP") -> {
                        forcedKind = ElementKind.CP
                        isCp = true
                        symbolKey = "CP"
                        if ("CP" !in annotations) annotations.add(0, "CP")
                    }
                    danger == DangerLevel.DANGER_3 -> {
                        val (openR, valR) = WaypointType.WPS.defaultRadii()
                        waypoint = waypoint.copy(
                            wpType = WaypointType.WPS,
                            openRadiusM = openR,
                            validateRadiusM = valR,
                        )
                    }
                }
                triggers.add("waypoint")
            }

            val tulipLandmarks = collectTulipLandmarks(stage, idx, bIn)
            if (tulipLandmarks.any { it.kind in crossingLandmarkKinds && it.distM <= 45.0 }) {
                triggers.add("landmark_crossing")
            }

            if (triggers.isEmpty()) continue

            for (lm in tulipLandmarks.take(2)) {
                val tok = formatLandmarkToken(lm)
                if (tok !in annotations && lm.kind !in annotations) annotations.add(tok)
            }

            val kind = when {
                forcedKind != null -> forcedKind
                waypoint != null -> ElementKind.WAYPOINT
                "turn" in triggers || "junction" in triggers -> ElementKind.CURVE
                else -> ElementKind.HAZARD
            }

            elements.add(
                RoadbookElement(
                    kind = kind,
                    cumKm = curr.cumKm,
                    relKm = 0.0,
                    lat = curr.lat,
                    lon = curr.lon,
                    symbolKey = symbolKey,
                    bearingDeg = normalizeHeading360(bOut),
                    surfaceKind = curr.surfaceKind,
                    danger = danger,
                    waypoint = waypoint,
                    speedLimitKph = speedLimitKph,
                    isCp = isCp,
                    annotations = annotations,
                    tulipBranches = tulipBranches,
                    landmarks = tulipLandmarks,
                )
            )
        }

        emitStartFinish(vertices.last(), ElementKind.FINISH, "ASS", listOf("FINISH"))

        // Coalesce close interior events
        val minSpacingKm = config.minEventSpacingM / 1000.0
        val coalesced = mutableListOf<RoadbookElement>()
        for (el in elements) {
            if (el.kind == ElementKind.START || el.kind == ElementKind.FINISH) {
                coalesced.add(el)
                continue
            }
            val prev = coalesced.lastOrNull()
            if (prev != null &&
                prev.kind != ElementKind.START &&
                prev.kind != ElementKind.FINISH &&
                (el.cumKm - prev.cumKm) < minSpacingKm
            ) {
                coalesced[coalesced.lastIndex] = mergeElements(prev, el)
                continue
            }
            coalesced.add(el)
        }

        return coalesced.mapIndexed { idx, el ->
            val rel = if (idx == 0) 0.0 else max(0.0, el.cumKm - coalesced[idx - 1].cumKm)
            el.copy(relKm = rel)
        }
    }

    private fun mergeElements(prev: RoadbookElement, cur: RoadbookElement): RoadbookElement {
        val (winner, other) = when {
            cur.danger.level > prev.danger.level -> cur to prev
            cur.waypoint != null && prev.waypoint == null -> cur to prev
            else -> prev to cur
        }
        val mergedNotes = (prev.annotations + cur.annotations).distinct()
        val lmMap = HashMap<String, LandmarkHint>()
        for (lm in winner.landmarks + other.landmarks) {
            val existing = lmMap[lm.kind]
            if (existing == null || lm.distM < existing.distM) lmMap[lm.kind] = lm
        }
        val mergedLms = lmMap.values
            .sortedWith(
                compareByDescending<LandmarkHint> { OsmGraph.landmarkPriority[it.kind] ?: 10 }
                    .thenBy { it.distM }
            )
            .take(3)
        return winner.copy(
            cumKm = min(prev.cumKm, cur.cumKm),
            annotations = mergedNotes,
            speedLimitKph = winner.speedLimitKph ?: other.speedLimitKph,
            isCp = prev.isCp || cur.isCp,
            tulipBranches = winner.tulipBranches.ifEmpty { other.tulipBranches },
            landmarks = mergedLms,
            relKm = 0.0,
        )
    }

    private fun extractSpeedZones(stage: Stage, elements: List<RoadbookElement>): List<SpeedZone> {
        val zones = mutableListOf<SpeedZone>()
        var openStartKm = 0.0
        var openLimit = 30
        var openTulip = -1

        elements.forEachIndexed { idx, el ->
            val isDz = el.symbolKey == "DZ" ||
                el.speedLimitKph != null ||
                el.annotations.any { it.startsWith("DZ") }
            val isFz = el.symbolKey == "FZ" || "FZ" in el.annotations
            if (isDz) {
                if (openTulip >= 0) {
                    zones.add(SpeedZone(openStartKm, el.cumKm, openLimit, openTulip, idx))
                }
                openStartKm = el.cumKm
                openLimit = el.speedLimitKph ?: 30
                openTulip = idx
            } else if (isFz && openTulip >= 0) {
                zones.add(SpeedZone(openStartKm, el.cumKm, openLimit, openTulip, idx))
                openTulip = -1
            }
        }
        if (openTulip >= 0) {
            zones.add(SpeedZone(openStartKm, stage.distanceKm, openLimit, openTulip, elements.lastIndex))
        }
        return zones
    }

    private fun nearestTrackPoint(stage: Stage, targetKm: Double): TrackPoint =
        stage.points.minBy { abs(it.cumKm - targetKm) }

    fun buildBundle(
        stages: List<Stage>,
        stageIndex: Int,
        osmFetcher: OsmFetcher,
        config: RoadbookConfig,
    ): RoadbookBundle {
        require(stages.isNotEmpty()) { "No stages in GPX" }
        require(stageIndex in 1..stages.size) { "Stage $stageIndex out of range (1..${stages.size})" }
        val rawStage = stages[stageIndex - 1]
        val stage = if (config.useOsm) {
            val features = osmFetcher.fetchForStage(rawStage, config)
            OsmGraph.enrichStage(rawStage, features, config)
        } else {
            rawStage
        }
        val elements = classifyStage(stage, config)
        val n = elements.size
        val shortNext = BooleanArray(n) { i ->
            i + 1 < n && (elements[i + 1].cumKm - elements[i].cumKm) * 1000.0 < config.shortDistanceRuleM
        }
        val shortPrev = BooleanArray(n) { i ->
            i > 0 && (elements[i].cumKm - elements[i - 1].cumKm) * 1000.0 < config.shortDistanceRuleM
        }

        val bounds = Bounds(
            minLat = stage.points.minOf { it.lat },
            minLon = stage.points.minOf { it.lon },
            maxLat = stage.points.maxOf { it.lat },
            maxLon = stage.points.maxOf { it.lon },
        )

        val digitalTrack = stage.points.map {
            DigitalTrackPoint(
                lat = it.lat,
                lon = it.lon,
                ele = it.ele,
                cumKm = it.cumKm,
                bearingDeg = it.bearingDeg,
                surfaceKind = it.surfaceKind,
            )
        }

        val digitalTulips = elements.mapIndexed { idx, el ->
            val matched = nearestTrackPoint(stage, el.cumKm)
            val wp = el.waypoint?.let { w ->
                val (defOpen, defVal) = w.wpType.defaultRadii()
                w.copy(
                    openRadiusM = w.openRadiusM ?: defOpen,
                    validateRadiusM = w.validateRadiusM ?: defVal,
                )
            }
            DigitalTulip(
                index = idx,
                marginal = config.marginalStart + idx,
                kind = el.kind,
                cumKm = el.cumKm,
                relKm = el.relKm,
                cumKmDisplay = formatEuropeanKm(el.cumKm),
                relKmDisplay = formatEuropeanKm(el.relKm),
                lat = el.lat,
                lon = el.lon,
                ele = matched.ele,
                osmHighway = matched.osm?.highway,
                osmSurface = matched.osm?.surface,
                osmName = matched.osm?.name,
                osmTracktype = matched.osm?.tracktype,
                bearingDeg = el.bearingDeg,
                symbolKey = el.symbolKey,
                surfaceKind = el.surfaceKind,
                danger = el.danger.level,
                isCp = el.isCp,
                speedLimitKph = el.speedLimitKph,
                shortNextArrow = shortNext[idx],
                shortPrevHighlight = shortPrev[idx],
                annotations = el.annotations,
                waypoint = wp,
                tulipBranches = el.tulipBranches,
                landmarks = el.landmarks,
            )
        }

        val stageLmMap = LinkedHashMap<String, LandmarkHint>()
        for (el in elements) {
            for (lm in el.landmarks) {
                val lat = lm.lat ?: continue
                val lon = lm.lon ?: continue
                val key = "${lm.kind}|${"%.4f".format(lat)}|${"%.4f".format(lon)}"
                stageLmMap.putIfAbsent(key, lm)
            }
        }
        for (pt in stage.points) {
            for (lm in pt.osm?.landmarks.orEmpty()) {
                val lat = lm.lat ?: continue
                val lon = lm.lon ?: continue
                val key = "${lm.kind}|${"%.4f".format(lat)}|${"%.4f".format(lon)}"
                stageLmMap.putIfAbsent(key, lm)
            }
        }
        val stageLandmarks = stageLmMap.values
            .sortedWith(
                compareByDescending<LandmarkHint> { OsmGraph.landmarkPriority[it.kind] ?: 10 }
                    .thenBy { it.distM }
            )
            .take(250)

        return RoadbookBundle(
            schemaVersion = "1.0",
            stage = StageMeta(
                index = stage.index,
                name = stage.name,
                distanceKm = stage.distanceKm,
                distanceDisplay = formatEuropeanKm(stage.distanceKm),
                ssKm = stage.ssKm,
                ssDisplay = formatEuropeanKm(stage.ssKm),
                osmAvailable = stage.osmAvailable,
                bounds = bounds,
            ),
            track = digitalTrack,
            tulips = digitalTulips,
            speedZones = extractSpeedZones(stage, elements),
            stageLandmarks = stageLandmarks,
            availableStages = stages.map {
                StageSummary(it.index, it.name, it.distanceKm, it.points.size)
            },
        )
    }
}
