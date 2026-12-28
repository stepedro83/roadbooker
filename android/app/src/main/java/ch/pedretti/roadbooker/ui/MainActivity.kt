package ch.pedretti.roadbooker.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import ch.pedretti.roadbooker.R
import ch.pedretti.roadbooker.canvas.MapLayer
import ch.pedretti.roadbooker.canvas.MapProjection
import ch.pedretti.roadbooker.canvas.SlippyTileCache
import ch.pedretti.roadbooker.canvas.TulipCanvasRenderer
import ch.pedretti.roadbooker.core.DestinationCandidate
import ch.pedretti.roadbooker.core.DigitalTulip
import ch.pedretti.roadbooker.core.DriveMode
import ch.pedretti.roadbooker.core.ElementKind
import ch.pedretti.roadbooker.core.RoadbookBundle
import ch.pedretti.roadbooker.core.RoutePlanner
import ch.pedretti.roadbooker.core.RouteProfile
import ch.pedretti.roadbooker.core.WaypointType
import ch.pedretti.roadbooker.core.formatEuropeanKm
import ch.pedretti.roadbooker.core.formatTimeMMSS
import ch.pedretti.roadbooker.service.RallyLocationService
import ch.pedretti.roadbooker.service.RallySessionManager
import ch.pedretti.roadbooker.service.RallyUiState
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : ComponentActivity() {

    private var pendingNavInput: String? = null
    private var askedNotifPerm: Boolean = false

    private val locationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val locGranted = hasLocationPermission() ||
            grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (locGranted) {
            startLocationService()
            RallySessionManager.setMode(DriveMode.LIVE_GPS)
            val queued = pendingNavInput
            if (queued != null) {
                pendingNavInput = null
                handleNavigationTarget(queued)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        RallySessionManager.init(this)
        handleIncomingIntent(intent)

        setContent {
            val ui by RallySessionManager.state.collectAsState()
            LaunchedEffect(ui.keepScreenOn) {
                if (ui.keepScreenOn) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
            val scheme = if (ui.nightMode) darkColorScheme() else lightColorScheme()
            val gpxPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri: Uri? ->
                uri?.let { importUri(it) }
            }

            MaterialTheme(colorScheme = scheme) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    RoadbookCockpitApp(
                        ui = ui,
                        onImportGpx = { gpxPicker.launch(arrayOf("*/*")) },
                        onToggleLiveGps = { enableLiveGps() },
                        onRequestGps = { onOk, onErr -> fetchCurrentGps(onOk, onErr) },
                        onEnsureLocationService = {
                            if (hasLocationPermission()) startLocationService()
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (RallySessionManager.handleHardwareKey(event.keyCode, event.repeatCount, event.isLongPress)) {
                return true
            }
        } else if (event.action == KeyEvent.ACTION_UP) {
            if (RallySessionManager.isHandledHardwareKey(event.keyCode)) {
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_VIEW -> {
                val data = intent.data
                val scheme = data?.scheme?.lowercase()
                if (scheme in setOf("geo", "google.navigation", "http", "https")) {
                    intent.dataString?.takeIf { it.isNotBlank() }?.let { handleNavigationTarget(it) }
                    return
                }
                val uri = data ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                uri?.let { importUri(it) }
            }
            Intent.ACTION_SEND -> {
                val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                if (uri != null) {
                    importUri(uri)
                    return
                }
                val extraText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
                val extraSubject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
                if (extraText.isNotEmpty()) {
                    if (extraText.startsWith("<?xml", ignoreCase = true) || extraText.contains("<gpx", ignoreCase = true)) {
                        RallySessionManager.importGpx(
                            "shared.gpx",
                            extraText.toByteArray(Charsets.UTF_8),
                            useOsm = true,
                        )
                    } else {
                        val combined = if (extraSubject.isNotEmpty() && !extraText.contains(extraSubject, ignoreCase = true)) {
                            "$extraSubject\n$extraText"
                        } else {
                            extraText
                        }
                        handleNavigationTarget(combined)
                    }
                }
            }
        }
    }

    private fun handleNavigationTarget(rawInput: String) {
        fetchCurrentGps(
            onResult = { lat, lon ->
                val permOk = hasLocationPermission()
                if (permOk) startLocationService()
                RallySessionManager.importNavigationTarget(
                    rawInput = rawInput,
                    originLat = lat,
                    originLon = lon,
                    switchToLiveGps = permOk,
                )
            },
            onUnavailable = { msg ->
                pendingNavInput = rawInput
                RallySessionManager.reportError(msg)
            },
        )
    }

    private fun importUri(uri: Uri) {
        runCatching {
            val name = queryDisplayName(uri)
                ?: uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null }
                ?: "imported.gpx"
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Could not open GPX file ($name)")
            RallySessionManager.importGpx(name, bytes, useOsm = true)
        }.onFailure { exc ->
            RallySessionManager.reportError(exc.message ?: "Failed to read GPX file")
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun enableLiveGps() {
        val currentMode = RallySessionManager.state.value.snapshot?.mode
        if (currentMode == DriveMode.LIVE_GPS) {
            RallySessionManager.setMode(DriveMode.REPLAY)
            stopService(Intent(this, RallyLocationService::class.java))
            return
        }
        val fineOk = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val notifOk = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (fineOk && (notifOk || askedNotifPerm)) {
            startLocationService()
            RallySessionManager.setMode(DriveMode.LIVE_GPS)
        } else {
            val perms = buildList {
                if (!fineOk) {
                    add(Manifest.permission.ACCESS_FINE_LOCATION)
                    add(Manifest.permission.ACCESS_COARSE_LOCATION)
                }
                if (Build.VERSION.SDK_INT >= 33 && !notifOk) {
                    askedNotifPerm = true
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            locationPermLauncher.launch(perms.toTypedArray())
        }
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun fetchCurrentGps(
        onResult: (Double, Double) -> Unit,
        onUnavailable: (String) -> Unit,
    ) {
        if (!hasLocationPermission()) {
            val perms = buildList {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            }
            locationPermLauncher.launch(perms.toTypedArray())
            RallySessionManager.currentOrigin()?.let { (la, lo) ->
                onResult(la, lo)
                return
            }
            onUnavailable("Grant location permission, then tap Refresh GPS")
            return
        }
        val fused = LocationServices.getFusedLocationProviderClient(this)
        runCatching {
            fused.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                .addOnSuccessListener { loc ->
                    if (loc != null) {
                        RallySessionManager.updateKnownGps(loc.latitude, loc.longitude)
                        onResult(loc.latitude, loc.longitude)
                    } else {
                        fused.lastLocation
                            .addOnSuccessListener { last ->
                                if (last != null) {
                                    RallySessionManager.updateKnownGps(last.latitude, last.longitude)
                                    onResult(last.latitude, last.longitude)
                                } else {
                                    RallySessionManager.currentOrigin()?.let { (la, lo) ->
                                        onResult(la, lo)
                                    } ?: onUnavailable("No GPS fix yet — try outside or tap Refresh")
                                }
                            }
                            .addOnFailureListener {
                                RallySessionManager.currentOrigin()?.let { (la, lo) ->
                                    onResult(la, lo)
                                } ?: onUnavailable("GPS unavailable")
                            }
                    }
                }
                .addOnFailureListener {
                    RallySessionManager.currentOrigin()?.let { (la, lo) ->
                        onResult(la, lo)
                    } ?: onUnavailable("GPS unavailable")
                }
        }.onFailure {
            RallySessionManager.currentOrigin()?.let { (la, lo) ->
                onResult(la, lo)
            } ?: onUnavailable("GPS unavailable")
        }
    }

    private fun startLocationService() {
        val intent = Intent(this, RallyLocationService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }
}

private val TrackBlue = Color(0xFF003EB3)
private val SpeedGreen = Color(0xFF1B7F2A)
private val DangerRed = Color(0xFFD40000)
private val SpeedOrange = Color(0xFFE65100)
private val ShortGreenBg = Color(0xFFB9F6CA)
private val ActiveYellow = Color(0xFFFFF05A)

@Composable
private fun RoadbookCockpitApp(
    ui: RallyUiState,
    onImportGpx: () -> Unit,
    onToggleLiveGps: () -> Unit,
    onRequestGps: ((Double, Double) -> Unit, (String) -> Unit) -> Unit,
    onEnsureLocationService: () -> Unit,
) {
    var showLibrary by remember { mutableStateOf(false) }
    var showRoute by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var mapExpanded by remember { mutableStateOf(false) }
    val isLandscape = LocalConfiguration.current.screenWidthDp > LocalConfiguration.current.screenHeightDp
    val bottomSideInsets = WindowInsets.navigationBars.union(
        WindowInsets.displayCutout.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
    )
    val bundle = ui.bundle
    val snap = ui.snapshot

    Column(modifier = Modifier.fillMaxSize()) {
        // Compact rally toolbar (extends dark background behind status bar + cutout)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF101620))
                .windowInsetsPadding(
                    WindowInsets.statusBars.union(
                        WindowInsets.displayCutout.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                    )
                )
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (isLandscape && snap != null) {
                LandscapeHeaderTelemetry(snap, ui)
            } else {
                Text(
                    text = "ROADBOOKER",
                    color = Color.White,
                    fontWeight = FontWeight.Black,
                    fontSize = 11.sp,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.weight(1f))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SmallTopButton(stringResource(R.string.btn_gpx), onClick = onImportGpx)
                SmallTopButton(stringResource(R.string.btn_route)) { showRoute = true }
                SmallTopButton(stringResource(R.string.btn_lib)) { showLibrary = true }
                SmallTopButton(
                    label = if (snap?.mode == DriveMode.LIVE_GPS) stringResource(R.string.btn_gps) else stringResource(R.string.btn_sim),
                    active = snap?.mode == DriveMode.LIVE_GPS,
                    onClick = onToggleLiveGps,
                )
                SmallTopButton(
                    label = stringResource(R.string.btn_map),
                    active = ui.showMap,
                    onClick = { RallySessionManager.toggleMap() },
                )
                SmallTopButton(label = "⚙") { showSettings = true }
            }
        }

        if (ui.loading) {
            Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(ui.loadingMessage, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        ui.error?.let { err ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFB71C1C))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(err, color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { RallySessionManager.clearError() }) {
                    Text(stringResource(R.string.btn_dismiss), color = Color.White)
                }
            }
        }

        if (bundle == null || snap == null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(bottomSideInsets)
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(stringResource(R.string.welcome_title), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(
                        stringResource(R.string.welcome_subtitle),
                        fontSize = 14.sp,
                        color = Color.Gray,
                    )
                    Button(onClick = onImportGpx) {
                        Text(stringResource(R.string.welcome_import_gpx))
                    }
                    OutlinedButton(onClick = { showRoute = true }) {
                        Text(stringResource(R.string.welcome_auto_route))
                    }
                }
            }
        } else if (isLandscape) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .windowInsetsPadding(bottomSideInsets)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (ui.showMap) {
                    Row(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        TrailMapView(
                            bundle = bundle,
                            snap = snap,
                            nightMode = ui.nightMode,
                            recenterTick = ui.mapRecenterTick,
                            modifier = Modifier.weight(0.45f).fillMaxHeight(),
                        )
                        RoadbookScrollPane(
                            bundle = bundle,
                            activeTulipIdx = snap.activeTulipIdx,
                            towerMode = true,
                            modifier = Modifier.weight(0.55f).fillMaxHeight(),
                        )
                    }
                } else {
                    RoadbookScrollPane(
                        bundle = bundle,
                        activeTulipIdx = snap.activeTulipIdx,
                        towerMode = true,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
                LandscapeTowerControlBar(snap, ui.timeScale, ui.showMap)
            }
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .windowInsetsPadding(bottomSideInsets)
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CompactInstrumentStrip(ui, bundle, snap)
                if (ui.showMap) {
                    TrailMapView(
                        bundle = bundle,
                        snap = snap,
                        nightMode = ui.nightMode,
                        recenterTick = ui.mapRecenterTick,
                        modifier = Modifier.fillMaxWidth().height(if (mapExpanded) 400.dp else 240.dp),
                        isPortrait = true,
                        expanded = mapExpanded,
                        onToggleExpand = { mapExpanded = !mapExpanded },
                    )
                }
                RoadbookScrollPane(bundle, snap.activeTulipIdx, Modifier.weight(1f))
                HandlebarControlStrip(snap.autoScroll)
            }
        }
    }

    if (showLibrary) {
        LibraryDialog(
            ui = ui,
            onDismiss = { showLibrary = false },
            onImport = {
                showLibrary = false
                onImportGpx()
            },
        )
    }
    if (showRoute) {
        AutoRouteDialog(
            ui = ui,
            onDismiss = { showRoute = false },
            onRequestGps = onRequestGps,
            onStartRoute = { originLat, originLon, dest, profile ->
                onEnsureLocationService()
                RallySessionManager.planAndLoadRoute(
                    originLat = originLat,
                    originLon = originLon,
                    dest = dest,
                    profile = profile,
                    switchToLiveGps = true,
                )
                showRoute = false
            },
        )
    }
    if (showSettings) {
        SettingsDialog(
            ui = ui,
            onDismiss = { showSettings = false },
        )
    }
}

@Composable
private fun SmallTopButton(label: String, active: Boolean = false, onClick: () -> Unit) {
    val bg = if (active) SpeedGreen else Color(0xFF1F2A3A)
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.dp, Color(0xFF3A4A60), RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 5.dp),
    ) {
        Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun CompactInstrumentStrip(
    ui: RallyUiState,
    bundle: RoadbookBundle,
    snap: ch.pedretti.roadbooker.core.RallySnapshot,
) {
    val cardBg = if (ui.nightMode) Color(0xFF0B0F15) else Color.White
    val cardBorder = if (ui.nightMode) Color(0xFF4A5B73) else Color.Black
    val fg = if (ui.nightMode) Color.White else Color.Black
    val subFg = if (ui.nightMode) Color(0xFFCBD5E1) else Color(0xFF111111)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(cardBg)
            .border(2.dp, cardBorder, RoundedCornerShape(8.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Enlarged high-contrast CAP readout
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(92.dp)) {
                Text("CAP", fontSize = 11.sp, fontWeight = FontWeight.Black, color = subFg)
                Text("%03d".format(snap.capDeg), fontSize = 40.sp, lineHeight = 40.sp, fontWeight = FontWeight.Black, color = fg)
                snap.ele?.let { Text("${it.toInt()} m", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = subFg) }
            }
            // Enlarged saturated-blue ODO + bold PART
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(TrackBlue)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("ODO", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Black)
                    Text(formatEuropeanKm(snap.odoKm), color = Color.White, fontSize = 36.sp, lineHeight = 36.sp, fontWeight = FontWeight.Black)
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("PART", fontSize = 11.sp, color = subFg, fontWeight = FontWeight.Black)
                    Text(formatEuropeanKm(snap.partialKm), fontSize = 22.sp, fontWeight = FontWeight.Black, color = fg)
                }
            }
            // Speed + DZ + Timer
            Column(horizontalAlignment = Alignment.End) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("${snap.speedKph.toInt()}", fontSize = 26.sp, lineHeight = 26.sp, fontWeight = FontWeight.Black, color = fg)
                    Text("km/h", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = subFg)
                }
                snap.activeSpeedZone?.let { dz ->
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(if (dz.overspeed) DangerRed else Color.White)
                            .border(3.5.dp, if (dz.approaching) SpeedOrange else DangerRed, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(dz.limitKph.toString(), fontSize = 12.sp, fontWeight = FontWeight.Black, color = if (dz.overspeed) Color.White else Color.Black)
                    }
                }
                Text(
                    "${formatTimeMMSS(snap.elapsedSec)}  +${formatTimeMMSS(snap.penaltySec)}",
                    fontSize = 11.sp,
                    color = if (snap.penaltySec > 0) DangerRed else subFg,
                    fontWeight = FontWeight.Black,
                )
            }
        }

        // Off-track high-contrast alert pill
        if (snap.isOffTrack) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(DangerRed)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = stringResource(
                        R.string.badge_off_track,
                        TulipCanvasRenderer.formatOffTrackDistance(snap.offTrackMeters),
                        snap.returnToTrackBearingDeg ?: 0,
                    ),
                    color = Color.White,
                    fontWeight = FontWeight.Black,
                    fontSize = 13.sp,
                )
            }
        }

        // Open WP repeater pill
        snap.openWaypoint?.let { wp ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(SpeedGreen)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("${wp.name} OPEN", color = Color.White, fontWeight = FontWeight.Black, fontSize = 13.sp)
                Text("${wp.distM.toInt()} m · BRG ${wp.bearingDeg}°", color = Color.White, fontWeight = FontWeight.Black, fontSize = 13.sp)
            }
        }

        // Glove-friendly high-contrast ICO buttons
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            IcoButton("-0,01", Modifier.weight(1f), nightMode = ui.nightMode) { RallySessionManager.adjustOdo(-0.01) }
            IcoButton("+0,01", Modifier.weight(1f), nightMode = ui.nightMode) { RallySessionManager.adjustOdo(0.01) }
            IcoButton(
                label = if (ui.showMap) stringResource(R.string.btn_snap_gps) else "SNAP",
                modifier = Modifier.weight(1f),
                primary = true,
                nightMode = ui.nightMode,
            ) { RallySessionManager.snapOdo() }
            IcoButton("RST", Modifier.weight(1f), nightMode = ui.nightMode) { RallySessionManager.resetPartial() }
        }

        if (snap.mode != DriveMode.LIVE_GPS && !ui.showMap) {
            ReplayControlsBar(bundle, snap)
        }
    }
}

