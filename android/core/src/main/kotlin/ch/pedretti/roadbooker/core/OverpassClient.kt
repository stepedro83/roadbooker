package ch.pedretti.roadbooker.core

import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

fun interface OsmFetcher {
    fun fetchForStage(stage: Stage, config: RoadbookConfig): List<OsmFeature>
}

object NullOsmFetcher : OsmFetcher {
    override fun fetchForStage(stage: Stage, config: RoadbookConfig): List<OsmFeature> = emptyList()
}

class OverpassClient(
    private val cacheDir: File,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build(),
) : OsmFetcher {

    private fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun executeCached(url: String, cacheFile: File, query: String): String? {
        if (cacheFile.exists()) {
            val cached = runCatching { cacheFile.readText(Charsets.UTF_8) }.getOrNull()
            if (!cached.isNullOrBlank()) return cached
        }
        val body = FormBody.Builder().add("data", query).build()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "roadbooker-android/0.1 (FIM rally roadbook app)")
            .post(body)
            .build()
        return try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val text = resp.body?.string() ?: return null
                if (!text.contains("\"elements\"")) return null
                runCatching {
                    cacheDir.mkdirs()
                    cacheFile.writeText(text, Charsets.UTF_8)
                }
                text
            }
        } catch (_: Exception) {
            null
        }
    }

    override fun fetchForStage(stage: Stage, config: RoadbookConfig): List<OsmFeature> {
        if (stage.points.isEmpty()) return emptyList()
        val minLat = stage.points.minOf { it.lat }
        val maxLat = stage.points.maxOf { it.lat }
        val minLon = stage.points.minOf { it.lon }
        val maxLon = stage.points.maxOf { it.lon }
        val marginLat = maxOf((maxLat - minLat) * config.osmBboxMarginRatio, 0.0005)
        val marginLon = maxOf((maxLon - minLon) * config.osmBboxMarginRatio, 0.0005)
        val bMinLat = minLat - marginLat
        val bMaxLat = maxLat + marginLat
        val bMinLon = minLon - marginLon
        val bMaxLon = maxLon + marginLon
        val area = (bMaxLon - bMinLon) * (bMaxLat - bMinLat)

        return if (area > 0.01) {
            fetchCorridor(stage, config)
        } else {
            fetchBbox(bMinLon, bMinLat, bMaxLon, bMaxLat, config)
        }
    }

    private fun fetchBbox(
        minLon: Double,
        minLat: Double,
        maxLon: Double,
        maxLat: Double,
        config: RoadbookConfig,
    ): List<OsmFeature> {
        val b = String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", minLat, minLon, maxLat, maxLon)
        val roadKey = sha256("${config.overpassUrl}|bbox|$b")
        val roadQuery =
            "[out:json][timeout:${config.overpassTimeoutSec}];(" +
                "way[\"highway\"]($b);node(w);" +
                "node[\"barrier\"~\"gate|cattle_grid|lift_gate\"]($b);" +
                "node[\"ford\"=\"yes\"]($b);" +
                ");out body;"
        val roadJson = executeCached(config.overpassUrl, File(cacheDir, "$roadKey.json"), roadQuery)
            ?: return emptyList()
        val out = OsmGraph.extractOsmGraph(roadJson).toMutableList()

        val lmKey = sha256("${config.overpassUrl}|lm_bbox|$b")
        val lmQuery = buildLandmarksBboxQuery(b)
        executeCached(config.overpassUrl, File(cacheDir, "landmarks_$lmKey.json"), lmQuery)?.let {
            out.addAll(OsmGraph.extractOsmGraph(it))
        }
        return out
    }

    private fun fetchCorridor(stage: Stage, config: RoadbookConfig): List<OsmFeature> {
        val pts = stage.points
        val maxSamples = 120
        val sampled = if (pts.size > maxSamples) {
            val step = (pts.size - 1).toDouble() / (maxSamples - 1)
            (0 until maxSamples).map { (it * step).roundToInt() }.distinct().map { pts[it] }
        } else {
            pts
        }
        val coords = sampled.joinToString(",") {
            String.format(Locale.US, "%.5f,%.5f", it.lat, it.lon)
        }
        val roadKey = sha256("${config.overpassUrl}|corridor|250|$coords")
        val roadQuery =
            "[out:json][timeout:${maxOf(25L, config.overpassTimeoutSec)}];(" +
                "way[\"highway\"](around:250,$coords);node(w);" +
                "node[\"barrier\"~\"gate|cattle_grid|lift_gate\"](around:150,$coords);" +
                "node[\"ford\"=\"yes\"](around:150,$coords);" +
                ");out body;"
        val roadJson = executeCached(config.overpassUrl, File(cacheDir, "$roadKey.json"), roadQuery)
            ?: return emptyList()
        val out = OsmGraph.extractOsmGraph(roadJson).toMutableList()

        val lmKey = sha256("${config.overpassUrl}|lm_corridor|$coords")
        val lmQuery = buildLandmarksCorridorQuery(coords)
        executeCached(config.overpassUrl, File(cacheDir, "landmarks_$lmKey.json"), lmQuery)?.let {
            out.addAll(OsmGraph.extractOsmGraph(it))
        }
        return out
    }

    private fun buildLandmarksBboxQuery(b: String): String =
        "[out:json][timeout:25];(" +
            "nwr[\"building\"]($b);" +
            "nwr[\"natural\"~\"tree|wood|water|peak|cliff|spring|rock|bare_rock\"]($b);" +
            "nwr[\"landuse\"~\"forest|quarry|cemetery\"]($b);" +
            "nwr[\"waterway\"~\"river|stream|canal\"]($b);" +
            "nwr[\"power\"~\"line|minor_line|tower\"]($b);" +
            "nwr[\"railway\"~\"rail|narrow_gauge\"]($b);" +
            "nwr[\"barrier\"~\"gate|lift_gate|cattle_grid|fence|wall\"]($b);" +
            "nwr[\"ford\"=\"yes\"]($b);" +
            "nwr[\"amenity\"~\"fuel|place_of_worship|drinking_water|shelter\"]($b);" +
            "nwr[\"historic\"~\"ruins|monument|memorial|bunker|castle\"]($b);" +
            "nwr[\"tourism\"~\"camp_site|alpine_hut|viewpoint\"]($b);" +
            "node[\"place\"~\"village|hamlet|town\"]($b);" +
            ");out center qt;"

    private fun buildLandmarksCorridorQuery(coords: String): String =
        "[out:json][timeout:30];(" +
            "nwr[\"building\"](around:120,$coords);" +
            "nwr[\"natural\"~\"tree|wood|water|peak|cliff|spring|rock|bare_rock\"](around:180,$coords);" +
            "nwr[\"landuse\"~\"forest|quarry|cemetery\"](around:180,$coords);" +
            "nwr[\"waterway\"~\"river|stream|canal\"](around:120,$coords);" +
            "nwr[\"power\"~\"line|minor_line|tower\"](around:150,$coords);" +
            "nwr[\"railway\"~\"rail|narrow_gauge\"](around:150,$coords);" +
            "nwr[\"barrier\"~\"gate|lift_gate|cattle_grid|fence|wall\"](around:120,$coords);" +
            "nwr[\"ford\"=\"yes\"](around:150,$coords);" +
            "nwr[\"amenity\"~\"fuel|place_of_worship|drinking_water|shelter\"](around:250,$coords);" +
            "nwr[\"historic\"~\"ruins|monument|memorial|bunker|castle\"](around:250,$coords);" +
            "nwr[\"tourism\"~\"camp_site|alpine_hut|viewpoint\"](around:250,$coords);" +
            "node[\"place\"~\"village|hamlet|town\"](around:400,$coords);" +
            ");out center qt;"
}
