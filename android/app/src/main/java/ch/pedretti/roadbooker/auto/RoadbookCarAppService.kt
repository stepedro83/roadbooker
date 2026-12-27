package ch.pedretti.roadbooker.auto

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.view.Surface
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Distance
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.Template
import androidx.car.app.navigation.NavigationManager
import androidx.car.app.navigation.NavigationManagerCallback
import androidx.car.app.navigation.model.Destination
import androidx.car.app.navigation.model.Maneuver
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.Step
import androidx.car.app.navigation.model.TravelEstimate
import androidx.car.app.navigation.model.Trip
import androidx.car.app.validation.HostValidator
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import ch.pedretti.roadbooker.BuildConfig
import ch.pedretti.roadbooker.R
import ch.pedretti.roadbooker.canvas.SlippyTileCache
import ch.pedretti.roadbooker.canvas.TulipCanvasRenderer
import ch.pedretti.roadbooker.core.DestinationCandidate
import ch.pedretti.roadbooker.core.DigitalTulip
import ch.pedretti.roadbooker.core.DriveMode
import ch.pedretti.roadbooker.core.RallySnapshot
import ch.pedretti.roadbooker.core.RoadbookBundle
import ch.pedretti.roadbooker.core.RouteProfile
import ch.pedretti.roadbooker.core.formatEuropeanKm
import ch.pedretti.roadbooker.service.RallyLocationService
import ch.pedretti.roadbooker.service.RallySessionManager
import ch.pedretti.roadbooker.service.RallyUiState
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.ZonedDateTime
import kotlin.math.max
import kotlin.math.roundToLong

class RoadbookCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator =
        if (BuildConfig.DEBUG) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(applicationContext)
                .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
                .build()
        }

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen {
            RallySessionManager.init(carContext)
            val screen = RoadbookCarScreen(carContext)
            handleCarNavigateIntent(intent)
            return screen
        }

        override fun onNewIntent(intent: Intent) {
            super.onNewIntent(intent)
            handleCarNavigateIntent(intent)
        }

        private fun handleCarNavigateIntent(intent: Intent?) {
            val action = intent?.action ?: return
            if (action != CarContext.ACTION_NAVIGATE && action != Intent.ACTION_VIEW) return
            val rawInput = intent.dataString?.takeIf { it.isNotBlank() } ?: return

            val fineOk = ContextCompat.checkSelfPermission(
                carContext, Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            val coarseOk = ContextCompat.checkSelfPermission(
                carContext, Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            if (fineOk || coarseOk) {
                val svc = Intent(carContext, RallyLocationService::class.java)
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        carContext.startForegroundService(svc)
                    } else {
                        carContext.startService(svc)
                    }
                }
            }

            val sm = carContext.getCarService(ScreenManager::class.java)
            if (sm.stackSize > 1) {
                sm.popToRoot()
            }

            val fallback = RallySessionManager.currentOrigin()
            val launch = { lat: Double, lon: Double ->
                RallySessionManager.importNavigationTarget(
                    rawInput = rawInput,
                    originLat = lat,
                    originLon = lon,
                    profile = RallySessionManager.state.value.lastRouteProfile,
                    switchToLiveGps = true,
                )
                CarToast.makeText(
                    carContext,
                    carContext.getString(R.string.car_import_nav_toast),
                    CarToast.LENGTH_SHORT,
                ).show()
            }

            val fused = runCatching { LocationServices.getFusedLocationProviderClient(carContext) }.getOrNull()
            if (fused != null && (fineOk || coarseOk)) {
                runCatching {
                    fused.lastLocation
                        .addOnSuccessListener { loc ->
                            if (loc != null) {
                                RallySessionManager.updateKnownGps(loc.latitude, loc.longitude)
                                launch(loc.latitude, loc.longitude)
                            } else if (fallback != null) {
                                launch(fallback.first, fallback.second)
                            } else {
                                CarToast.makeText(
                                    carContext,
                                    carContext.getString(R.string.car_waiting_gps),
                                    CarToast.LENGTH_LONG,
                                ).show()
                            }
                        }
                        .addOnFailureListener {
                            if (fallback != null) {
                                launch(fallback.first, fallback.second)
                            } else {
                                CarToast.makeText(
                                    carContext,
                                    carContext.getString(R.string.car_waiting_gps),
                                    CarToast.LENGTH_LONG,
                                ).show()
                            }
                        }
                }.onFailure {
                    if (fallback != null) launch(fallback.first, fallback.second)
                }
            } else if (fallback != null) {
                launch(fallback.first, fallback.second)
            } else {
                CarToast.makeText(
                    carContext,
                    carContext.getString(R.string.car_waiting_gps),
                    CarToast.LENGTH_LONG,
                ).show()
            }
        }
    }
}

