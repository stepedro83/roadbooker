package ch.pedretti.roadbooker.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RoadbookCoreTest {

    @Test
    fun sphericalMathAndFormatting() {
        val d = haversineKm(45.0, 10.0, 46.0, 10.0)
        assertEquals(111.195, d, 0.5)
        assertEquals(90.0, bearingDeg(0.0, 0.0, 0.0, 1.0), 0.2)
        assertEquals(20.0, headingDeltaDeg(350.0, 10.0), 1e-6)
        assertEquals(-20.0, headingDeltaDeg(10.0, 350.0), 1e-6)
        assertEquals("12,30", formatEuropeanKm(12.3))
        assertEquals("02:05", formatTimeMMSS(125.0))
    }

    @Test
    fun parsesRealTest1Gpx() {
        val gpxFile = listOf(
            File("/workspace/test/test1.gpx"),
            File("../test/test1.gpx"),
            File("test/test1.gpx"),
        ).firstOrNull { it.exists() }
        assertNotNull("test/test1.gpx should exist", gpxFile)
        val data = GpxParser.parse(gpxFile!!.readBytes(), gpxFile.name)
        assertEquals(1, data.tracks.size)
        assertEquals(551, data.tracks[0].size)
        assertEquals(0, data.waypoints.size)

        val stages = normalizeTracks(data)
        assertEquals(0.96, stages[0].distanceKm, 0.1)

        val bundle = RoadbookAnalyzer.buildBundle(stages, 1, NullOsmFetcher, RoadbookConfig(useOsm = false))
        assertEquals(1, bundle.availableStages.size)
        assertTrue(bundle.tulips.size >= 2)
        assertTrue(bundle.tulips.size < 551)
        assertEquals("DSS", bundle.tulips.first().symbolKey)
        assertEquals("ASS", bundle.tulips.last().symbolKey)
    }

    @Test
    fun osmGraphExtractsJunctionsLandmarksAndElasticSnapping() {
        val overpassJson = """
            {
              "elements": [
                {"type":"node","id":1,"lat":45.000,"lon":10.000},
                {"type":"node","id":2,"lat":45.002,"lon":10.000},
                {"type":"node","id":3,"lat":45.004,"lon":10.000},
                {"type":"node","id":4,"lat":45.002,"lon":10.002},
                {"type":"node","id":5,"lat":45.002,"lon":9.9994,"tags":{"building":"yes"}},
                {"type":"way","id":6,"center":{"lat":45.002,"lon":10.0007},"tags":{"landuse":"forest"}},
                {"type":"way","id":100,"nodes":[1,2,3],"tags":{"highway":"track","tracktype":"grade5"}},
                {"type":"way","id":101,"nodes":[2,4],"tags":{"highway":"residential","name":"Via Roma"}}
              ]
            }
        """.trimIndent()

        val features = OsmGraph.extractOsmGraph(overpassJson)
        val junctions = features.filter { it.isJunction }
        assertEquals(1, junctions.size)
        assertEquals(3, junctions[0].branchBearings.size)
        val lmKinds = features.filter { it.isLandmark }.mapNotNull { it.landmarkKind }.toSet()
        assertTrue("BUILDING" in lmKinds)
        assertTrue("FOREST" in lmKinds)

        // Stage turning right at the junction (45.002, 10.000) -> (45.002, 10.002)
        val rawPts = listOf(
            RawPoint(45.000, 10.000, 100.0),
            RawPoint(45.001, 10.000, 100.0),
            RawPoint(45.002, 10.000, 100.0),
            RawPoint(45.002, 10.001, 100.0),
            RawPoint(45.002, 10.002, 100.0),
        )
        val stage = normalizeTracks(GpxData("syn", listOf(rawPts), emptyList(), emptyList()))[0]
        val enriched = OsmGraph.enrichStage(stage, features, RoadbookConfig())
        assertTrue(enriched.osmAvailable)
        assertTrue(enriched.points.any { it.surfaceKind == TrackSurfaceKind.ROAD })

        val els = RoadbookAnalyzer.classifyStage(enriched, RoadbookConfig())
        val withLms = els.filter { it.landmarks.isNotEmpty() }
        assertTrue(withLms.isNotEmpty())
        assertTrue(withLms.any { el -> el.landmarks.any { it.side == "L" || it.side == "R" } })
    }

    @Test
    fun gentleNonJunctionBendSuppressedButSharpAndJunctionKept() {
        val gentle = listOf(
            RawPoint(45.000, 10.000),
            RawPoint(45.002, 10.000),
            RawPoint(45.004, 10.0023),
        )
        val stageGentle = normalizeTracks(GpxData("g", listOf(gentle), emptyList(), emptyList()))[0]
        val elsGentle = RoadbookAnalyzer.classifyStage(stageGentle, RoadbookConfig())
        assertEquals(2, elsGentle.size)

        val sharp = listOf(
            RawPoint(45.000, 10.000),
            RawPoint(45.002, 10.000),
            RawPoint(45.002, 10.002),
        )
        val stageSharp = normalizeTracks(GpxData("s", listOf(sharp), emptyList(), emptyList()))[0]
        val elsSharp = RoadbookAnalyzer.classifyStage(stageSharp, RoadbookConfig())
        assertEquals(3, elsSharp.size)
        assertEquals("TURN_RIGHT", elsSharp[1].symbolKey)
    }

    @Test
    fun simEngineReplayLiveGpsWaypointAndSpeedZone() {
        val track = (0..20).map { i ->
            val lat = 45.0 + i * 0.001
            DigitalTrackPoint(lat, 10.0, 100.0, haversineKm(45.0, 10.0, lat, 10.0), 0.0, TrackSurfaceKind.TRACK)
        }
        val distKm = track.last().cumKm
        val wpTulip = DigitalTulip(
            index = 1,
            marginal = 2,
            kind = ElementKind.WAYPOINT,
            cumKm = track[10].cumKm,
            relKm = track[10].cumKm,
            cumKmDisplay = formatEuropeanKm(track[10].cumKm),
            relKmDisplay = formatEuropeanKm(track[10].cumKm),
            lat = track[10].lat,
            lon = 10.0,
            symbolKey = "STRAIGHT",
            surfaceKind = TrackSurfaceKind.TRACK,
            waypoint = Waypoint("WPM 1", track[10].lat, 10.0, WaypointType.WPM, "1", openRadiusM = 800.0, validateRadiusM = 200.0),
        )
        val bundle = RoadbookBundle(
            stage = StageMeta(1, "STAGE 1", distKm, formatEuropeanKm(distKm), distKm, formatEuropeanKm(distKm), false, Bounds(45.0, 10.0, 45.02, 10.0)),
            track = track,
            tulips = listOf(
                DigitalTulip(0, 1, ElementKind.START, 0.0, 0.0, "0,00", "0,00", 45.0, 10.0, symbolKey = "DSS", surfaceKind = TrackSurfaceKind.TRACK),
                wpTulip,
                DigitalTulip(2, 3, ElementKind.FINISH, distKm, distKm - track[10].cumKm, formatEuropeanKm(distKm), "1,11", track.last().lat, 10.0, symbolKey = "ASS", surfaceKind = TrackSurfaceKind.TRACK),
            ),
            speedZones = listOf(SpeedZone(0.4, 0.8, 30, 0, 1)),
        )

        val eng = RallySimEngine(bundle)
        eng.targetSpeedKph = 60.0
        eng.timeScale = 10.0
        eng.play()
        var sawOpen = false
        var sawValidated = false
        repeat(35) {
            val s = eng.tick(0.5)
            if (s.waypoints[0].status == WaypointStatus.OPEN) sawOpen = true
            if (s.waypoints[0].status == WaypointStatus.VALIDATED) sawValidated = true
        }
        assertTrue(sawOpen)
        assertTrue(sawValidated)
        assertTrue(eng.penaltySec >= 10.0)

        // Live GPS stationary drift filter (< 2 km/h freezes distance)
        eng.reset()
        eng.setMode(DriveMode.LIVE_GPS)
        eng.onLiveLocation(45.0, 10.0, 0.2f, 0f, 100.0, false, 1.0)
        val s2 = eng.onLiveLocation(45.0002, 10.0, 0.3f, 0f, 100.0, false, 1.0)
        assertEquals(0.0, s2.odoKm, 1e-9)
        assertFalse(s2.running)
    }

    @Test
    fun parsesGpxWithUtf8BomAndWithoutNamespace() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1">
              <wpt lat="45.001" lon="10.001"><name>WPM 1</name></wpt>
              <trk><trkseg>
                <trkpt lat="45.000" lon="10.000"><ele>100</ele></trkpt>
                <trkpt lat="45.002" lon="10.002"><ele>110</ele></trkpt>
              </trkseg></trk>
            </gpx>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val parsed = GpxParser.parse(bom + xml, "bom.gpx")
        assertEquals(1, parsed.tracks.size)
        assertEquals(2, parsed.tracks[0].size)
        assertEquals(1, parsed.waypoints.size)
        assertEquals("WPM 1", parsed.waypoints[0].name)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsGpxWithDoctypeDeclaration() {
        val malicious = """
            <?xml version="1.0"?>
            <!DOCTYPE gpx [<!ENTITY xxe "bad">]>
            <gpx><trk><trkseg><trkpt lat="45.0" lon="10.0"/></trkseg></trk></gpx>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        GpxParser.parse(malicious, "doctype.gpx")
    }

    @Test
    fun routePlannerDecodesValhallaOsrmNominatimAndDirectCapRoundTrip() {
        // Coordinates parsing
        val c1 = RoutePlanner.parseCoordinatesOrNull("46.0130, 8.9080")
        assertNotNull(c1)
        assertEquals(46.013, c1!!.lat, 1e-4)
        assertEquals(8.908, c1.lon, 1e-4)
        assertEquals(null, RoutePlanner.parseCoordinatesOrNull("Lugano"))

        // Nominatim JSON
        val nomJson = """[{"lat":"46.0040","lon":"8.9510","name":"Lugano","display_name":"Lugano, Ticino, Switzerland"}]"""
        val cands = RoutePlanner.parseNominatimJson(nomJson, 46.013, 8.908)
        assertEquals(1, cands.size)
        assertEquals("Lugano", cands[0].shortName)
        assertTrue((cands[0].distanceKm ?: 0.0) > 2.0)

        // Polyline6 decode (real Valhalla snippet from Bioggio -> Lugano)
        val polyPts = RoutePlanner.decodePolyline6("iilwvAqxu~OmBpB{AtAmErDwEnE")
        assertTrue(polyPts.size >= 4)
        assertEquals(46.013, polyPts[0].lat, 0.01)
        assertEquals(8.908, polyPts[0].lon, 0.01)

        // Valhalla JSON parse
        val valJson = """{"trip":{"summary":{"length":6.48},"legs":[{"shape":"iilwvAqxu~OmBpB{AtAmErDwEnE"}]}}"""
        val valRoute = RoutePlanner.parseValhallaJson(valJson, RouteProfile.ENDURO_TRAIL, cands[0])
        assertEquals(6.48, valRoute.distanceKm, 1e-2)
        assertEquals("Valhalla", valRoute.provider)

        // OSRM JSON parse
        val osrmJson = """{"code":"Ok","routes":[{"distance":6954.2,"geometry":{"coordinates":[[8.908,46.013],[8.920,46.010],[8.951,46.004]]}}]}"""
        val osrmRoute = RoutePlanner.parseOsrmJson(osrmJson, RouteProfile.FAST_ROAD, cands[0])
        assertEquals(3, osrmRoute.points.size)
        assertEquals(6.9542, osrmRoute.distanceKm, 1e-3)

        // Direct CAP offline route -> GPX XML -> GpxParser round-trip
        val direct = RoutePlanner.buildDirectCapRoute(46.013, 8.908, cands[0])
        assertTrue(direct.points.size >= 3)
        val gpxBytes = RoutePlanner.toGpxXml(direct)
        val parsed = GpxParser.parse(gpxBytes, "route.gpx")
        assertEquals(1, parsed.tracks.size)
        assertEquals(direct.points.size, parsed.tracks[0].size)
        assertEquals(1, parsed.waypoints.size)
        assertEquals(WaypointType.WPE, parsed.waypoints[0].wpType)
    }
}
