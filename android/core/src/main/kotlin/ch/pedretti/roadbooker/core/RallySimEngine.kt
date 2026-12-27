package ch.pedretti.roadbooker.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class DriveMode {
    LIVE_GPS,
    REPLAY,
    FREE_STEER,
}

enum class StageState {
    READY,
    RUNNING,
    FINISHED,
}

enum class WaypointStatus {
    LOCKED,
    OPEN,
    VALIDATED,
    MISSED,
}

enum class AudioCue {
    WP_OPEN,
    WP_VALIDATED,
    OVERSPEED,
    OFF_TRACK,
}

data class SnapResult(
    val mode: String,
    val tulipMarginal: Int,
    val snappedKm: Double,
    val offTrackMeters: Double? = null,
)

data class LiveWaypointState(
    val tulipIndex: Int,
    val cumKm: Double,
    val name: String,
    val number: String,
    val wpType: WaypointType,
    val lat: Double,
    val lon: Double,
    val openRadiusM: Double,
    val validateRadiusM: Double,
    var status: WaypointStatus = WaypointStatus.LOCKED,
    var distM: Double = 0.0,
    var bearingDeg: Int = 0,
    var relArrowDeg: Double = 0.0,
    var minDistM: Double = Double.POSITIVE_INFINITY,
)

data class SpeedZoneState(
    val limitKph: Int,
    val approaching: Boolean,
    val inZone: Boolean,
    val overspeed: Boolean,
    val distToStartM: Double,
    val distToEndM: Double,
)

data class RallyEvent(
    val timeSec: Double,
    val kind: String,
    val message: String,
)

data class RallySnapshot(
    val lat: Double,
    val lon: Double,
    val ele: Double?,
    val trueKm: Double,
    val odoKm: Double,
    val partialKm: Double,
    val speedKph: Double,
    val capDeg: Int,
    val mode: DriveMode,
    val running: Boolean,
    val stageState: StageState,
    val elapsedSec: Double,
    val penaltySec: Double,
    val activeTulipIdx: Int,
    val autoScroll: Boolean,
    val activeSpeedZone: SpeedZoneState?,
    val openWaypoint: LiveWaypointState?,
    val waypoints: List<LiveWaypointState>,
    val events: List<RallyEvent>,
    val offTrackMeters: Double = 0.0,
    val isOffTrack: Boolean = false,
    val returnToTrackBearingDeg: Int? = null,
    val nearestTrackKm: Double? = null,
    val nearestTrackLat: Double? = null,
    val nearestTrackLon: Double? = null,
)

class RallySimEngine(val bundle: RoadbookBundle) {
    private val track = bundle.track
    private val tulips = bundle.tulips
    private val speedZones = bundle.speedZones
    val stageDistanceKm: Double = bundle.stage.distanceKm

    var mode: DriveMode = DriveMode.REPLAY
        private set
    var autoScroll: Boolean = true
    var positionAutoSnap: Boolean = true
    var timeScale: Double = 1.0
    var driftPct: Double = 0.0
    var targetSpeedKph: Double = 55.0
    var steerInput: Double = 0.0
    var throttleInput: Double = 0.0

    var lat: Double = 0.0
        private set
    var lon: Double = 0.0
        private set
    var ele: Double? = null
        private set
    var trueKm: Double = 0.0
        private set
    var odoKm: Double = 0.0
        private set
    var partialKm: Double = 0.0
        private set
    var speedKph: Double = 0.0
        private set
    var capDeg: Double = 0.0
        private set
    var running: Boolean = false
        private set
    var stageState: StageState = StageState.READY
        private set
    var elapsedSec: Double = 0.0
        private set
    var penaltySec: Double = 0.0
        private set
    var activeTulipIdx: Int = 0
        private set