/**
 * Pure helper mapping the active FIM roadbook tulip to an Android Auto [Trip]
 * so windshield HUDs and digital instrument clusters show live turn-by-turn
 * maneuvers and remaining distance instead of "no navigation active".
 */
object CarHudTripBuilder {
    fun maneuverTypeFor(tulip: DigitalTulip): Int {
        val taken = tulip.tulipBranches.firstOrNull { it.isTaken }
        if (taken != null) {
            val a = taken.angleDeg
            return when {
                a in -25.0..25.0 -> Maneuver.TYPE_STRAIGHT
                a > 25.0 && a <= 65.0 -> Maneuver.TYPE_TURN_SLIGHT_RIGHT
                a > 65.0 && a <= 125.0 -> Maneuver.TYPE_TURN_NORMAL_RIGHT
                a > 125.0 && a < 165.0 -> Maneuver.TYPE_TURN_SHARP_RIGHT
                a < -25.0 && a >= -65.0 -> Maneuver.TYPE_TURN_SLIGHT_LEFT
                a < -65.0 && a >= -125.0 -> Maneuver.TYPE_TURN_NORMAL_LEFT
                a < -125.0 && a > -165.0 -> Maneuver.TYPE_TURN_SHARP_LEFT
                a >= 165.0 -> Maneuver.TYPE_U_TURN_RIGHT
                else -> Maneuver.TYPE_U_TURN_LEFT
            }
        }
        return when (tulip.symbolKey) {
            "DSS" -> Maneuver.TYPE_DEPART
            "ASS" -> Maneuver.TYPE_DESTINATION
            "TURN_SLIGHT_LEFT" -> Maneuver.TYPE_TURN_SLIGHT_LEFT
            "TURN_SLIGHT_RIGHT" -> Maneuver.TYPE_TURN_SLIGHT_RIGHT
            "TURN_LEFT" -> Maneuver.TYPE_TURN_NORMAL_LEFT
            "TURN_RIGHT" -> Maneuver.TYPE_TURN_NORMAL_RIGHT
            "HAIRPIN_LEFT" -> Maneuver.TYPE_U_TURN_LEFT
            "HAIRPIN_RIGHT" -> Maneuver.TYPE_U_TURN_RIGHT
            else -> Maneuver.TYPE_STRAIGHT
        }
    }

    private fun distanceFromKm(km: Double): Distance {
        val safeKm = km.coerceAtLeast(0.0)
        return if (safeKm < 1.0) {
            Distance.create((safeKm * 1000.0).coerceAtLeast(0.0), Distance.UNIT_METERS)
        } else {
            Distance.create(safeKm, Distance.UNIT_KILOMETERS_P1)
        }
    }