@Composable
private fun ReplayControlsBar(
    bundle: RoadbookBundle,
    snap: ch.pedretti.roadbooker.core.RallySnapshot,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Button(
            onClick = { RallySessionManager.togglePlayPause() },
            colors = ButtonDefaults.buttonColors(
                containerColor = if (snap.running) SpeedOrange else SpeedGreen
            ),
            modifier = Modifier.height(34.dp),
        ) {
            Text(stringResource(if (snap.running) R.string.btn_pause else R.string.btn_play), fontSize = 12.sp)
        }
        OutlinedButton(onClick = { RallySessionManager.resetStage() }, modifier = Modifier.height(34.dp)) {
            Text(stringResource(R.string.btn_reset), fontSize = 11.sp)
        }
        Slider(
            value = if (bundle.stage.distanceKm > 0) (snap.trueKm / bundle.stage.distanceKm).toFloat().coerceIn(0f, 1f) else 0f,
            onValueChange = { RallySessionManager.seekKm(it.toDouble() * bundle.stage.distanceKm) },
            modifier = Modifier.weight(1f),
        )
        SmallTopButton("1×", active = RallySessionManager.state.value.timeScale == 1.0) { RallySessionManager.setTimeScale(1.0) }
        SmallTopButton("10×", active = RallySessionManager.state.value.timeScale == 10.0) { RallySessionManager.setTimeScale(10.0) }
    }
}

