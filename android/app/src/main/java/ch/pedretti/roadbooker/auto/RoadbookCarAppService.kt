package ch.pedretti.roadbooker.auto

import android.content.Intent
import android.graphics.Rect
import android.view.Surface
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.validation.HostValidator
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import ch.pedretti.roadbooker.BuildConfig
import ch.pedretti.roadbooker.R
import ch.pedretti.roadbooker.canvas.SlippyTileCache
import ch.pedretti.roadbooker.canvas.TulipCanvasRenderer
import ch.pedretti.roadbooker.core.DestinationCandidate
import ch.pedretti.roadbooker.core.DriveMode
import ch.pedretti.roadbooker.core.RouteProfile
import ch.pedretti.roadbooker.core.formatEuropeanKm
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
            return RoadbookCarScreen(carContext)
        }
    }
}

class RoadbookCarScreen(carContext: CarContext) : Screen(carContext), SurfaceCallback, DefaultLifecycleObserver {
    private var surface: Surface? = null
    private var surfaceW: Int = 0
    private var surfaceH: Int = 0
    private var visibleArea: Rect? = null
    private var stateJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        lifecycle.addObserver(this)
    }

    private fun carIcon(resId: Int): CarIcon =
        CarIcon.Builder(IconCompat.createWithResource(carContext, resId)).build()

    override fun onCreate(owner: LifecycleOwner) {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
    }

    override fun onStart(owner: LifecycleOwner) {
        RallySessionManager.reclaimWheelControlsIfEnabled()
        stateJob = scope.launch {
            combine(RallySessionManager.state, SlippyTileCache.tileVersion) { uiState, _ ->
                uiState
            }.collect { uiState ->
                drawToSurface(uiState)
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
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(null)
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
                    .setTitle("Map")
                    .setOnClickListener { RallySessionManager.toggleMap() }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(carIcon(R.drawable.ic_car_menu))
                    .setTitle("Menu")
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
                    .setOnClickListener { RallySessionManager.snapOdo() }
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
                .setTitle("Route to Destination")
                .addText("Auto-generate Enduro/Trail roadbook from GPS")
                .setBrowsable(true)
                .setOnClickListener {
                    screenManager.push(CarRouteSearchScreen(carContext))
                }
                .build()
        )
        listBuilder.addItem(
            Row.Builder()
                .setTitle(if (ui.snapshot?.mode == DriveMode.LIVE_GPS) "Switch to Replay Sim" else "Switch to Live GPS")
                .setOnClickListener {
                    val next = if (ui.snapshot?.mode == DriveMode.LIVE_GPS) DriveMode.REPLAY else DriveMode.LIVE_GPS
                    RallySessionManager.setMode(next)
                    screenManager.pop()
                }
                .build()
        )
        listBuilder.addItem(
            Row.Builder()
                .setTitle(if (ui.snapshot?.running == true) "Pause Sim" else "Play Sim")
                .setOnClickListener {
                    RallySessionManager.togglePlayPause()
                    screenManager.pop()
                }
                .build()
        )
        listBuilder.addItem(
            Row.Builder()
                .setTitle(
                    if (ui.wheelControlsEnabled) {
                        "Wheel Controls: ON (${ui.wheelControlMode.label})"
                    } else {
                        "Wheel Controls: OFF"
                    }
                )
                .addText("Next/Prev=Note|ODO · Play=Mode · 2x=SNAP")
                .setOnClickListener {
                    RallySessionManager.toggleWheelControls()
                    val nowOn = RallySessionManager.state.value.wheelControlsEnabled
                    CarToast.makeText(
                        carContext,
                        if (nowOn) "Steering-wheel controls ON" else "Steering-wheel controls OFF",
                        CarToast.LENGTH_SHORT,
                    ).show()
                    screenManager.pop()
                }
                .build()
        )
        listBuilder.addItem(
            Row.Builder()
                .setTitle(if (ui.nightMode) "Switch to Day Theme" else "Switch to Night Theme")
                .setOnClickListener {
                    RallySessionManager.toggleNightMode()
                    screenManager.pop()
                }
                .build()
        )

        val activeId = ui.activeId
        val stages = ui.bundle?.availableStages.orEmpty()
        if (activeId != null) {
            for (s in stages.take(1)) {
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
            .setTitle("Roadbooker FIM")
            .setHeaderAction(Action.BACK)
            .setSingleList(listBuilder.build())
            .build()
    }
}

class CarRouteSearchScreen(carContext: CarContext) : Screen(carContext), DefaultLifecycleObserver {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var results: List<DestinationCandidate> = RallySessionManager.state.value.recentDestinations
    private var isLoading: Boolean = false
    private var statusHint: String = "Search a place, pass, or lat, lon"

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
                profile = RouteProfile.ENDURO_TRAIL,
                switchToLiveGps = true,
            )
            CarToast.makeText(carContext, "Routing to ${dest.shortName}…", CarToast.LENGTH_SHORT).show()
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
                            CarToast.makeText(carContext, "Waiting for GPS fix on phone", CarToast.LENGTH_LONG).show()
                        }
                    }
                    .addOnFailureListener {
                        if (fallback != null) {
                            launchWith(fallback.first, fallback.second)
                        } else {
                            CarToast.makeText(carContext, "GPS unavailable", CarToast.LENGTH_LONG).show()
                        }
                    }
            }.onFailure {
                if (fallback != null) launchWith(fallback.first, fallback.second)
            }
        } else if (fallback != null) {
            launchWith(fallback.first, fallback.second)
        } else {
            CarToast.makeText(carContext, "GPS unavailable", CarToast.LENGTH_LONG).show()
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
                        statusHint = if (found.isEmpty()) "No destinations found" else ""
                        isLoading = false
                        invalidate()
                    }.onFailure { exc ->
                        results = emptyList()
                        statusHint = exc.message ?: "Search failed"
                        isLoading = false
                        invalidate()
                    }
                }
            }
        }

        return SearchTemplate.Builder(callback)
            .setHeaderAction(Action.BACK)
            .setSearchHint("Destination or lat, lon")
            .setShowKeyboardByDefault(true)
            .setLoading(isLoading)
            .setItemList(listBuilder.build())
            .build()
    }
}