    private var odoCalibrationKm: Double = 0.0
    private var overspeedAccumSec: Double = 0.0
    private val dzApproached = HashSet<Int>()
    private val dzEntered = HashSet<Int>()
    private val fzExited = HashSet<Int>()
    private val waypoints = mutableListOf<LiveWaypointState>()
    private val events = mutableListOf<RallyEvent>()
    private val pendingAudio = mutableListOf<AudioCue>()
    private var activeSpeedZone: SpeedZoneState? = null
    private var lastLiveLat: Double? = null
    private var lastLiveLon: Double? = null
    private var odoAnchorLat: Double? = null
    private var odoAnchorLon: Double? = null
    private var offTrackMeters: Double = 0.0
    private var isOffTrack: Boolean = false
    private var returnToTrackBearingDeg: Int? = null
    private var nearestTrackKm: Double? = null
    private var nearestTrackLat: Double? = null
    private var nearestTrackLon: Double? = null

    private data class TrackProjection(
        val trackKm: Double,
        val projLat: Double,
        val projLon: Double,
        val distM: Double,
        val segBearingDeg: Double,
    )

    init {
        reset()
    }

    fun reset() {
        val start = track.firstOrNull()
        lat = start?.lat ?: 0.0
        lon = start?.lon ?: 0.0
        ele = start?.ele
        trueKm = 0.0
        odoKm = 0.0
        odoCalibrationKm = 0.0
        partialKm = 0.0
        speedKph = if (mode == DriveMode.LIVE_GPS) 0.0 else targetSpeedKph
        capDeg = start?.bearingDeg ?: 0.0
        running = false
        stageState = StageState.READY
        elapsedSec = 0.0
        penaltySec = 0.0
        activeTulipIdx = 0
        overspeedAccumSec = 0.0
        dzApproached.clear()
        dzEntered.clear()
        fzExited.clear()
        events.clear()
        pendingAudio.clear()
        activeSpeedZone = null
        lastLiveLat = null
        lastLiveLon = null
        odoAnchorLat = null
        odoAnchorLon = null
        offTrackMeters = 0.0
        isOffTrack = false
        returnToTrackBearingDeg = null
        nearestTrackKm = null
        nearestTrackLat = null
        nearestTrackLon = null

        waypoints.clear()
        for (t in tulips) {
            val wp = t.waypoint ?: continue
            val (defOpen, defVal) = wp.wpType.defaultRadii()
            waypoints.add(
                LiveWaypointState(
                    tulipIndex = t.index,
                    cumKm = t.cumKm,
                    name = wp.name,
                    number = wp.number,
                    wpType = wp.wpType,
                    lat = wp.lat,
                    lon = wp.lon,
                    openRadiusM = wp.openRadiusM ?: defOpen,
                    validateRadiusM = wp.validateRadiusM ?: defVal,
                    distM = haversineMeters(lat, lon, wp.lat, wp.lon),
                )
            )
        }
        updateWaypointMetrics()
        updateSpeedZoneState(0.0)
    }

    fun drainAudioCues(): List<AudioCue> {
        if (pendingAudio.isEmpty()) return emptyList()
        val copy = pendingAudio.toList()
        pendingAudio.clear()
        return copy
    }

    fun setMode(newMode: DriveMode) {
        mode = newMode
        if (newMode == DriveMode.LIVE_GPS) {
            lastLiveLat = null
            lastLiveLon = null
            odoAnchorLat = null
            odoAnchorLon = null
        } else {
            speedKph = targetSpeedKph
        }
    }

    fun play() {
        if (stageState == StageState.FINISHED) return
        running = true
        if (stageState == StageState.READY) {
            stageState = StageState.RUNNING
            emitEvent("stage", "DSS — Stage started")
        }
    }

    fun pause() {
        running = false
    }

    fun adjustOdo(deltaKm: Double) {
        odoCalibrationKm += deltaKm
        odoKm = max(0.0, odoKm + deltaKm)
        syncActiveTulipFromKm(odoKm)
    }