@Composable
private fun IcoButton(
    label: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    nightMode: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = if (primary) TrackBlue else if (nightMode) Color(0xFF1F2A3A) else Color.White
    val fg = if (primary || nightMode) Color.White else Color.Black
    val borderColor = if (primary) TrackBlue else if (nightMode) Color(0xFF64748B) else Color.Black
    Box(
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(if (primary) 0.dp else 2.dp, borderColor, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = fg, fontWeight = FontWeight.Black, fontSize = 13.sp)
    }
}

@Composable
private fun TrailMapView(
    bundle: RoadbookBundle,
    snap: ch.pedretti.roadbooker.core.RallySnapshot,
    nightMode: Boolean,
    modifier: Modifier = Modifier,
    recenterTick: Long = 0L,
    isPortrait: Boolean = false,
    expanded: Boolean = false,
    onToggleExpand: () -> Unit = {},
) {
    val tileVersion by SlippyTileCache.tileVersion.collectAsState()
    var zoom by remember { mutableDoubleStateOf(13.5) }
    var centerLat by remember { mutableDoubleStateOf(snap.lat) }
    var centerLon by remember { mutableDoubleStateOf(snap.lon) }
    var followRider by remember { mutableStateOf(true) }
    var layer by remember { mutableStateOf(MapLayer.TOPO) }
    var mapSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(recenterTick) {
        if (recenterTick > 0L) {
            followRider = true
            centerLat = snap.lat
            centerLon = snap.lon
        }
    }

    LaunchedEffect(snap.lat, snap.lon, followRider) {
        if (followRider) {
            centerLat = snap.lat
            centerLon = snap.lon
        }
    }

    val currentZoom by rememberUpdatedState(zoom)
    val currentLat by rememberUpdatedState(centerLat)
    val currentLon by rememberUpdatedState(centerLon)
    val currentSize by rememberUpdatedState(mapSize)

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .onSizeChanged { mapSize = it }
            .pointerInput(Unit) {
                detectTransformGestures { centroid, pan, gestureZoom, _ ->
                    val sz = currentSize
                    if (sz.width <= 0 || sz.height <= 0) return@detectTransformGestures
                    val oldZ = currentZoom
                    val newZ = (oldZ + kotlin.math.log2(gestureZoom.toDouble())).coerceIn(4.0, 17.0)
                    val halfW = sz.width / 2.0
                    val halfH = sz.height / 2.0
                    val cxOld = MapProjection.worldX(currentLon, oldZ)
                    val cyOld = MapProjection.worldY(currentLat, oldZ)

                    // Anchor gesture centroid while zooming, then apply pan delta
                    val dx = centroid.x - halfW
                    val dy = centroid.y - halfH
                    val anchorLon = MapProjection.lonFromWorldX(cxOld + dx, oldZ)
                    val anchorLat = MapProjection.latFromWorldY(cyOld + dy, oldZ)
                    val newCx = MapProjection.worldX(anchorLon, newZ) - dx - pan.x
                    val newCy = MapProjection.worldY(anchorLat, newZ) - dy - pan.y

                    zoom = newZ
                    centerLon = MapProjection.lonFromWorldX(newCx, newZ)
                    centerLat = MapProjection.latFromWorldY(newCy, newZ)
                    if (pan.x != 0f || pan.y != 0f) {
                        followRider = false
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            // Observe tileVersion to redraw immediately as tiles arrive from disk/network
            val unusedVersion = tileVersion
            drawIntoCanvas { canvas ->
                if (unusedVersion >= 0L) {
                    TulipCanvasRenderer.drawTrailMap(
                        canvas = canvas.nativeCanvas,
                        rect = android.graphics.RectF(0f, 0f, size.width, size.height),
                        bundle = bundle,
                        snapshot = snap,
                        nightMode = nightMode,
                        centerLat = centerLat,
                        centerLon = centerLon,
                        zoom = zoom,
                        layer = layer,
                    )
                }
            }
        }

        // Top-left: layer toggle + optional portrait expand/collapse
        Row(
            modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MapOverlayButton(layer.label) { layer = layer.next() }
            if (isPortrait) {
                MapOverlayButton(if (expanded) "↙" else "↗") { onToggleExpand() }
            }
        }

        // Top-right: zoom / follow / fit controls
        Column(
            modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MapOverlayButton("+") { zoom = (zoom + 1.0).coerceAtMost(17.0) }
            MapOverlayButton("−") { zoom = (zoom - 1.0).coerceAtLeast(4.0) }
            MapOverlayButton("◎", active = followRider) {
                followRider = true
                centerLat = snap.lat
                centerLon = snap.lon
            }
            MapOverlayButton(stringResource(R.string.btn_fit)) {
                followRider = false
                val b = bundle.stage.bounds
                centerLat = (b.minLat + b.maxLat) / 2.0
                centerLon = (b.minLon + b.maxLon) / 2.0
                if (mapSize.width > 0 && mapSize.height > 0) {
                    zoom = MapProjection.fitZoomForBounds(b, mapSize.width.toFloat(), mapSize.height.toFloat())
                }
            }
        }
    }
}

@Composable
private fun MapOverlayButton(label: String, active: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) TrackBlue else Color(0xCC101620))
            .border(1.dp, Color(0x88FFFFFF), RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun LandscapeHeaderTelemetry(
    snap: ch.pedretti.roadbooker.core.RallySnapshot,
    ui: RallyUiState,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(5.dp))
                .background(Color.Black)
                .border(1.5.dp, Color.White, RoundedCornerShape(5.dp))
                .padding(horizontal = 8.dp, vertical = 2.dp),
        ) {
            Text(
                text = "CAP %03d°".format(snap.capDeg),
                color = Color.White,
                fontWeight = FontWeight.Black,
                fontSize = 22.sp,
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(5.dp))
                .background(TrackBlue)
                .padding(horizontal = 9.dp, vertical = 2.dp),
        ) {
            Text(
                text = formatEuropeanKm(snap.odoKm),
                color = Color.White,
                fontWeight = FontWeight.Black,
                fontSize = 24.sp,
            )
        }
        Text(
            text = "P ${formatEuropeanKm(snap.partialKm)}",
            color = Color.White,
            fontWeight = FontWeight.Black,
            fontSize = 15.sp,
        )
        Text(
            text = "${snap.speedKph.toInt()} km/h",
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp,
        )
        snap.activeSpeedZone?.let { dz ->
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (dz.overspeed) DangerRed else SpeedOrange)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = "DZ ${dz.limitKph}",
                    color = Color.White,
                    fontWeight = FontWeight.Black,
                    fontSize = 12.sp,
                )
            }
        }
        if (snap.isOffTrack) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(DangerRed)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = stringResource(
                        R.string.badge_off_track,
                        TulipCanvasRenderer.formatOffTrackDistance(snap.offTrackMeters),
                        snap.returnToTrackBearingDeg ?: 0,
                    ),
                    color = Color.White,
                    fontWeight = FontWeight.Black,
                    fontSize = 11.sp,
                )
            }
        }
        snap.openWaypoint?.let { wp ->
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(SpeedGreen)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = "${wp.name} ${wp.distM.toInt()}m",
                    color = Color.White,
                    fontWeight = FontWeight.Black,
                    fontSize = 12.sp,
                )
            }
        }
        if (ui.wheelControlsEnabled) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        if (ui.wheelControlMode == ch.pedretti.roadbooker.service.WheelControlMode.ODO) {
                            SpeedOrange
                        } else {
                            TrackBlue
                        }
                    )
                    .clickable { RallySessionManager.toggleWheelControlMode() }
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = "W:${ui.wheelControlMode.label}",
                    color = Color.White,
                    fontWeight = FontWeight.Black,
                    fontSize = 11.sp,
                )
            }
        }
    }
}

