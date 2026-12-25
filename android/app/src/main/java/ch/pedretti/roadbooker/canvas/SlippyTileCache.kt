package ch.pedretti.roadbooker.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import ch.pedretti.roadbooker.core.Bounds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sinh
import kotlin.math.tan

enum class MapLayer(val label: String, val maxZoom: Int, val attribution: String) {
    TOPO("TOPO", 16, "© OpenTopoMap / OSM"),
    OSM("OSM", 18, "© OpenStreetMap"),
    SAT("SAT", 17, "© Esri World Imagery");

    fun tileUrl(z: Int, x: Int, y: Int): String = when (this) {
        TOPO -> "https://tile.opentopomap.org/$z/$x/$y.png"
        OSM -> "https://tile.openstreetmap.org/$z/$x/$y.png"
        SAT -> "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/$z/$y/$x"
    }

    fun next(): MapLayer = when (this) {
        TOPO -> OSM
        OSM -> SAT
        SAT -> TOPO
    }
}

object MapProjection {
    const val TILE_SIZE = 256.0
    private const val MAX_LAT = 85.05112878

    fun worldX(lon: Double, zoom: Double): Double {
        val scale = TILE_SIZE * 2.0.pow(zoom)
        return ((lon + 180.0) / 360.0) * scale
    }

    fun worldY(lat: Double, zoom: Double): Double {
        val clamped = lat.coerceIn(-MAX_LAT, MAX_LAT)
        val rad = Math.toRadians(clamped)
        val scale = TILE_SIZE * 2.0.pow(zoom)
        return (1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) * 0.5 * scale
    }

    fun lonFromWorldX(wx: Double, zoom: Double): Double {
        val scale = TILE_SIZE * 2.0.pow(zoom)
        return (wx / scale) * 360.0 - 180.0
    }

    fun latFromWorldY(wy: Double, zoom: Double): Double {
        val scale = TILE_SIZE * 2.0.pow(zoom)
        val n = PI - 2.0 * PI * (wy / scale)
        return Math.toDegrees(atan(sinh(n))).coerceIn(-MAX_LAT, MAX_LAT)
    }

    fun fitZoomForBounds(bounds: Bounds, widthPx: Float, heightPx: Float): Double {
        val w = max(64.0, widthPx * 0.86)
        val h = max(64.0, heightPx * 0.86)
        val dx = max(1e-6, worldX(bounds.maxLon, 0.0) - worldX(bounds.minLon, 0.0))
        val dy = max(1e-6, worldY(bounds.minLat, 0.0) - worldY(bounds.maxLat, 0.0))
        val z = min(log2(w / dx), log2(h / dy))
        return z.coerceIn(4.0, 15.5)
    }
}

object SlippyTileCache {
    private val memoryCache = LruCache<String, Bitmap>(96)
    private val inFlight = ConcurrentHashMap<String, Boolean>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()
    private const val USER_AGENT = "RoadbookerFIM/0.1.4 (ch.pedretti.roadbooker; Android)"

    @Volatile
    private var diskCacheDir: File? = null

    private val _tileVersion = MutableStateFlow(0L)
    val tileVersion: StateFlow<Long> = _tileVersion.asStateFlow()

    fun init(context: Context) {
        if (diskCacheDir == null) {
            diskCacheDir = File(context.applicationContext.cacheDir, "map_tiles").apply { mkdirs() }
        }
    }

    private fun wrapX(x: Int, z: Int): Int {
        val n = 1 shl z
        return ((x % n) + n) % n
    }

    private fun cacheKey(layer: MapLayer, z: Int, x: Int, y: Int): String = "${layer.name}/$z/$x/$y"

    fun getCachedOnly(layer: MapLayer, z: Int, x: Int, y: Int): Bitmap? {
        val n = 1 shl z
        if (z < 0 || y < 0 || y >= n) return null
        return memoryCache.get(cacheKey(layer, z, wrapX(x, z), y))
    }

    fun getTile(layer: MapLayer, z: Int, x: Int, y: Int): Bitmap? {
        val n = 1 shl z
        if (z < 0 || y < 0 || y >= n) return null
        val wx = wrapX(x, z)
        val key = cacheKey(layer, z, wx, y)
        memoryCache.get(key)?.let { return it }

        if (inFlight.putIfAbsent(key, true) != null) return null
        scope.launch {
            try {
                val bmp = loadFromDisk(key) ?: fetchAndCache(layer, z, wx, y, key)
                if (bmp != null) {
                    memoryCache.put(key, bmp)
                    _tileVersion.value = _tileVersion.value + 1L
                }
            } finally {
                inFlight.remove(key)
            }
        }
        return null
    }

    private fun diskFile(key: String): File? {
        val root = diskCacheDir ?: return null
        return File(root, "$key.png")
    }

    private fun loadFromDisk(key: String): Bitmap? {
        val file = diskFile(key) ?: return null
        if (!file.exists() || file.length() == 0L) return null
        return runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
    }

    private fun fetchAndCache(layer: MapLayer, z: Int, x: Int, y: Int, key: String): Bitmap? {
        val urls = if (layer == MapLayer.TOPO) {
            listOf(layer.tileUrl(z, x, y), MapLayer.OSM.tileUrl(z, x, y))
        } else {
            listOf(layer.tileUrl(z, x, y))
        }
        for (url in urls) {
            val bytes = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.bytes() else null
                }
            }.getOrNull() ?: continue
            val bmp = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
                ?: continue
            diskFile(key)?.let { file ->
                runCatching {
                    file.parentFile?.mkdirs()
                    file.writeBytes(bytes)
                }
            }
            return bmp
        }
        return null
    }
}