    /**
     * FIM Mode SNAP: calibrate ICO ODO & progress to the target roadbook tulip.
     * - If the user manually scrolled (`!autoScroll`), snaps to the selected tulip.
     * - If `autoScroll` is ON, snaps to the nearest tulip (forward or backward)
     *   so pressing SNAP when arriving at #2 (1,50) with ODO=1,44 snaps forward to #2.
     */
    fun snapOdoFim(): SnapResult? {
        if (tulips.isEmpty()) return null
        val targetIdx = if (!autoScroll) {
            activeTulipIdx.coerceIn(0, tulips.lastIndex)
        } else {
            tulips.indices.minByOrNull { kotlin.math.abs(tulips[it].cumKm - odoKm) } ?: activeTulipIdx
        }
        val t = tulips[targetIdx]
        val delta = t.cumKm - odoKm
        odoCalibrationKm += delta
        activeTulipIdx = targetIdx
        odoKm = t.cumKm
        trueKm = t.cumKm
        partialKm = 0.0
        autoScroll = true
        if (mode == DriveMode.LIVE_GPS && lastLiveLat != null && lastLiveLon != null) {
            odoAnchorLat = lastLiveLat
            odoAnchorLon = lastLiveLon
        }
        updateWaypointMetrics()
        updateSpeedZoneState(0.0)
        emitEvent("odo", "SNAP ODO → #${t.marginal} (${formatEuropeanKm(t.cumKm)} km)")
        return SnapResult(
            mode = "FIM",
            tulipMarginal = t.marginal,
            snappedKm = t.cumKm,
            offTrackMeters = if (nearestTrackKm != null) offTrackMeters else null,
        )
    }

    fun snapOdoToActiveTulip() {
        snapOdoFim()
    }

    /**
     * Map Mode SNAP: project current GPS coordinates onto the GPX track, sync ODO/trueKm
     * and jump to the matching roadbook tulip, preserving partial distance since that tulip.
     */
    fun snapToGpsPosition(): SnapResult? {
        val proj = projectOntoTrack(lat, lon) ?: return snapOdoFim()
        updateTrackProjectionState(proj, emitAlert = false)
        val delta = proj.trackKm - odoKm
        odoCalibrationKm += delta
        trueKm = proj.trackKm
        odoKm = proj.trackKm
        autoScroll = true
        syncActiveTulipFromKm(proj.trackKm)
        val active = tulips.getOrNull(activeTulipIdx)
        partialKm = if (active != null) max(0.0, proj.trackKm - active.cumKm) else 0.0
        if (mode == DriveMode.LIVE_GPS && lastLiveLat != null && lastLiveLon != null) {
            odoAnchorLat = lastLiveLat
            odoAnchorLon = lastLiveLon
        }
        updateWaypointMetrics()
        updateSpeedZoneState(0.0)
        val marg = active?.marginal ?: 1
        emitEvent("odo", "SNAP GPS → ${formatEuropeanKm(proj.trackKm)} km (#$marg)")
        return SnapResult(
            mode = "MAP",
            tulipMarginal = marg,
            snappedKm = proj.trackKm,
            offTrackMeters = proj.distM,
        )
    }

    fun resetPartial() {
        partialKm = 0.0
    }

    fun scrollTulip(delta: Int) {
        if (tulips.isEmpty()) return
        autoScroll = false
        activeTulipIdx = (activeTulipIdx + delta).coerceIn(0, tulips.lastIndex)
    }

    fun selectTulip(index: Int) {
        if (tulips.isEmpty()) return
        activeTulipIdx = index.coerceIn(0, tulips.lastIndex)
    }

    fun seekKm(km: Double) {
        if (track.isEmpty()) return
        val clamped = km.coerceIn(0.0, stageDistanceKm)
        val (sLat, sLon, sEle, sBrg) = sampleTrack(clamped)
        trueKm = clamped
        lat = sLat
        lon = sLon
        ele = sEle
        capDeg = sBrg
        odoKm = max(0.0, clamped * (1.0 + driftPct / 100.0) + odoCalibrationKm)
        partialKm = 0.0
        syncActiveTulipFromKm(odoKm)
        updateWaypointMetrics()
        updateSpeedZoneState(0.0)
    }

