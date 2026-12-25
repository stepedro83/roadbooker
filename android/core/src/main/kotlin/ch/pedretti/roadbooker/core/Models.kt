package ch.pedretti.roadbooker.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class WaypointType(val code: String) {
    WPV("V"),
    WPE("E"),
    WPM("M"),
    WPS("S"),
    WPC("C"),
    WPN("N");

    fun defaultRadii(): Pair<Double, Double> = when (this) {
        WPS -> 800.0 to 90.0
        WPM -> 800.0 to 200.0
        WPE -> 3000.0 to 200.0
        WPV -> 800.0 to 200.0
        WPC -> 800.0 to 300.0
        WPN -> 800.0 to 200.0
    }
}

@Serializable
enum class DangerLevel(val level: Int) {
    NONE(0),
    DANGER_1(1),
    DANGER_2(2),
    DANGER_3(3),
}

@Serializable
enum class TrackSurfaceKind(val wire: String) {
    @SerialName("road")
    ROAD("road"),

    @SerialName("track")
    TRACK("track"),

    @SerialName("off_track")
    OFF_TRACK("off_track"),
}

@Serializable
enum class ElementKind(val wire: String) {
    @SerialName("start")
    START("start"),

    @SerialName("finish")
    FINISH("finish"),

    @SerialName("curve")
    CURVE("curve"),

    @SerialName("hazard")
    HAZARD("hazard"),

    @SerialName("waypoint")
    WAYPOINT("waypoint"),

    @SerialName("speed_zone")
    SPEED_ZONE("speed_zone"),

    @SerialName("cp")
    CP("cp"),

    @SerialName("note")
    NOTE("note"),
}

@Serializable
data class TulipBranch(
    val angleDeg: Double,
    val surfaceKind: TrackSurfaceKind = TrackSurfaceKind.TRACK,
    val isTaken: Boolean = false,
)

@Serializable
data class LandmarkHint(
    val kind: String,
    val side: String = "ON",
    val distM: Double = 0.0,
    val name: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
)

data class RawPoint(
    val lat: Double,
    val lon: Double,
    val ele: Double? = null,
    val speedMps: Double? = null,
    val courseDeg: Double? = null,
)

@Serializable
data class Waypoint(
    val name: String,
    val lat: Double,
    val lon: Double,
    val wpType: WaypointType = WaypointType.WPV,
    val number: String = "",
    val ele: Double? = null,
    val comment: String? = null,
    val openRadiusM: Double? = null,
    val validateRadiusM: Double? = null,
)

data class GpxData(
    val sourceName: String,
    val tracks: List<List<RawPoint>>,
    val waypoints: List<Waypoint>,
    val routes: List<List<RawPoint>>,
)

data class BranchBearing(
    val bearingDeg: Double,
    val surfaceKind: TrackSurfaceKind,
)

data class OsmContext(
    val highway: String? = null,
    val surface: String? = null,
    val name: String? = null,
    val ref: String? = null,
    val hazards: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
    val tracktype: String? = null,
    val maxspeedKph: Int? = null,
    val branchBearings: List<BranchBearing> = emptyList(),
    val landmarks: List<LandmarkHint> = emptyList(),
)

data class TrackPoint(
    val lat: Double,
    val lon: Double,
    val ele: Double? = null,
    val cumKm: Double,
    val segKm: Double,
    val bearingDeg: Double,
    val headingDeltaDeg: Double,
    val surfaceKind: TrackSurfaceKind = TrackSurfaceKind.TRACK,
    val osm: OsmContext? = null,
)

data class Stage(
    val index: Int,
    val name: String,
    val distanceKm: Double,
    val ssKm: Double,
    val points: List<TrackPoint>,
    val waypoints: List<Waypoint> = emptyList(),
    val osmAvailable: Boolean = false,
)

data class RoadbookElement(
    val kind: ElementKind,
    val cumKm: Double,
    val relKm: Double,
    val lat: Double,
    val lon: Double,
    val symbolKey: String,
    val bearingDeg: Int? = null,
    val surfaceKind: TrackSurfaceKind = TrackSurfaceKind.TRACK,
    val danger: DangerLevel = DangerLevel.NONE,
    val waypoint: Waypoint? = null,
    val speedLimitKph: Int? = null,
    val isCp: Boolean = false,
    val annotations: List<String> = emptyList(),
    val tulipBranches: List<TulipBranch> = emptyList(),
    val landmarks: List<LandmarkHint> = emptyList(),
)

@Serializable
data class Bounds(
    val minLat: Double,
    val minLon: Double,
    val maxLat: Double,
    val maxLon: Double,
)

@Serializable
data class StageMeta(
    val index: Int,
    val name: String,
    val distanceKm: Double,
    val distanceDisplay: String,
    val ssKm: Double,
    val ssDisplay: String,
    val osmAvailable: Boolean,
    val bounds: Bounds,
)

@Serializable
data class DigitalTrackPoint(
    val lat: Double,
    val lon: Double,
    val ele: Double? = null,
    val cumKm: Double,
    val bearingDeg: Double,
    val surfaceKind: TrackSurfaceKind,
)

@Serializable
data class DigitalTulip(
    val index: Int,
    val marginal: Int,
    val kind: ElementKind,
    val cumKm: Double,
    val relKm: Double,
    val cumKmDisplay: String,
    val relKmDisplay: String,
    val lat: Double,
    val lon: Double,
    val ele: Double? = null,
    val osmHighway: String? = null,
    val osmSurface: String? = null,
    val osmName: String? = null,
    val osmTracktype: String? = null,
    val bearingDeg: Int? = null,
    val symbolKey: String,
    val surfaceKind: TrackSurfaceKind,
    val danger: Int = 0,
    val isCp: Boolean = false,
    val speedLimitKph: Int? = null,
    val shortNextArrow: Boolean = false,
    val shortPrevHighlight: Boolean = false,
    val annotations: List<String> = emptyList(),
    val waypoint: Waypoint? = null,
    val tulipBranches: List<TulipBranch> = emptyList(),
    val landmarks: List<LandmarkHint> = emptyList(),
)

@Serializable
data class SpeedZone(
    val startKm: Double,
    val endKm: Double,
    val limitKph: Int,
    val startTulip: Int,
    val endTulip: Int,
)

@Serializable
data class StageSummary(
    val index: Int,
    val name: String,
    val distanceKm: Double,
    val points: Int,
)

@Serializable
data class RoadbookBundle(
    val schemaVersion: String = "1.0",
    val stage: StageMeta,
    val track: List<DigitalTrackPoint>,
    val tulips: List<DigitalTulip>,
    val speedZones: List<SpeedZone>,
    val stageLandmarks: List<LandmarkHint> = emptyList(),
    val availableStages: List<StageSummary> = emptyList(),
)

data class RoadbookConfig(
    val useOsm: Boolean = true,
    val osmSearchRadiusM: Double = 500.0,
    val osmBboxMarginRatio: Double = 0.25,
    val simplifyToleranceM: Double = 25.0,
    val turnThresholdDeg: Double = 25.0,
    val simpleTurnThresholdDeg: Double = 75.0,
    val steepGradePct: Double = 12.0,
    val minEventSpacingM: Double = 100.0,
    val shortDistanceRuleM: Double = 300.0,
    val marginalStart: Int = 1,
    val osmJunctionRadiusM: Double = 50.0,
    val osmSnapRadiusM: Double = 120.0,
    val osmLandmarkRadiusM: Double = 180.0,
    val surfaceHysteresisM: Double = 150.0,
    val overpassUrl: String = "https://overpass-api.de/api/interpreter",
    val overpassTimeoutSec: Long = 25L,
)