    fun buildTrip(
        bundle: RoadbookBundle,
        snapshot: RallySnapshot,
        maneuverIcon: CarIcon = CarIcon.APP_ICON,
    ): Trip? {
        if (bundle.tulips.isEmpty()) return null
        val activeIdx = snapshot.activeTulipIdx.coerceIn(0, bundle.tulips.lastIndex)
        val nextTulip = bundle.tulips[activeIdx]
        val stepRemKm = max(0.0, nextTulip.cumKm - snapshot.trueKm)
        val stageRemKm = max(0.0, bundle.stage.distanceKm - snapshot.trueKm)

        val avgSpeedMps = if (snapshot.speedKph >= 8.0) {
            snapshot.speedKph / 3.6
        } else {
            50.0 / 3.6
        }
        val stepEtaSec = ((stepRemKm * 1000.0) / avgSpeedMps).roundToLong().coerceAtLeast(0L)
        val stageEtaSec = ((stageRemKm * 1000.0) / avgSpeedMps).roundToLong().coerceAtLeast(0L)
        val now = ZonedDateTime.now()

        val maneuver = Maneuver.Builder(maneuverTypeFor(nextTulip))
            .setIcon(maneuverIcon)
            .build()

        val notesPart = nextTulip.annotations.take(2)
            .joinToString(" · ") { it.replace("_", " ") }
            .takeIf { it.isNotBlank() }
        val cue = buildString {
            append("#").append(nextTulip.marginal).append(" · ")
            append("CAP %03d°".format(snapshot.capDeg))
            if (notesPart != null) append(" · ").append(notesPart)
        }
        val roadLabel = nextTulip.osmName?.ifBlank { null }
            ?: "ODO ${formatEuropeanKm(snapshot.odoKm)} km"

        val step = Step.Builder(cue)
            .setManeuver(maneuver)
            .setRoad(roadLabel)
            .build()

        val stepEstimate = TravelEstimate.Builder(
            distanceFromKm(stepRemKm),
            now.plusSeconds(stepEtaSec),
        )
            .setRemainingTimeSeconds(stepEtaSec)
            .build()

        val destination = Destination.Builder()
            .setName(bundle.stage.name)
            .setAddress("ODO ${formatEuropeanKm(snapshot.odoKm)} / ${bundle.stage.distanceDisplay} km")
            .build()

        val destEstimate = TravelEstimate.Builder(
            distanceFromKm(stageRemKm),
            now.plusSeconds(stageEtaSec),
        )
            .setRemainingTimeSeconds(stageEtaSec)
            .build()

        return Trip.Builder()
            .addDestination(destination, destEstimate)
            .addStep(step, stepEstimate)
            .setCurrentRoad(roadLabel)
            .setLoading(false)
            .build()
    }
}

class RoadbookCarScreen(carContext: CarContext) : Screen(carContext), SurfaceCallback, DefaultLifecycleObserver {
    private var surface: Surface? = null
    private var surfaceW: Int = 0
    private var surfaceH: Int = 0
    private var visibleArea: Rect? = null
    private var stateJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val navigationManager: NavigationManager =
        carContext.getCarService(NavigationManager::class.java)
    private var navStarted: Boolean = false
    private var lastHudTulipIdx: Int = -1
    private var lastHudUpdateMs: Long = 0L

    init {
        lifecycle.addObserver(this)
    }

    private fun carIcon(resId: Int): CarIcon =
        CarIcon.Builder(IconCompat.createWithResource(carContext, resId)).build()

    override fun onCreate(owner: LifecycleOwner) {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
        navigationManager.setNavigationManagerCallback(
            object : NavigationManagerCallback {
                override fun onStopNavigation() {
                    navStarted = false
                }
            }
        )
    }