    fun onCompassHeading(deg: Double) {
        // Use magnetometer heading only when stopped or moving slowly in LIVE_GPS mode
        if (mode == DriveMode.LIVE_GPS && speedKph < 3.0 && deg.isFinite()) {
            capDeg = ((deg % 360.0) + 360.0) % 360.0
            updateWaypointMetrics()
        }
    }

    fun onLiveLocation(
        newLat: Double,
        newLon: Double,
        speedMps: Float,
        bearingDeg: Float,
        altitudeM: Double?,
        hasBearing: Boolean,
        dtSec: Double = 1.0,
        accuracyM: Float? = null,
        hasSpeed: Boolean = true,
    ): RallySnapshot {
        // Reject wildly inaccurate fixes without polluting state or odometer.
        if (accuracyM != null && accuracyM > 60f) {
            return snapshot()
        }
        val goodAccuracy = accuracyM == null || accuracyM <= 30f

        val prevLat = lastLiveLat
        val prevLon = lastLiveLon
        val effectiveKph = if (hasSpeed && speedMps.isFinite() && speedMps >= 0f) {
            speedMps * 3.6
        } else if (prevLat != null && prevLon != null && dtSec > 0.1) {
            (haversineKm(prevLat, prevLon, newLat, newLon) / (dtSec / 3600.0)).coerceAtLeast(0.0)
        } else {
            0.0
        }
        speedKph = effectiveKph
        if (altitudeM != null && altitudeM.isFinite()) ele = altitudeM

        if (stageState == StageState.READY && goodAccuracy && effectiveKph >= 2.0) {
            stageState = StageState.RUNNING
            emitEvent("stage", "DSS — Live stage started")
        }
        if (stageState == StageState.RUNNING) {
            elapsedSec += max(0.0, dtSec)
        }

        // GNSS odometer with accuracy gate, noise deadband, and spike rejection.
        if (goodAccuracy) {
            val anchorLat = odoAnchorLat
            val anchorLon = odoAnchorLon
            if (anchorLat == null || anchorLon == null) {
                odoAnchorLat = newLat
                odoAnchorLon = newLon
            } else if (effectiveKph >= 2.0) {
                val dsAnchorKm = haversineKm(anchorLat, anchorLon, newLat, newLon)
                val impliedJumpKph = if (dtSec > 0.05) dsAnchorKm / (dtSec / 3600.0) else 0.0
                if (dsAnchorKm > 0.5 || impliedJumpKph > 260.0) {
                    // Reject GPS spike: re-anchor without inflating distance.
                    odoAnchorLat = newLat
                    odoAnchorLon = newLon
                } else {
                    val deadbandM = max(4.0, (accuracyM?.toDouble() ?: 5.0) * 0.65)
                    if (dsAnchorKm * 1000.0 >= deadbandM) {
                        trueKm += dsAnchorKm
                        val drifted = dsAnchorKm * (1.0 + driftPct / 100.0)
                        odoKm = max(0.0, odoKm + drifted)
                        partialKm = max(0.0, partialKm + drifted)
                        odoAnchorLat = newLat
                        odoAnchorLon = newLon
                    }
                }
            }
        }

        if (hasBearing && effectiveKph >= 3.0 && bearingDeg.isFinite()) {
            capDeg = ((bearingDeg.toDouble() % 360.0) + 360.0) % 360.0
        }
        lat = newLat
        lon = newLon
        lastLiveLat = newLat
        lastLiveLon = newLon

        // Track projection, off-track alert (with hysteresis), and GPS position-based auto-snap.
        val proj = projectOntoTrack(newLat, newLon)
        if (proj != null) {
            updateTrackProjectionState(proj, emitAlert = goodAccuracy)
            if (!isOffTrack && proj.distM <= 40.0) {
                trueKm = proj.trackKm
                if (autoScroll && positionAutoSnap) {
                    syncActiveTulipFromKm(proj.trackKm)
                } else if (autoScroll) {
                    syncActiveTulipFromKm(odoKm)
                }
            } else if (autoScroll) {
                syncActiveTulipFromKm(odoKm)
            }
        } else if (autoScroll) {
            syncActiveTulipFromKm(odoKm)
        }

        updateWaypointMetrics()
        updateSpeedZoneState(dtSec)
        return snapshot()
    }