@Composable
private fun LandscapeTowerControlBar(
    snap: ch.pedretti.roadbooker.core.RallySnapshot,
    timeScale: Double,
    showMap: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(36.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TowerBarButton("▲", Modifier.weight(0.8f)) { RallySessionManager.scrollTulip(-1) }
        TowerBarButton(
            stringResource(if (snap.autoScroll) R.string.btn_auto_short else R.string.btn_man_short),
            Modifier.weight(0.95f),
            active = snap.autoScroll,
        ) { RallySessionManager.toggleAutoScroll() }
        TowerBarButton("▼", Modifier.weight(0.8f)) { RallySessionManager.scrollTulip(1) }
        TowerBarButton("-0,01", Modifier.weight(0.9f)) { RallySessionManager.adjustOdo(-0.01) }
        TowerBarButton("+0,01", Modifier.weight(0.9f)) { RallySessionManager.adjustOdo(0.01) }
        TowerBarButton(
            if (showMap) stringResource(R.string.btn_snap_gps) else "SNAP",
            Modifier.weight(1.05f),
            active = true,
        ) { RallySessionManager.snapOdo() }
        TowerBarButton("RST", Modifier.weight(0.8f)) { RallySessionManager.resetPartial() }
        if (snap.mode != DriveMode.LIVE_GPS) {
            TowerBarButton(
                if (snap.running) "❚❚" else "▶",
                Modifier.weight(0.75f),
                activeColor = if (snap.running) SpeedOrange else SpeedGreen,
            ) { RallySessionManager.togglePlayPause() }
            TowerBarButton(
                if (timeScale >= 5.0) "10×" else "1×",
                Modifier.weight(0.75f),
            ) { RallySessionManager.setTimeScale(if (timeScale >= 5.0) 1.0 else 10.0) }
        }
    }
}