    override fun onStart(owner: LifecycleOwner) {
        // Android Auto always runs live GPS — no SIM mode on head unit.
        RallySessionManager.setMode(DriveMode.LIVE_GPS)
        startLocationServiceIfPermitted()
        RallySessionManager.reclaimWheelControlsIfEnabled()
        stateJob = scope.launch {
            combine(RallySessionManager.state, SlippyTileCache.tileVersion) { uiState, _ ->
                uiState
            }.collect { uiState ->
                drawToSurface(uiState)
                pushHudTripIfNeeded(uiState)
            }
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        stateJob?.cancel()
        stateJob = null
    }

    override fun onDestroy(owner: LifecycleOwner) {
        stateJob?.cancel()
        stateJob = null
        scope.cancel()
        if (navStarted) {
            runCatching { navigationManager.navigationEnded() }
            navStarted = false
        }
        runCatching { navigationManager.clearNavigationManagerCallback() }
        runCatching { carContext.getCarService(AppManager::class.java).setSurfaceCallback(null) }
    }

    private fun startLocationServiceIfPermitted() {
        val fineOk = ContextCompat.checkSelfPermission(
            carContext, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarseOk = ContextCompat.checkSelfPermission(
            carContext, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (fineOk || coarseOk) {
            val svc = Intent(carContext, RallyLocationService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    carContext.startForegroundService(svc)
                } else {
                    carContext.startService(svc)
                }
            }
        }
    }

    private fun pushHudTripIfNeeded(uiState: RallyUiState) {
        val bundle = uiState.bundle
        val snap = uiState.snapshot
        if (bundle == null || snap == null || bundle.tulips.isEmpty()) {
            if (navStarted) {
                runCatching { navigationManager.navigationEnded() }
                navStarted = false
                lastHudTulipIdx = -1
            }
            return
        }
        val nowMs = System.currentTimeMillis()
        if (navStarted && snap.activeTulipIdx == lastHudTulipIdx && nowMs - lastHudUpdateMs < 1000L) {
            return
        }
        if (!navStarted) {
            runCatching { navigationManager.navigationStarted() }
                .onSuccess { navStarted = true }
        }
        if (!navStarted) return

        val trip = runCatching {
            CarHudTripBuilder.buildTrip(bundle, snap, carIcon(R.drawable.ic_car_arrow_up))
        }.getOrNull() ?: return

        runCatching { navigationManager.updateTrip(trip) }.onSuccess {
            lastHudTulipIdx = snap.activeTulipIdx
            lastHudUpdateMs = nowMs
        }
    }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        surface = surfaceContainer.surface
        surfaceW = surfaceContainer.width
        surfaceH = surfaceContainer.height
        drawToSurface(RallySessionManager.state.value)
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        surface = null
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        this.visibleArea = Rect(visibleArea)
        drawToSurface(RallySessionManager.state.value)
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        if (visibleArea == null) {
            visibleArea = Rect(stableArea)
            drawToSurface(RallySessionManager.state.value)
        }
    }

    private fun drawToSurface(uiState: RallyUiState) {
        val s = surface ?: return
        if (!s.isValid || surfaceW <= 0 || surfaceH <= 0) return
        val canvas = runCatching { s.lockCanvas(null) }.getOrNull() ?: return
        try {
            TulipCanvasRenderer.drawCockpitSurface(
                canvas = canvas,
                width = surfaceW,
                height = surfaceH,
                bundle = uiState.bundle,
                snapshot = uiState.snapshot,
                showMap = uiState.showMap,
                nightMode = uiState.nightMode,
                visibleArea = visibleArea,
                wheelModeBadge = if (uiState.wheelControlsEnabled) {
                    "WHEEL: ${uiState.wheelControlMode.label}"
                } else {
                    null
                },
                emptyPrompt = carContext.getString(R.string.car_empty_prompt),
            )
        } finally {
            runCatching { s.unlockCanvasAndPost(canvas) }
        }
    }

    override fun onGetTemplate(): Template {
        val primaryStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setIcon(carIcon(R.drawable.ic_car_arrow_up))
                    .setOnClickListener { RallySessionManager.scrollTulip(-1) }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(carIcon(R.drawable.ic_car_arrow_down))
                    .setOnClickListener { RallySessionManager.scrollTulip(1) }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(carIcon(R.drawable.ic_car_map))
                    .setTitle(carContext.getString(R.string.btn_map))
                    .setOnClickListener { RallySessionManager.toggleMap() }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(carIcon(R.drawable.ic_car_menu))
                    .setTitle(carContext.getString(R.string.btn_menu))
                    .setOnClickListener { screenManager.push(CarMenuScreen(carContext)) }
                    .build()
            )
            .build()

        // IMPORTANT: ACTIONS_CONSTRAINTS_MAP requires icon-only actions (mMaxCustomTitles = 0).
        val icoStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setIcon(carIcon(R.drawable.ic_car_odo_minus))
                    .setOnClickListener { RallySessionManager.adjustOdo(-0.01) }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(carIcon(R.drawable.ic_car_odo_plus))
                    .setOnClickListener { RallySessionManager.adjustOdo(0.01) }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(carIcon(R.drawable.ic_car_snap))
                    .setOnClickListener {
                        val res = RallySessionManager.snapOdo()
                        if (res != null) {
                            val msg = if (res.mode == "MAP") {
                                carContext.getString(
                                    R.string.car_snap_map_toast,
                                    res.tulipMarginal,
                                    formatEuropeanKm(res.snappedKm),
                                )
                            } else {
                                carContext.getString(
                                    R.string.car_snap_fim_toast,
                                    res.tulipMarginal,
                                    formatEuropeanKm(res.snappedKm),
                                )
                            }
                            CarToast.makeText(carContext, msg, CarToast.LENGTH_SHORT).show()
                        }
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(carIcon(R.drawable.ic_car_reset))
                    .setOnClickListener { RallySessionManager.resetPartial() }
                    .build()
            )
            .build()

        return NavigationTemplate.Builder()
            .setActionStrip(primaryStrip)
            .setMapActionStrip(icoStrip)
            .build()
    }
}

class CarMenuScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val ui = RallySessionManager.state.value
        val listBuilder = ItemList.Builder()

        listBuilder.addItem(
            Row.Builder()
                .setTitle(carContext.getString(R.string.car_route_title))
                .addText(carContext.getString(R.string.car_route_subtitle))
                .setBrowsable(true)
                .setOnClickListener {
                    screenManager.push(CarRouteSearchScreen(carContext))
                }
                .build()
        )
        listBuilder.addItem(
            Row.Builder()
                .setTitle(
                    if (ui.wheelControlsEnabled) {
                        carContext.getString(R.string.car_wheel_on, ui.wheelControlMode.label)
                    } else {
                        carContext.getString(R.string.car_wheel_off)
                    }
                )
                .addText(carContext.getString(R.string.car_wheel_subtitle))
                .setOnClickListener {
                    RallySessionManager.toggleWheelControls()
                    val nowOn = RallySessionManager.state.value.wheelControlsEnabled
                    CarToast.makeText(
                        carContext,
                        carContext.getString(
                            if (nowOn) R.string.car_wheel_toast_on else R.string.car_wheel_toast_off
                        ),
                        CarToast.LENGTH_SHORT,
                    ).show()
                    screenManager.pop()
                }
                .build()
        )
        listBuilder.addItem(
            Row.Builder()
                .setTitle(
                    carContext.getString(
                        if (ui.nightMode) R.string.car_theme_day else R.string.car_theme_night
                    )
                )
                .setOnClickListener {
                    RallySessionManager.toggleNightMode()
                    screenManager.pop()
                }
                .build()
        )

        val activeId = ui.activeId
        val stages = ui.bundle?.availableStages.orEmpty()
        if (activeId != null) {
            for (s in stages.take(3)) {
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle("${s.name} (${formatEuropeanKm(s.distanceKm)} km)")
                        .setOnClickListener {
                            RallySessionManager.selectRoadbook(activeId, s.index)
                            screenManager.pop()
                        }
                        .build()
                )
            }
        }

        return ListTemplate.Builder()
            .setTitle(carContext.getString(R.string.app_name))
            .setHeaderAction(Action.BACK)
            .setSingleList(listBuilder.build())
            .build()
    }
}

class CarRouteSearchScreen(carContext: CarContext) : Screen(carContext), DefaultLifecycleObserver {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var results: List<DestinationCandidate> = RallySessionManager.state.value.recentDestinations
    private var isLoading: Boolean = false
    private var statusHint: String = carContext.getString(R.string.car_search_empty)

    init {
        lifecycle.addObserver(this)
    }