    fun tick(dtSec: Double): RallySnapshot {
        if (!running || stageState == StageState.FINISHED || dtSec <= 0.0 || mode == DriveMode.LIVE_GPS) {
            return snapshot()
        }
        val clampedDt = min(dtSec, 0.5)
        val scaledDt = clampedDt * timeScale
        elapsedSec += scaledDt

        val dsKm: Double
        if (mode == DriveMode.REPLAY) {
            speedKph = targetSpeedKph
            dsKm = (speedKph / 3600.0) * scaledDt
            trueKm = min(stageDistanceKm, trueKm + dsKm)
            val (sLat, sLon, sEle, sBrg) = sampleTrack(trueKm)
            lat = sLat
            lon = sLon
            ele = sEle
            capDeg = sBrg
            if (stageDistanceKm > 0.0 && trueKm >= stageDistanceKm) {
                stageState = StageState.FINISHED
                running = false
                emitEvent("stage", "ASS — Stage finished", AudioCue.WP_VALIDATED)
            }
        } else {
            if (throttleInput != 0.0) {
                speedKph = (speedKph + throttleInput * 28.0 * clampedDt).coerceIn(0.0, 160.0)
            }
            if (steerInput != 0.0) {
                capDeg = ((capDeg + steerInput * 55.0 * clampedDt) % 360.0 + 360.0) % 360.0
            }
            dsKm = (speedKph / 3600.0) * scaledDt
            val (nLat, nLon) = destinationPoint(lat, lon, capDeg, dsKm * 1000.0)
            lat = nLat
            lon = nLon
            trueKm += dsKm
            projectOntoTrack(lat, lon)?.let { updateTrackProjectionState(it, emitAlert = true) }
        }

        val drifted = dsKm * (1.0 + driftPct / 100.0)
        odoKm = max(0.0, odoKm + drifted)
        partialKm = max(0.0, partialKm + drifted)

        if (autoScroll) syncActiveTulipFromKm(odoKm)
        updateWaypointMetrics()
        updateSpeedZoneState(scaledDt)
        return snapshot()
    }

    private data class TrackSample(val lat: Double, val lon: Double, val ele: Double?, val bearingDeg: Double)

