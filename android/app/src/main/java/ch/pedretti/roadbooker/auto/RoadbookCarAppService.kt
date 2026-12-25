package ch.pedretti.roadbooker.auto

import android.content.Intent
import android.graphics.Rect
import android.view.Surface
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import ch.pedretti.roadbooker.BuildConfig
import ch.pedretti.roadbooker.canvas.SlippyTileCache
import ch.pedretti.roadbooker.canvas.TulipCanvasRenderer
import ch.pedretti.roadbooker.core.DriveMode
import ch.pedretti.roadbooker.core.formatEuropeanKm
import ch.pedretti.roadbooker.service.RallySessionManager
import ch.pedretti.roadbooker.service.RallyUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
    private var stateJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        lifecycle.addObserver(this)
    }

    override fun onStart(owner: LifecycleOwner) {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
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
        drawToSurface(RallySessionManager.state.value)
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
            )
        } finally {
            runCatching { s.unlockCanvasAndPost(canvas) }
        }
    }

    override fun onGetTemplate(): Template {
        val primaryStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle("▲")
                    .setOnClickListener { RallySessionManager.scrollTulip(-1) }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle("▼")
                    .setOnClickListener { RallySessionManager.scrollTulip(1) }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle("Map")
                    .setOnClickListener { RallySessionManager.toggleMap() }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle("Menu")
                    .setOnClickListener { screenManager.push(CarMenuScreen(carContext)) }
                    .build()
            )
            .build()

        val icoStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle("-0,01")
                    .setOnClickListener { RallySessionManager.adjustOdo(-0.01) }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle("+0,01")
                    .setOnClickListener { RallySessionManager.adjustOdo(0.01) }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle("SNAP")
                    .setOnClickListener { RallySessionManager.snapOdo() }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle("RST")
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
            .setTitle("Roadbooker FIM")
            .setHeaderAction(Action.BACK)
            .setSingleList(listBuilder.build())
            .build()
    }
}