@Composable
private fun TowerBarButton(
    label: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    activeColor: Color? = null,
    onClick: () -> Unit,
) {
    val bg = activeColor ?: if (active) TrackBlue else Color.White
    val fg = if (active || activeColor != null) Color.White else Color.Black
    val borderColor = if (active || activeColor != null) bg else Color.Black
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(5.dp))
            .background(bg)
            .border(1.5.dp, borderColor, RoundedCornerShape(5.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = fg, fontWeight = FontWeight.Black, fontSize = 12.sp)
    }
}

@Composable
private fun RoadbookScrollPane(
    bundle: RoadbookBundle,
    activeTulipIdx: Int,
    modifier: Modifier = Modifier,
    towerMode: Boolean = false,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(activeTulipIdx, towerMode) {
        if (activeTulipIdx in bundle.tulips.indices) {
            val target = if (towerMode) activeTulipIdx else (activeTulipIdx - 1).coerceAtLeast(0)
            listState.animateScrollToItem(target, scrollOffset = 0)
        }
    }

    Column(modifier = modifier) {
        if (!towerMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White)
                    .border(1.dp, Color.Black)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${bundle.stage.name} · ${bundle.stage.distanceDisplay} km · ${bundle.tulips.size} tulips",
                    fontWeight = FontWeight.Black,
                    fontSize = 12.sp,
                    color = Color.Black,
                )
                Text(
                    stringResource(if (bundle.stage.osmAvailable) R.string.badge_osm_live else R.string.badge_gpx_only),
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (bundle.stage.osmAvailable) SpeedGreen else Color.Black)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize().background(Color.White)) {
            val dynamicRowHeight = if (towerMode) {
                if (maxHeight < 220.dp) maxHeight else ((maxHeight - 3.dp) / 2f).coerceIn(118.dp, 172.dp)
            } else {
                108.dp
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().background(Color.White),
                verticalArrangement = Arrangement.spacedBy(if (towerMode) 3.dp else 2.dp),
            ) {
                itemsIndexed(bundle.tulips, key = { _, t -> t.index }) { _, tulip ->
                    TulipRowCard(
                        tulip = tulip,
                        isActive = tulip.index == activeTulipIdx,
                        towerMode = towerMode,
                        rowHeight = dynamicRowHeight,
                        onClick = { RallySessionManager.seekKm(tulip.cumKm) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TulipRowCard(
    tulip: DigitalTulip,
    isActive: Boolean,
    towerMode: Boolean = false,
    rowHeight: androidx.compose.ui.unit.Dp = if (towerMode) 148.dp else 108.dp,
    onClick: () -> Unit,
) {
    val frameColor = when {
        tulip.danger == 3 -> DangerRed
        tulip.kind == ElementKind.SPEED_ZONE || tulip.speedLimitKph != null -> SpeedOrange
        else -> Color.Black
    }
    val frameWidth = if (isActive || tulip.danger == 3 || tulip.kind == ElementKind.SPEED_ZONE) 3.5.dp else 1.dp
    val rowBg = if (isActive) ActiveYellow else Color.White

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight)
            .background(rowBg)
            .border(frameWidth, frameColor)
            .clickable(onClick = onClick),
    ) {
        // Distance box (no inner 4-sided border — single outer frame + single vertical divider)
        Column(
            modifier = Modifier
                .weight(0.27f)
                .fillMaxHeight()
                .background(if (tulip.shortPrevHighlight && !isActive) ShortGreenBg else Color.Transparent),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(if (towerMode) 5.dp else 3.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    tulip.marginal.toString(),
                    color = Color.White,
                    fontSize = if (towerMode) 14.sp else 11.sp,
                    fontWeight = FontWeight.Black,
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color.Black)
                        .padding(horizontal = if (towerMode) 7.dp else 5.dp, vertical = 1.dp),
                )
                tulip.waypoint?.let { wp ->
                    val bg = when (wp.wpType) {
                        WaypointType.WPS -> DangerRed
                        WaypointType.WPC -> Color(0xFFFFF176)
                        WaypointType.WPE -> TrackBlue
                        else -> Color(0xFF00BCD4)
                    }
                    Box(
                        modifier = Modifier.size(if (towerMode) 26.dp else 21.dp).clip(CircleShape).background(bg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            wp.wpType.code,
                            fontSize = if (towerMode) 11.sp else 10.sp,
                            fontWeight = FontWeight.Black,
                            color = if (wp.wpType == WaypointType.WPS || wp.wpType == WaypointType.WPE) Color.White else Color.Black,
                        )
                    }
                }
            }
            Box(
                modifier = Modifier.fillMaxWidth().background(TrackBlue).padding(vertical = if (towerMode) 5.dp else 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    tulip.cumKmDisplay,
                    color = Color.White,
                    fontSize = if (towerMode) 26.sp else 19.sp,
                    fontWeight = FontWeight.Black,
                )
            }
            Box(modifier = Modifier.fillMaxWidth().padding(bottom = if (towerMode) 6.dp else 4.dp), contentAlignment = Alignment.Center) {
                Text(
                    tulip.relKmDisplay,
                    color = Color.Black,
                    fontSize = if (towerMode) 28.sp else 21.sp,
                    fontWeight = FontWeight.Black,
                )
                if (tulip.shortNextArrow) {
                    Text(
                        "↓",
                        color = SpeedGreen,
                        fontSize = if (towerMode) 24.sp else 19.sp,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 5.dp),
                    )
                }
            }
        }

        // Single crisp vertical divider
        Box(modifier = Modifier.fillMaxHeight().width(1.5.dp).background(Color.Black))

        // Native Canvas tulip diagram (white background kept crisp for instant diagram legibility)
        Canvas(
            modifier = Modifier
                .weight(0.35f)
                .fillMaxHeight()
                .background(if (isActive) Color(0xFFFFFBE0) else Color.White),
        ) {
            drawIntoCanvas { canvas ->
                TulipCanvasRenderer.drawTulipDiagram(
                    canvas = canvas.nativeCanvas,
                    rect = android.graphics.RectF(0f, 0f, size.width, size.height),
                    tulip = tulip,
                )
            }
        }

        // Single crisp vertical divider
        Box(modifier = Modifier.fillMaxHeight().width(1.5.dp).background(Color.Black))

        // Description box (pure black high-sunlight typography)
        Column(
            modifier = Modifier
                .weight(0.38f)
                .fillMaxHeight()
                .padding(horizontal = if (towerMode) 10.dp else 7.dp, vertical = if (towerMode) 6.dp else 4.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                tulip.bearingDeg?.let {
                    Text(
                        "$it°",
                        fontSize = if (towerMode) 28.sp else 22.sp,
                        fontWeight = FontWeight.Black,
                        color = Color.Black,
                    )
                }
                for (note in tulip.annotations.take(if (towerMode) 4 else 3)) {
                    Text(
                        note.replace("_", " "),
                        fontSize = if (towerMode) 15.sp else 12.sp,
                        fontWeight = FontWeight.Black,
                        color = if (note.startsWith("DZ")) DangerRed else Color.Black,
                    )
                }
            }
            val audit = buildList {
                tulip.osmName?.let { add(it) }
                tulip.osmHighway?.let { add(it) }
                tulip.ele?.let { add("${it.toInt()}m") }
            }.joinToString(" · ")
            if (audit.isNotEmpty()) {
                Text(
                    audit,
                    fontSize = if (towerMode) 12.sp else 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.Black,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun HandlebarControlStrip(autoScroll: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        IcoButton(stringResource(R.string.btn_prev), Modifier.weight(1f)) { RallySessionManager.scrollTulip(-1) }
        IcoButton(
            stringResource(if (autoScroll) R.string.btn_auto_on else R.string.btn_auto_off),
            Modifier.weight(1.3f),
            primary = autoScroll,
        ) { RallySessionManager.toggleAutoScroll() }
        IcoButton(stringResource(R.string.btn_next), Modifier.weight(1f)) { RallySessionManager.scrollTulip(1) }
    }
}

@Composable
private fun LibraryDialog(
    ui: RallyUiState,
    onDismiss: () -> Unit,
    onImport: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.lib_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val activeId = ui.activeId
                val stages = ui.bundle?.availableStages.orEmpty()
                if (activeId != null && stages.size > 1) {
                    Text(stringResource(R.string.lib_stages), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    stages.take(10).chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            pair.forEach { s ->
                                OutlinedButton(
                                    onClick = {
                                        RallySessionManager.selectRoadbook(activeId, s.index)
                                        onDismiss()
                                    },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("S${s.index} (${formatEuropeanKm(s.distanceKm)}km)", fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
                if (activeId != null && ui.bundle?.stage?.osmAvailable == false) {
                    Button(onClick = {
                        RallySessionManager.selectRoadbook(activeId, ui.bundle.stage.index, forceRefreshOsm = true)
                        onDismiss()
                    }) {
                        Text(stringResource(R.string.lib_enrich_osm))
                    }
                }
                if (ui.library.isNotEmpty()) {
                    Text(stringResource(R.string.lib_imported_files), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    for (item in ui.library) {
                        TextButton(onClick = {
                            RallySessionManager.selectRoadbook(item.id, 1)
                            onDismiss()
                        }) {
                            Text("${item.displayName} (${item.stageCount} · ${if (item.osmEnriched) "OSM" else "GPX"})")
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onImport) { Text(stringResource(R.string.welcome_import_gpx)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.btn_close)) }
        },
    )
}

@Composable
private fun SettingsDialog(
    ui: RallyUiState,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.settings_keep_screen), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(stringResource(R.string.settings_keep_screen_desc), fontSize = 11.sp, color = Color.Gray)
                    }
                    Switch(
                        checked = ui.keepScreenOn,
                        onCheckedChange = { RallySessionManager.setKeepScreenOn(it) },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.settings_night_mode), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(stringResource(R.string.settings_night_mode_desc), fontSize = 11.sp, color = Color.Gray)
                    }
                    Switch(
                        checked = ui.nightMode,
                        onCheckedChange = { RallySessionManager.toggleNightMode() },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.settings_wheel_controls), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(
                            stringResource(R.string.settings_wheel_controls_desc, ui.wheelControlMode.label),
                            fontSize = 11.sp,
                            color = Color.Gray,
                        )
                    }
                    Switch(
                        checked = ui.wheelControlsEnabled,
                        onCheckedChange = { RallySessionManager.setWheelControlsEnabled(it) },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.settings_pos_auto_snap), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(
                            stringResource(R.string.settings_pos_auto_snap_desc),
                            fontSize = 11.sp,
                            color = Color.Gray,
                        )
                    }
                    Switch(
                        checked = ui.positionAutoSnap,
                        onCheckedChange = { RallySessionManager.setPositionAutoSnap(it) },
                    )
                }
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        stringResource(
                            R.string.settings_odo_cal,
                            String.format(Locale.US, "%+.1f", ui.odoCalibrationPct),
                        ),
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                    )
                    Text(stringResource(R.string.settings_odo_cal_desc), fontSize = 11.sp, color = Color.Gray)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedButton(
                            onClick = { RallySessionManager.setOdoCalibrationPct(ui.odoCalibrationPct - 0.5) },
                            modifier = Modifier.weight(1f),
                        ) { Text("−0.5%", fontSize = 11.sp) }
                        OutlinedButton(
                            onClick = { RallySessionManager.setOdoCalibrationPct(0.0) },
                            modifier = Modifier.weight(0.9f),
                        ) { Text("0%", fontSize = 11.sp) }
                        OutlinedButton(
                            onClick = { RallySessionManager.setOdoCalibrationPct(ui.odoCalibrationPct + 0.5) },
                            modifier = Modifier.weight(1f),
                        ) { Text("+0.5%", fontSize = 11.sp) }
                    }
                }
                Text(stringResource(R.string.settings_controls_heading), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text(
                    stringResource(R.string.settings_controls_body),
                    fontSize = 11.sp,
                    color = Color.Gray,
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0x18000000))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = stringResource(
                            R.string.settings_last_key,
                            ui.lastHardwareKeyLabel ?: stringResource(R.string.settings_last_key_hint),
                        ),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text(stringResource(R.string.btn_done)) }
        },
    )
}