    override fun onDestroy(owner: LifecycleOwner) {
        scope.cancel()
    }

    private fun startRoute(dest: DestinationCandidate) {
        val fallback = RallySessionManager.currentOrigin()
        val fused = runCatching { LocationServices.getFusedLocationProviderClient(carContext) }.getOrNull()
        val launchWith = { lat: Double, lon: Double ->
            RallySessionManager.planAndLoadRoute(
                originLat = lat,
                originLon = lon,
                dest = dest,
                profile = RallySessionManager.state.value.lastRouteProfile,
                switchToLiveGps = true,
            )
            CarToast.makeText(
                carContext,
                carContext.getString(R.string.car_routing_toast, dest.shortName),
                CarToast.LENGTH_SHORT,
            ).show()
            screenManager.popToRoot()
        }
        if (fused != null) {
            runCatching {
                fused.lastLocation
                    .addOnSuccessListener { loc ->
                        if (loc != null) {
                            RallySessionManager.updateKnownGps(loc.latitude, loc.longitude)
                            launchWith(loc.latitude, loc.longitude)
                        } else if (fallback != null) {
                            launchWith(fallback.first, fallback.second)
                        } else {
                            CarToast.makeText(
                                carContext,
                                carContext.getString(R.string.car_waiting_gps),
                                CarToast.LENGTH_LONG,
                            ).show()
                        }
                    }
                    .addOnFailureListener {
                        if (fallback != null) {
                            launchWith(fallback.first, fallback.second)
                        } else {
                            CarToast.makeText(
                                carContext,
                                carContext.getString(R.string.route_gps_unavailable),
                                CarToast.LENGTH_LONG,
                            ).show()
                        }
                    }
            }.onFailure {
                if (fallback != null) launchWith(fallback.first, fallback.second)
            }
        } else if (fallback != null) {
            launchWith(fallback.first, fallback.second)
        } else {
            CarToast.makeText(
                carContext,
                carContext.getString(R.string.route_gps_unavailable),
                CarToast.LENGTH_LONG,
            ).show()
        }
    }

    override fun onGetTemplate(): Template {
        val listBuilder = ItemList.Builder()
        if (results.isEmpty() && !isLoading) {
            listBuilder.setNoItemsMessage(statusHint)
        } else {
            for (dest in results.take(5)) {
                val distText = dest.distanceKm?.let { "${formatEuropeanKm(it)} km · " }.orEmpty()
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle(dest.shortName)
                        .addText("$distText${dest.displayName.take(64)}")
                        .setOnClickListener { startRoute(dest) }
                        .build()
                )
            }
        }

        val callback = object : SearchTemplate.SearchCallback {
            override fun onSearchTextChanged(searchText: String) {
                if (searchText.isBlank()) {
                    results = RallySessionManager.state.value.recentDestinations
                    isLoading = false
                    invalidate()
                }
            }

            override fun onSearchSubmitted(searchText: String) {
                if (searchText.isBlank()) return
                isLoading = true
                invalidate()
                val origin = RallySessionManager.currentOrigin()
                scope.launch {
                    runCatching {
                        RallySessionManager.searchDestinations(
                            searchText,
                            origin?.first,
                            origin?.second,
                        )
                    }.onSuccess { found ->
                        results = found
                        statusHint = if (found.isEmpty()) {
                            carContext.getString(R.string.car_search_no_results)
                        } else {
                            ""
                        }
                        isLoading = false
                        invalidate()
                    }.onFailure { exc ->
                        results = emptyList()
                        statusHint = exc.message ?: carContext.getString(R.string.route_search_failed)
                        isLoading = false
                        invalidate()
                    }
                }
            }
        }

        return SearchTemplate.Builder(callback)
            .setHeaderAction(Action.BACK)
            .setSearchHint(carContext.getString(R.string.car_search_hint))
            .setShowKeyboardByDefault(true)
            .setLoading(isLoading)
            .setItemList(listBuilder.build())
            .build()
    }
}