    private fun sampleTrack(km: Double): TrackSample {
        if (track.isEmpty()) return TrackSample(0.0, 0.0, null, 0.0)
        if (km <= track.first().cumKm) {
            val p = track.first()
            return TrackSample(p.lat, p.lon, p.ele, p.bearingDeg)
        }
        val last = track.last()
        if (km >= last.cumKm) return TrackSample(last.lat, last.lon, last.ele, last.bearingDeg)

        var lo = 0
        var hi = track.lastIndex
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (track[mid].cumKm <= km) lo = mid else hi = mid
        }
        val a = track[lo]
        val b = track[hi]
        val span = b.cumKm - a.cumKm
        val frac = if (span > 0.0) (km - a.cumKm) / span else 0.0
        val sLat = a.lat + (b.lat - a.lat) * frac
        val sLon = a.lon + (b.lon - a.lon) * frac
        val sEle = if (a.ele != null && b.ele != null) a.ele + (b.ele - a.ele) * frac else a.ele ?: b.ele
        val sBrg = if (span > 0.0) bearingDeg(a.lat, a.lon, b.lat, b.lon) else a.bearingDeg
        return TrackSample(sLat, sLon, sEle, sBrg)
    }

    private fun projectOntoTrack(pLat: Double, pLon: Double): TrackProjection? {
        if (track.size < 2) return null
        val cosLat = kotlin.math.cos(Math.toRadians(pLat)).coerceAtLeast(0.1)
        val degToM = 111_195.0
        var bestGlobal: TrackProjection? = null
        var bestLocal: TrackProjection? = null

        for (i in 0 until track.size - 1) {
            val a = track[i]
            val b = track[i + 1]
            val ax = (a.lon - pLon) * degToM * cosLat
            val ay = (a.lat - pLat) * degToM
            val bx = (b.lon - pLon) * degToM * cosLat
            val by = (b.lat - pLat) * degToM
            val dx = bx - ax
            val dy = by - ay
            val lenSq = dx * dx + dy * dy
            val t = if (lenSq > 1e-6) {
                (-(ax * dx + ay * dy) / lenSq).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            val projX = ax + t * dx
            val projY = ay + t * dy
            val distM = kotlin.math.hypot(projX, projY)
            val projLat = a.lat + (b.lat - a.lat) * t
            val projLon = a.lon + (b.lon - a.lon) * t
            val projKm = a.cumKm + (b.cumKm - a.cumKm) * t
            val segBrg = if (lenSq > 1e-6) bearingDeg(a.lat, a.lon, b.lat, b.lon) else a.bearingDeg
            val cand = TrackProjection(projKm, projLat, projLon, distM, segBrg)

            if (bestGlobal == null || cand.distM < bestGlobal.distM) {
                bestGlobal = cand
            }
            // Prefer segments near current progress & matching heading on loops/crossings.
            val nearProgress = kotlin.math.abs(projKm - trueKm) <= 1.5
            val headingOk = speedKph < 5.0 || kotlin.math.abs(headingDeltaDeg(capDeg, segBrg)) <= 80.0
            if (nearProgress && headingOk && cand.distM <= 100.0) {
                if (bestLocal == null || cand.distM < bestLocal.distM) {
                    bestLocal = cand
                }
            }
        }
        return bestLocal ?: bestGlobal
    }

    private fun updateTrackProjectionState(proj: TrackProjection, emitAlert: Boolean) {
        offTrackMeters = proj.distM
        nearestTrackKm = proj.trackKm
        nearestTrackLat = proj.projLat
        nearestTrackLon = proj.projLon
        returnToTrackBearingDeg = normalizeHeading360(bearingDeg(lat, lon, proj.projLat, proj.projLon))

        val wasOff = isOffTrack
        if (!wasOff && proj.distM > 45.0) {
            isOffTrack = true
            if (emitAlert) {
                emitEvent(
                    "off_track",
                    "OFF TRACK ${proj.distM.toInt()} m · CAP %03d°".format(returnToTrackBearingDeg ?: 0),
                    AudioCue.OFF_TRACK,
                )
            }
        } else if (wasOff && proj.distM <= 30.0) {
            isOffTrack = false
            if (emitAlert) {
                emitEvent("on_track", "Back on track (${proj.distM.toInt()} m)")
            }
        }
    }

    private fun syncActiveTulipFromKm(km: Double) {
        if (tulips.isEmpty()) return
        if (stageState == StageState.FINISHED) {
            activeTulipIdx = tulips.lastIndex
            return
        }
        val refKm = km + 0.015
        var idx = 0
        for (i in tulips.indices) {
            if (tulips[i].cumKm <= refKm) idx = i else break
        }
        activeTulipIdx = idx
    }

    private fun updateWaypointMetrics() {
        for (wp in waypoints) {
            val dist = haversineMeters(lat, lon, wp.lat, wp.lon)
            val brg = bearingDeg(lat, lon, wp.lat, wp.lon)
            wp.distM = dist
            wp.bearingDeg = normalizeHeading360(brg)
            wp.relArrowDeg = headingDeltaDeg(capDeg, brg)
            if (dist < wp.minDistM) wp.minDistM = dist

            if (wp.status == WaypointStatus.LOCKED || wp.status == WaypointStatus.OPEN) {
                if (dist <= wp.validateRadiusM) {
                    wp.status = WaypointStatus.VALIDATED
                    emitEvent("wp_ok", "${wp.name} VALIDATED", AudioCue.WP_VALIDATED)
                    continue
                }
                if (wp.status == WaypointStatus.LOCKED && dist <= wp.openRadiusM) {
                    wp.status = WaypointStatus.OPEN
                    emitEvent("wp_open", "${wp.name} OPEN (${dist.toInt()} m)", AudioCue.WP_OPEN)
                }
            }

            val pastKm = trueKm - wp.cumKm
            val movedAway = dist > wp.validateRadiusM && dist > wp.minDistM + 100.0
            if ((wp.status == WaypointStatus.LOCKED || wp.status == WaypointStatus.OPEN) &&
                ((pastKm > 0.35 && movedAway) || stageState == StageState.FINISHED)
            ) {
                val pen = if (wp.wpType == WaypointType.WPS) 1800.0 else 900.0
                wp.status = WaypointStatus.MISSED
                penaltySec += pen
                emitEvent("wp_miss", "${wp.name} MISSED (+${formatTimeMMSS(pen)})", AudioCue.OVERSPEED)
            }
        }
    }

    private fun updateSpeedZoneState(scaledDtSec: Double) {
        var best: SpeedZoneState? = null
        for (i in speedZones.indices) {
            val z = speedZones[i]
            val distToStartM = (z.startKm - trueKm) * 1000.0
            val distToEndM = (z.endKm - trueKm) * 1000.0
            if (trueKm >= z.startKm && trueKm <= z.endKm) {
                val overspeed = speedKph > z.limitKph + 1.0
                if (dzEntered.add(i)) {
                    emitEvent("dz", "DZ ${z.limitKph} — Speed Zone active", AudioCue.WP_OPEN)
                }
                if (overspeed && scaledDtSec > 0.0) {
                    overspeedAccumSec += scaledDtSec
                    if (overspeedAccumSec >= 2.0) {
                        overspeedAccumSec -= 2.0
                        penaltySec += 10.0
                        emitEvent("overspeed", "DZ ${z.limitKph} OVERSPEED (+00:10)", AudioCue.OVERSPEED)
                    }
                } else if (!overspeed) {
                    overspeedAccumSec = 0.0
                }
                best = SpeedZoneState(z.limitKph, false, true, overspeed, 0.0, max(0.0, distToEndM))
                break
            }
            if (distToEndM < 0.0 && i in dzEntered && fzExited.add(i)) {
                overspeedAccumSec = 0.0
                emitEvent("fz", "FZ — End of Speed Zone")
            }
            if (distToStartM > 0.0 && distToStartM <= 150.0) {
                if (dzApproached.add(i)) {
                    emitEvent("dz_warn", "Approaching DZ ${z.limitKph} (${distToStartM.toInt()} m)")
                }
                best = SpeedZoneState(z.limitKph, true, false, false, distToStartM, distToEndM)
                break
            }
        }
        activeSpeedZone = best
    }

    private fun emitEvent(kind: String, message: String, audio: AudioCue? = null) {
        events.add(0, RallyEvent(elapsedSec, kind, message))
        if (events.size > 16) events.removeAt(events.lastIndex)
        if (audio != null) pendingAudio.add(audio)
    }

    fun snapshot(): RallySnapshot = RallySnapshot(
        lat = lat,
        lon = lon,
        ele = ele,
        trueKm = trueKm,
        odoKm = odoKm,
        partialKm = partialKm,
        speedKph = speedKph,
        capDeg = normalizeHeading360(capDeg),
        mode = mode,
        running = running,
        stageState = stageState,
        elapsedSec = elapsedSec,
        penaltySec = penaltySec,
        activeTulipIdx = activeTulipIdx,
        autoScroll = autoScroll,
        activeSpeedZone = activeSpeedZone,
        openWaypoint = waypoints.filter { it.status == WaypointStatus.OPEN }.minByOrNull { it.distM },
        waypoints = waypoints.map { it.copy() },
        events = events.toList(),
        offTrackMeters = offTrackMeters,
        isOffTrack = isOffTrack,
        returnToTrackBearingDeg = returnToTrackBearingDeg,
        nearestTrackKm = nearestTrackKm,
        nearestTrackLat = nearestTrackLat,
        nearestTrackLon = nearestTrackLon,
    )
}
