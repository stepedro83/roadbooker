package ch.pedretti.roadbooker.data

import android.content.Context
import ch.pedretti.roadbooker.core.GpxParser
import ch.pedretti.roadbooker.core.NullOsmFetcher
import ch.pedretti.roadbooker.core.OverpassClient
import ch.pedretti.roadbooker.core.RoadbookAnalyzer
import ch.pedretti.roadbooker.core.RoadbookBundle
import ch.pedretti.roadbooker.core.RoadbookConfig
import ch.pedretti.roadbooker.core.normalizeTracks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

data class StoredRoadbook(
    val id: String,
    val displayName: String,
    val stageCount: Int,
    val osmEnriched: Boolean,
)

class RoadbookRepository(context: Context) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val rootDir = File(context.filesDir, "roadbooks").apply { mkdirs() }
    private val osmCacheDir = File(context.filesDir, "osm_cache").apply { mkdirs() }
    private val overpassClient = OverpassClient(cacheDir = osmCacheDir)

    private fun safeId(name: String): String =
        name.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .ifEmpty { "roadbook-${System.currentTimeMillis()}" }

    private fun folderFor(id: String): File = File(rootDir, id).apply { mkdirs() }

    fun listRoadbooks(): List<StoredRoadbook> {
        val dirs = rootDir.listFiles()?.filter { it.isDirectory && File(it, "source.gpx").exists() } ?: return emptyList()
        return dirs.sortedByDescending { it.lastModified() }.mapNotNull { dir ->
            val stage1File = File(dir, "stage-1.json")
            val bundle = runCatching {
                json.decodeFromString(RoadbookBundle.serializer(), stage1File.readText())
            }.getOrNull() ?: return@mapNotNull null
            StoredRoadbook(
                id = dir.name,
                displayName = File(dir, "name.txt").takeIf { it.exists() }?.readText()?.trim() ?: dir.name,
                stageCount = bundle.availableStages.size.coerceAtLeast(1),
                osmEnriched = bundle.stage.osmAvailable,
            )
        }
    }

    suspend fun importGpx(
        displayName: String,
        xmlBytes: ByteArray,
        useOsm: Boolean = true,
    ): Pair<String, RoadbookBundle> = withContext(Dispatchers.IO) {
        val id = safeId(displayName.removeSuffix(".gpx"))
        val dir = folderFor(id)
        File(dir, "source.gpx").writeBytes(xmlBytes)
        File(dir, "name.txt").writeText(displayName)

        val gpxData = GpxParser.parse(xmlBytes, displayName)
        val stages = normalizeTracks(gpxData)
        val config = RoadbookConfig(useOsm = useOsm)
        val fetcher = if (useOsm) overpassClient else NullOsmFetcher

        val firstBundle = RoadbookAnalyzer.buildBundle(stages, 1, fetcher, config)
        File(dir, "stage-1.json").writeText(json.encodeToString(firstBundle))
        id to firstBundle
    }

    suspend fun loadStage(
        id: String,
        stageIndex: Int,
        forceRefreshOsm: Boolean = false,
        useOsm: Boolean = true,
    ): RoadbookBundle = withContext(Dispatchers.IO) {
        val dir = folderFor(id)
        val stageFile = File(dir, "stage-$stageIndex.json")
        if (!forceRefreshOsm && stageFile.exists()) {
            return@withContext json.decodeFromString(RoadbookBundle.serializer(), stageFile.readText())
        }
        val gpxBytes = File(dir, "source.gpx").readBytes()
        val gpxData = GpxParser.parse(gpxBytes, id)
        val stages = normalizeTracks(gpxData)
        val config = RoadbookConfig(useOsm = useOsm)
        val fetcher = if (useOsm) overpassClient else NullOsmFetcher
        val bundle = RoadbookAnalyzer.buildBundle(stages, stageIndex, fetcher, config)
        stageFile.writeText(json.encodeToString(bundle))
        bundle
    }
}