@Composable
private fun AutoRouteDialog(
    ui: RallyUiState,
    onDismiss: () -> Unit,
    onRequestGps: ((Double, Double) -> Unit, (String) -> Unit) -> Unit,
    onStartRoute: (Double, Double, DestinationCandidate, RouteProfile) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var origin by remember { mutableStateOf(RallySessionManager.currentOrigin()) }
    var gpsStatus by remember { mutableStateOf(if (origin != null) "" else "Acquiring GPS…") }
    var profile by remember { mutableStateOf(ui.lastRouteProfile) }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<List<DestinationCandidate>>(emptyList()) }

    val refreshGps = {
        gpsStatus = "Acquiring GPS…"
        onRequestGps(
            { lat, lon ->
                origin = lat to lon
                gpsStatus = ""
            },
            { msg -> gpsStatus = msg },
        )
    }

    LaunchedEffect(Unit) {
        refreshGps()
    }

    val runSearch = {
        val q = query.trim()
        if (q.isNotEmpty()) {
            searching = true
            searchError = null
            scope.launch {
                runCatching {
                    RallySessionManager.searchDestinations(q, origin?.first, origin?.second)
                }.onSuccess { found ->
                    results = found
                    if (found.isEmpty()) searchError = "No destinations found for \"$q\""
                    searching = false
                }.onFailure { exc ->
                    searchError = exc.message ?: "Search failed"
                    searching = false
                }
            }
        }
    }

    val coordCandidate = remember(query) { RoutePlanner.parseCoordinatesOrNull(query) }
    val displayList = if (results.isNotEmpty() || query.isNotBlank()) results else ui.recentDestinations

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.route_title), fontWeight = FontWeight.Black) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Origin readout + refresh
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0x14003EB3))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = origin?.let {
                            String.format(Locale.US, "GPS: %.4f, %.4f", it.first, it.second)
                        } ?: gpsStatus.ifBlank { stringResource(R.string.route_acquiring_gps) },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = refreshGps) {
                        Text(stringResource(R.string.btn_refresh), fontSize = 11.sp, fontWeight = FontWeight.Black)
                    }
                }

                // 4 Routing Profile Chips (2x2 grid for glove-friendly tapping)
                Text(stringResource(R.string.route_profile_label), fontWeight = FontWeight.Black, fontSize = 12.sp)
                RouteProfile.entries.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        pair.forEach { p ->
                            val selected = p == profile
                            val labelRes = when (p) {
                                RouteProfile.ENDURO_TRAIL -> R.string.profile_enduro
                                RouteProfile.BACKROADS -> R.string.profile_backroads
                                RouteProfile.FAST_ROAD -> R.string.profile_fast
                                RouteProfile.DIRECT_CAP -> R.string.profile_direct
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (selected) TrackBlue else Color.White)
                                    .border(
                                        width = if (selected) 0.dp else 1.5.dp,
                                        color = if (selected) TrackBlue else Color.Black,
                                        shape = RoundedCornerShape(6.dp),
                                    )
                                    .clickable { profile = p }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(labelRes),
                                    color = if (selected) Color.White else Color.Black,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Black,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                // Destination search input
                OutlinedTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        searchError = null
                    },
                    label = { Text(stringResource(R.string.route_search_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = runSearch,
                        enabled = !searching && query.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(if (searching) R.string.btn_searching else R.string.btn_search))
                    }
                    if (coordCandidate != null && origin != null) {
                        OutlinedButton(
                            onClick = {
                                onStartRoute(origin!!.first, origin!!.second, coordCandidate, profile)
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(stringResource(R.string.btn_go_direct))
                        }
                    }
                }

                searchError?.let {
                    Text(it, color = DangerRed, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }

                if (displayList.isNotEmpty()) {
                    Text(
                        stringResource(
                            if (results.isEmpty() && query.isBlank()) R.string.route_recent else R.string.route_select
                        ),
                        fontWeight = FontWeight.Black,
                        fontSize = 12.sp,
                    )
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(displayList) { dest ->
                            val start = origin
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color.White)
                                    .border(1.2.dp, Color.Black, RoundedCornerShape(6.dp))
                                    .clickable(enabled = start != null) {
                                        if (start != null) {
                                            onStartRoute(start.first, start.second, dest, profile)
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(dest.shortName, color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Black, maxLines = 1)
                                    Text(dest.displayName, color = Color(0xFF222222), fontSize = 10.sp, maxLines = 1)
                                }
                                dest.distanceKm?.let {
                                    Text(
                                        "${formatEuropeanKm(it)} km",
                                        color = TrackBlue,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Black,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.btn_close)) }
        },
    )
}
