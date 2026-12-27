package ch.pedretti.roadbooker.service

import android.content.Context
import android.content.SharedPreferences
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.view.KeyEvent
import ch.pedretti.roadbooker.canvas.SlippyTileCache
import ch.pedretti.roadbooker.core.AudioCue
import ch.pedretti.roadbooker.core.DestinationCandidate
import ch.pedretti.roadbooker.core.DriveMode
import ch.pedretti.roadbooker.core.RallySimEngine
import ch.pedretti.roadbooker.core.RallySnapshot
import ch.pedretti.roadbooker.core.RoadbookBundle
import ch.pedretti.roadbooker.core.RoutePlanner
import ch.pedretti.roadbooker.core.RoutePlannerClient
import ch.pedretti.roadbooker.core.RouteProfile
import ch.pedretti.roadbooker.core.SnapResult
import ch.pedretti.roadbooker.data.RoadbookRepository
import ch.pedretti.roadbooker.data.StoredRoadbook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class WheelControlMode(val label: String) {
    NOTES("NOTE"),
    ODO("ODO"),
}

data class RallyUiState(
    val activeId: String? = null,
    val bundle: RoadbookBundle? = null,
    val snapshot: RallySnapshot? = null,
    val library: List<StoredRoadbook> = emptyList(),
    val loading: Boolean = false,
    val loadingMessage: String = "Parsing GPX & enriching with Overpass OSM…",
    val error: String? = null,
    val showMap: Boolean = false,
    val nightMode: Boolean = false,
    val keepScreenOn: Boolean = true,
    val wheelControlsEnabled: Boolean = false,
    val wheelControlMode: WheelControlMode = WheelControlMode.NOTES,
    val lastHardwareKeyLabel: String? = null,
    val lastGpsLat: Double? = null,
    val lastGpsLon: Double? = null,
    val recentDestinations: List<DestinationCandidate> = emptyList(),
    val lastRouteProfile: RouteProfile = RouteProfile.ENDURO_TRAIL,
    val positionAutoSnap: Boolean = true,
    val odoCalibrationPct: Double = 0.0,
    val mapRecenterTick: Long = 0L,
    val timeScale: Double = 1.0,
)

object RallySessionManager : SensorEventListener {
    private const val PREFS_NAME = "roadbooker_prefs"
    private const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
    private const val KEY_WHEEL_CONTROLS = "wheel_controls_enabled"
    private const val KEY_RECENT_DESTINATIONS = "recent_destinations"
    private const val KEY_ROUTE_PROFILE = "last_route_profile"
    private const val KEY_POS_AUTO_SNAP = "position_auto_snap"
    private const val KEY_ODO_CAL_PCT = "odo_calibration_pct"
    private val json = Json { ignoreUnknownKeys = true }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var prefs: SharedPreferences? = null
    private var mediaButtonController: RallyMediaButtonController? = null
    private var pendingPlayTapJob: Job? = null
    private var repo: RoadbookRepository? = null
    private var engine: RallySimEngine? = null
    private var tickerJob: Job? = null
    private var sensorManager: SensorManager? = null
    private var toneGen: ToneGenerator? = null
    private var lastLiveMs: Long = 0L

    private val _state = MutableStateFlow(RallyUiState())
    val state: StateFlow<RallyUiState> = _state.asStateFlow()

    fun init(context: Context) {
        if (repo != null) return
        val appCtx = context.applicationContext
        val sp = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = sp
        val keepOn = sp.getBoolean(KEY_KEEP_SCREEN_ON, true)
        val wheelOn = sp.getBoolean(KEY_WHEEL_CONTROLS, false)
        val recents = runCatching {
            val raw = sp.getString(KEY_RECENT_DESTINATIONS, null)
            if (raw.isNullOrBlank()) emptyList()
            else json.decodeFromString<List<DestinationCandidate>>(raw)
        }.getOrDefault(emptyList())
        val savedProfile = runCatching {
            val name = sp.getString(KEY_ROUTE_PROFILE, null)
            if (name.isNullOrBlank()) RouteProfile.ENDURO_TRAIL else RouteProfile.valueOf(name)
        }.getOrDefault(RouteProfile.ENDURO_TRAIL)
        val savedAutoSnap = sp.getBoolean(KEY_POS_AUTO_SNAP, true)
        val savedOdoCalPct = sp.getFloat(KEY_ODO_CAL_PCT, 0f).toDouble().coerceIn(-5.0, 5.0)
        SlippyTileCache.init(appCtx)
        repo = RoadbookRepository(appCtx)
        sensorManager = appCtx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        toneGen = runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 60) }.getOrNull()
        mediaButtonController = RallyMediaButtonController(
            context = appCtx,
            onNext = { scope.launch { onWheelNext() } },
            onPrev = { scope.launch { onWheelPrev() } },
            onPlayPause = { scope.launch { onWheelPlayPause() } },
            onFastForward = { scope.launch { onWheelFastStep(0.10) } },
            onRewind = { scope.launch { onWheelFastStep(-0.10) } },
        )

        val list = repo!!.listRoadbooks()
        _state.value = _state.value.copy(
            library = list,
            keepScreenOn = keepOn,
            wheelControlsEnabled = wheelOn,
            recentDestinations = recents,
            lastRouteProfile = savedProfile,
            positionAutoSnap = savedAutoSnap,
            odoCalibrationPct = savedOdoCalPct,
        )
        if (wheelOn) {
            mediaButtonController?.enable()
            pushWheelMetadata()
        }
        if (list.isNotEmpty() && _state.value.bundle == null) {
            scope.launch { selectRoadbook(list.first().id, 1) }
        }
        registerCompassSensor()
    }

    private fun registerCompassSensor() {
        val sm = sensorManager ?: return
        val rot = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: return
        sm.registerListener(this, rot, SensorManager.SENSOR_DELAY_UI)
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_ROTATION_VECTOR) return
        val eng = engine ?: return
        if (eng.mode != DriveMode.LIVE_GPS) return
        val rotMatrix = FloatArray(9)
        SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
        val orientation = FloatArray(3)
        SensorManager.getOrientation(rotMatrix, orientation)
        val azimuthDeg = Math.toDegrees(orientation[0].toDouble())
        eng.onCompassHeading(azimuthDeg)
        pushSnapshot()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    fun importGpx(displayName: String, xmlBytes: ByteArray, useOsm: Boolean = true) {
        val r = repo ?: return
        scope.launch {
            _state.value = _state.value.copy(
                loading = true,
                loadingMessage = "Parsing GPX & enriching with Overpass OSM…",
                error = null,
            )
            runCatching { r.importGpx(displayName, xmlBytes, useOsm) }
                .onSuccess { (id, bundle) ->
                    attachBundle(id, bundle)
                    _state.value = _state.value.copy(library = r.listRoadbooks(), loading = false)
                }
                .onFailure { exc ->
                    _state.value = _state.value.copy(loading = false, error = exc.message ?: "Import failed")
                }
        }
    }

    fun updateKnownGps(lat: Double, lon: Double) {
        _state.value = _state.value.copy(lastGpsLat = lat, lastGpsLon = lon)
    }

    fun currentOrigin(): Pair<Double, Double>? {
        val st = _state.value
        val la = st.lastGpsLat
        val lo = st.lastGpsLon
        if (la != null && lo != null) return la to lo
        val snap = st.snapshot
        return if (snap != null) snap.lat to snap.lon else null
    }

    suspend fun searchDestinations(
        query: String,
        nearLat: Double? = null,
        nearLon: Double? = null,
    ): List<DestinationCandidate> = withContext(Dispatchers.IO) {
        RoutePlannerClient.searchDestinations(query, nearLat, nearLon)
    }

    private fun saveRecentDestination(dest: DestinationCandidate) {
        val updated = (listOf(dest.copy(distanceKm = null)) +
            _state.value.recentDestinations.filterNot {
                it.shortName.equals(dest.shortName, ignoreCase = true) &&
                    kotlin.math.abs(it.lat - dest.lat) < 0.001 &&
                    kotlin.math.abs(it.lon - dest.lon) < 0.001
            }).take(5)
        prefs?.edit()?.putString(KEY_RECENT_DESTINATIONS, json.encodeToString(updated))?.apply()
        _state.value = _state.value.copy(recentDestinations = updated)
    }

    fun setLastRouteProfile(profile: RouteProfile) {
        prefs?.edit()?.putString(KEY_ROUTE_PROFILE, profile.name)?.apply()
        _state.value = _state.value.copy(lastRouteProfile = profile)
    }

    fun planAndLoadRoute(
        originLat: Double,
        originLon: Double,
        dest: DestinationCandidate,
        profile: RouteProfile = _state.value.lastRouteProfile,
        switchToLiveGps: Boolean = true,
        viaWaypoints: List<Pair<Double, Double>> = emptyList(),
    ) {
        val r = repo ?: return
        setLastRouteProfile(profile)
        scope.launch {
            _state.value = _state.value.copy(
                loading = true,
                loadingMessage = "Routing (${profile.label}) to ${dest.shortName}…",
                error = null,
            )
            runCatching {
                val route = withContext(Dispatchers.IO) {
                    RoutePlannerClient.planRoute(originLat, originLon, dest, profile, viaWaypoints)
                }
                val gpxBytes = RoutePlanner.toGpxXml(route)
                _state.value = _state.value.copy(
                    loadingMessage = "Building FIM roadbook & OSM junctions…"
                )
                val useOsm = profile != RouteProfile.DIRECT_CAP
                r.importGpx("Route to ${dest.shortName}.gpx", gpxBytes, useOsm = useOsm)
            }
                .onSuccess { (id, bundle) ->
                    saveRecentDestination(dest)
                    attachBundle(id, bundle)
                    if (switchToLiveGps) {
                        setMode(DriveMode.LIVE_GPS)
                    }
                    _state.value = _state.value.copy(library = r.listRoadbooks(), loading = false)
                }
                .onFailure { exc ->
                    _state.value = _state.value.copy(
                        loading = false,
                        error = exc.message ?: "Auto-routing failed",
                    )
                }
        }
    }

    fun importNavigationTarget(
        rawInput: String,
        originLat: Double,
        originLon: Double,
        profile: RouteProfile = _state.value.lastRouteProfile,
        switchToLiveGps: Boolean = true,
    ) {
        val r = repo ?: return
        setLastRouteProfile(profile)
        scope.launch {
            _state.value = _state.value.copy(
                loading = true,
                loadingMessage = "Resolving shared destination…",
                error = null,
            )
            runCatching {
                val resolved = withContext(Dispatchers.IO) {
                    RoutePlannerClient.resolveNavigationTarget(rawInput, originLat, originLon)
                }
                _state.value = _state.value.copy(
                    loadingMessage = "Routing (${profile.label}) to ${resolved.destination.shortName}…"
                )
                val route = withContext(Dispatchers.IO) {
                    RoutePlannerClient.planRoute(
                        originLat,
                        originLon,
                        resolved.destination,
                        profile,
                        resolved.waypoints,
                    )
                }
                val gpxBytes = RoutePlanner.toGpxXml(route)
                _state.value = _state.value.copy(
                    loadingMessage = "Building FIM roadbook & OSM junctions…"
                )
                val useOsm = profile != RouteProfile.DIRECT_CAP
                val imported = r.importGpx("Route to ${resolved.destination.shortName}.gpx", gpxBytes, useOsm = useOsm)
                resolved.destination to imported
            }
                .onSuccess { (dest, imported) ->
                    val (id, bundle) = imported
                    saveRecentDestination(dest)
                    attachBundle(id, bundle)
                    if (switchToLiveGps) {
                        setMode(DriveMode.LIVE_GPS)
                    }
                    _state.value = _state.value.copy(library = r.listRoadbooks(), loading = false)
                }
                .onFailure { exc ->
                    _state.value = _state.value.copy(
                        loading = false,
                        error = exc.message ?: "Could not import shared destination",
                    )
                }
        }
    }

    fun selectRoadbook(id: String, stageIndex: Int, forceRefreshOsm: Boolean = false) {
        val r = repo ?: return
        scope.launch {
            _state.value = _state.value.copy(loading = true, error = null)
            runCatching { r.loadStage(id, stageIndex, forceRefreshOsm = forceRefreshOsm, useOsm = true) }
                .onSuccess { bundle ->
                    attachBundle(id, bundle)
                    _state.value = _state.value.copy(library = r.listRoadbooks(), loading = false)
                }
                .onFailure { exc ->
                    _state.value = _state.value.copy(loading = false, error = exc.message ?: "Load failed")
                }
        }
    }

    private fun attachBundle(id: String, bundle: RoadbookBundle) {
        val prevMode = engine?.mode ?: DriveMode.REPLAY
        val eng = RallySimEngine(bundle).also {
            it.setMode(prevMode)
            it.timeScale = _state.value.timeScale
            it.positionAutoSnap = _state.value.positionAutoSnap
            it.driftPct = _state.value.odoCalibrationPct
        }
        engine = eng
        _state.value = _state.value.copy(activeId = id, bundle = bundle, snapshot = eng.snapshot())
        pushWheelMetadata()
        ensureTicker()
    }

    private fun ensureTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            var lastMs = System.currentTimeMillis()
            while (isActive) {
                delay(120L)
                val now = System.currentTimeMillis()
                val dt = (now - lastMs) / 1000.0
                lastMs = now
                val eng = engine ?: continue
                if (eng.running && eng.mode != DriveMode.LIVE_GPS) {
                    val snap = eng.tick(dt)
                    playAudioCues(eng.drainAudioCues())
                    _state.value = _state.value.copy(snapshot = snap)
                }
            }
        }
    }

    private fun playAudioCues(cues: List<AudioCue>) {
        val tg = toneGen ?: return
        for (cue in cues) {
            when (cue) {
                AudioCue.WP_OPEN -> tg.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
                AudioCue.WP_VALIDATED -> tg.startTone(ToneGenerator.TONE_PROP_ACK, 200)
                AudioCue.OVERSPEED -> tg.startTone(ToneGenerator.TONE_SUP_ERROR, 180)
                AudioCue.OFF_TRACK -> tg.startTone(ToneGenerator.TONE_PROP_NACK, 220)
            }
        }
    }

    fun onLiveLocation(
        lat: Double,
        lon: Double,
        speedMps: Float,
        bearingDeg: Float,
        altitudeM: Double?,
        hasBearing: Boolean,
        accuracyM: Float? = null,
        hasSpeed: Boolean = true,
        fixTimeMs: Long = System.currentTimeMillis(),
    ) {
        _state.value = _state.value.copy(lastGpsLat = lat, lastGpsLon = lon)
        val eng = engine ?: return
        if (eng.mode != DriveMode.LIVE_GPS) return
        val dt = if (lastLiveMs == 0L) 1.0 else ((fixTimeMs - lastLiveMs) / 1000.0).coerceIn(0.1, 5.0)
        lastLiveMs = fixTimeMs
        val snap = eng.onLiveLocation(lat, lon, speedMps, bearingDeg, altitudeM, hasBearing, dt, accuracyM, hasSpeed)
        playAudioCues(eng.drainAudioCues())
        _state.value = _state.value.copy(snapshot = snap)
    }

    fun togglePlayPause() {
        val eng = engine ?: return
        if (eng.running) eng.pause() else eng.play()
        pushSnapshot()
    }

    fun resetStage() {
        engine?.reset()
        pushSnapshot()
    }

    fun setMode(mode: DriveMode) {
        engine?.setMode(mode)
        lastLiveMs = 0L
        pushSnapshot()
    }

    fun setTimeScale(scale: Double) {
        engine?.timeScale = scale
        _state.value = _state.value.copy(timeScale = scale)
    }

    fun setTargetSpeed(kph: Double) {
        engine?.targetSpeedKph = kph
    }

    fun seekKm(km: Double) {
        engine?.seekKm(km)
        pushSnapshot()
    }

    fun adjustOdo(deltaKm: Double) {
        engine?.adjustOdo(deltaKm)
        pushSnapshot()
    }

    /**
     * Context-aware SNAP:
     * - Map mode (`showMap == true`): project live GPS onto the GPX track, sync ODO & tulip, re-center map.
     * - FIM mode (`showMap == false`): snap ICO ODO & progress to the target roadbook tulip (nearest if AUTO, selected if MAN).
     */
    fun snapOdo(): SnapResult? {
        val eng = engine ?: return null
        val res = if (_state.value.showMap) {
            val r = eng.snapToGpsPosition()
            _state.value = _state.value.copy(mapRecenterTick = _state.value.mapRecenterTick + 1L)
            r
        } else {
            eng.snapOdoFim()
        }
        toneGen?.startTone(ToneGenerator.TONE_PROP_ACK, 150)
        pushSnapshot()
        pushWheelMetadata()
        return res
    }

    fun setPositionAutoSnap(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_POS_AUTO_SNAP, enabled)?.apply()
        engine?.positionAutoSnap = enabled
        _state.value = _state.value.copy(positionAutoSnap = enabled)
    }

    fun setOdoCalibrationPct(pct: Double) {
        val clamped = kotlin.math.round(pct.coerceIn(-5.0, 5.0) * 10.0) / 10.0
        prefs?.edit()?.putFloat(KEY_ODO_CAL_PCT, clamped.toFloat())?.apply()
        engine?.driftPct = clamped
        _state.value = _state.value.copy(odoCalibrationPct = clamped)
    }

    fun resetPartial() {
        engine?.resetPartial()
        pushSnapshot()
    }

    fun scrollTulip(delta: Int) {
        engine?.scrollTulip(delta)
        pushSnapshot()
    }

    fun toggleAutoScroll() {
        val eng = engine ?: return
        eng.autoScroll = !eng.autoScroll
        pushSnapshot()
    }

    fun toggleMap() {
        _state.value = _state.value.copy(showMap = !_state.value.showMap)
    }

    fun toggleNightMode() {
        _state.value = _state.value.copy(nightMode = !_state.value.nightMode)
    }

    fun setKeepScreenOn(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_KEEP_SCREEN_ON, enabled)?.apply()
        _state.value = _state.value.copy(keepScreenOn = enabled)
    }

    fun setWheelControlsEnabled(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_WHEEL_CONTROLS, enabled)?.apply()
        _state.value = _state.value.copy(wheelControlsEnabled = enabled)
        if (enabled) {
            mediaButtonController?.enable()
            pushWheelMetadata()
            toneGen?.startTone(ToneGenerator.TONE_PROP_BEEP, 110)
        } else {
            pendingPlayTapJob?.cancel()
            pendingPlayTapJob = null
            mediaButtonController?.disable()
        }
    }

    fun toggleWheelControls() {
        setWheelControlsEnabled(!_state.value.wheelControlsEnabled)
    }

    fun toggleWheelControlMode() {
        val next = if (_state.value.wheelControlMode == WheelControlMode.NOTES) {
            WheelControlMode.ODO
        } else {
            WheelControlMode.NOTES
        }
        _state.value = _state.value.copy(
            wheelControlMode = next,
            lastHardwareKeyLabel = "WHEEL → Mode ${next.label}",
        )
        toneGen?.startTone(
            if (next == WheelControlMode.NOTES) ToneGenerator.TONE_PROP_BEEP else ToneGenerator.TONE_PROP_BEEP2,
            120,
        )
        pushWheelMetadata()
    }

    fun reclaimWheelControlsIfEnabled() {
        if (_state.value.wheelControlsEnabled) {
            mediaButtonController?.enable()
            pushWheelMetadata()
        }
    }

    private fun onWheelNext() {
        if (_state.value.wheelControlMode == WheelControlMode.NOTES) {
            scrollTulip(1)
            _state.value = _state.value.copy(lastHardwareKeyLabel = "WHEEL NEXT → Roll DOWN")
        } else {
            adjustOdo(0.01)
            _state.value = _state.value.copy(lastHardwareKeyLabel = "WHEEL NEXT → ODO +0,01")
        }
    }

    private fun onWheelPrev() {
        if (_state.value.wheelControlMode == WheelControlMode.NOTES) {
            scrollTulip(-1)
            _state.value = _state.value.copy(lastHardwareKeyLabel = "WHEEL PREV → Roll UP")
        } else {
            adjustOdo(-0.01)
            _state.value = _state.value.copy(lastHardwareKeyLabel = "WHEEL PREV → ODO -0,01")
        }
    }

    private fun onWheelFastStep(deltaKm: Double) {
        adjustOdo(deltaKm)
        val lbl = if (deltaKm > 0) "+0,10" else "-0,10"
        _state.value = _state.value.copy(lastHardwareKeyLabel = "WHEEL HOLD → ODO $lbl")
    }

    private fun onWheelPlayPause() {
        val pending = pendingPlayTapJob
        if (pending != null && pending.isActive) {
            pending.cancel()
            pendingPlayTapJob = null
            snapOdo()
            toneGen?.startTone(ToneGenerator.TONE_PROP_ACK, 180)
            _state.value = _state.value.copy(lastHardwareKeyLabel = "WHEEL 2× PLAY → SNAP ODO")
            pushWheelMetadata()
        } else {
            pendingPlayTapJob = scope.launch {
                delay(420L)
                pendingPlayTapJob = null
                toggleWheelControlMode()
            }
        }
    }

    private fun pushWheelMetadata() {
        val st = _state.value
        if (!st.wheelControlsEnabled) return
        val snap = st.snapshot
        val tulip = snap?.let { st.bundle?.tulips?.getOrNull(it.activeTulipIdx) }
        val title = if (snap != null) {
            val marg = tulip?.marginal?.let { "#$it · " }.orEmpty()
            "${marg}${ch.pedretti.roadbooker.core.formatEuropeanKm(snap.odoKm)} km · %03d°".format(snap.capDeg)
        } else {
            "Roadbooker FIM"
        }
        val subtitle = if (snap != null) {
            "WHEEL: ${st.wheelControlMode.label} · PART ${ch.pedretti.roadbooker.core.formatEuropeanKm(snap.partialKm)}"
        } else {
            "WHEEL: ${st.wheelControlMode.label}"
        }
        mediaButtonController?.updateMetadata(title, subtitle)
    }

    fun clearError() {
        _state.value = _state.value.copy(error = null)
    }

    fun reportError(message: String) {
        _state.value = _state.value.copy(loading = false, error = message)
    }

    fun isHandledHardwareKey(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP,
        KeyEvent.KEYCODE_DPAD_UP,
        KeyEvent.KEYCODE_F1,
        KeyEvent.KEYCODE_W,
        KeyEvent.KEYCODE_PAGE_UP,
        KeyEvent.KEYCODE_BUTTON_Y,
        KeyEvent.KEYCODE_VOLUME_DOWN,
        KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_F2,
        KeyEvent.KEYCODE_S,
        KeyEvent.KEYCODE_PAGE_DOWN,
        KeyEvent.KEYCODE_BUTTON_A,
        KeyEvent.KEYCODE_DPAD_LEFT,
        KeyEvent.KEYCODE_MEDIA_PREVIOUS,
        KeyEvent.KEYCODE_F3,
        KeyEvent.KEYCODE_A,
        KeyEvent.KEYCODE_MINUS,
        KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_MEDIA_NEXT,
        KeyEvent.KEYCODE_F4,
        KeyEvent.KEYCODE_D,
        KeyEvent.KEYCODE_PLUS,
        KeyEvent.KEYCODE_EQUALS,
        KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_DPAD_CENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        KeyEvent.KEYCODE_F5,
        KeyEvent.KEYCODE_C,
        KeyEvent.KEYCODE_R,
        KeyEvent.KEYCODE_M,
        KeyEvent.KEYCODE_F6,
        KeyEvent.KEYCODE_SPACE,
        KeyEvent.KEYCODE_F7 -> true
        else -> false
    }

    /** Routes Bluetooth handlebar buttons (Vol/DPAD/Media/HID/Gamepad keys). Returns true if consumed. */
    fun handleHardwareKey(
        keyCode: Int,
        repeatCount: Int = 0,
        isLongPress: Boolean = false,
    ): Boolean {
        val keyName = KeyEvent.keyCodeToString(keyCode)
        val actionLabel: String? = when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_F1,
            KeyEvent.KEYCODE_W,
            KeyEvent.KEYCODE_PAGE_UP,
            KeyEvent.KEYCODE_BUTTON_Y -> {
                scrollTulip(-1)
                "Roll UP (prev tulip)"
            }
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_F2,
            KeyEvent.KEYCODE_S,
            KeyEvent.KEYCODE_PAGE_DOWN,
            KeyEvent.KEYCODE_BUTTON_A -> {
                scrollTulip(1)
                "Roll DOWN (next tulip)"
            }
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_F3,
            KeyEvent.KEYCODE_A,
            KeyEvent.KEYCODE_MINUS -> {
                val step = if (repeatCount >= 5) -0.10 else -0.01
                adjustOdo(step)
                if (repeatCount >= 5) "ODO -0,10" else "ODO -0,01"
            }
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_MEDIA_NEXT,
            KeyEvent.KEYCODE_F4,
            KeyEvent.KEYCODE_D,
            KeyEvent.KEYCODE_PLUS,
            KeyEvent.KEYCODE_EQUALS -> {
                val step = if (repeatCount >= 5) 0.10 else 0.01
                adjustOdo(step)
                if (repeatCount >= 5) "ODO +0,10" else "ODO +0,01"
            }
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_F5,
            KeyEvent.KEYCODE_C -> {
                if (isLongPress || repeatCount == 5) {
                    resetPartial()
                    "RST Partial"
                } else if (repeatCount == 0) {
                    snapOdo()
                    "SNAP ODO"
                } else {
                    "SNAP ODO (held)"
                }
            }
            KeyEvent.KEYCODE_R -> {
                resetPartial()
                "RST Partial"
            }
            KeyEvent.KEYCODE_M,
            KeyEvent.KEYCODE_F6 -> {
                toggleMap()
                "Toggle Map"
            }
            KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_F7 -> {
                toggleAutoScroll()
                "Toggle Auto-scroll"
            }
            else -> null
        }

        if (actionLabel != null) {
            _state.value = _state.value.copy(lastHardwareKeyLabel = "$keyName → $actionLabel")
            return true
        }
        if (keyCode != KeyEvent.KEYCODE_BACK &&
            keyCode != KeyEvent.KEYCODE_HOME &&
            keyCode != KeyEvent.KEYCODE_APP_SWITCH &&
            keyCode != KeyEvent.KEYCODE_POWER
        ) {
            _state.value = _state.value.copy(lastHardwareKeyLabel = "$keyName (unmapped)")
        }
        return false
    }

    private fun pushSnapshot() {
        val eng = engine ?: return
        _state.value = _state.value.copy(snapshot = eng.snapshot())
        pushWheelMetadata()
    }
}
