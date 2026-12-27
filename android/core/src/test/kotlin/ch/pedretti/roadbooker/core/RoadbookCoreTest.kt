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

    @Test
    fun mapLinkParserHandlesGeoGoogleNavigationMapsUrlsOsmAndApple() {
        // 1. geo: plain coords
        val g1 = MapLinkParser.parse("geo:45.0715,7.0531")
        assertTrue(g1.hasCoordinates)
        assertEquals(45.0715, g1.lat!!, 1e-4)
        assertEquals(7.0531, g1.lon!!, 1e-4)

        // 2. geo:0,0?q=lat,lon(Label)
        val g2 = MapLinkParser.parse("geo:0,0?q=45.0715,7.0531(Colle+delle+Finestre)")
        assertTrue(g2.hasCoordinates)
        assertEquals(45.0715, g2.lat!!, 1e-4)
        assertEquals(7.0531, g2.lon!!, 1e-4)
        assertEquals("Colle delle Finestre", g2.label)

        // 3. geo:0,0?q=Place (must ignore 0,0 and set query)
        val g3 = MapLinkParser.parse("geo:0,0?q=Colle+delle+Finestre,+Torino")
        assertFalse(g3.hasCoordinates)
        assertEquals("Colle delle Finestre, Torino", g3.query)

        // 4. google.navigation:
        val g4 = MapLinkParser.parse("google.navigation:q=46.013,8.908&mode=d")
        assertTrue(g4.hasCoordinates)
        assertEquals(46.013, g4.lat!!, 1e-4)
        assertEquals(8.908, g4.lon!!, 1e-4)

        // 5. Short share text with maps.app.goo.gl
        val g5 = MapLinkParser.parse("Colle delle Finestre\nhttps://maps.app.goo.gl/AbCdEf12345")
        assertEquals("https://maps.app.goo.gl/AbCdEf12345", g5.shortUrlToExpand)
        assertEquals("Colle delle Finestre", g5.label)

        // 6. Consent redirect unwrap + place !3d/!4d pin preferred over @ viewport
        val inner = "https://www.google.com/maps/place/Colle+delle+Finestre/@45.07,7.05,15z/data=!4m6!3m5!1s0x0:0x0!8m2!3d45.0715!4d7.0531"
        val consent = "https://consent.google.com/m?continue=" + java.net.URLEncoder.encode(inner, "UTF-8")
        val g6 = MapLinkParser.parse(consent)
        assertTrue(g6.hasCoordinates)
        assertEquals(45.0715, g6.lat!!, 1e-4)
        assertEquals(7.0531, g6.lon!!, 1e-4)
        assertEquals("Colle delle Finestre", g6.label)

        // 7. Directions API v1 with destination + waypoints
        val g7 = MapLinkParser.parse("https://www.google.com/maps/dir/?api=1&destination=45.07,7.05&waypoints=45.05,7.01|45.06,7.03")
        assertTrue(g7.hasCoordinates)
        assertEquals(45.07, g7.lat!!, 1e-4)
        assertEquals(7.05, g7.lon!!, 1e-4)
        assertEquals(2, g7.waypoints.size)
        assertEquals(45.05, g7.waypoints[0].first, 1e-4)
        assertEquals(7.03, g7.waypoints[1].second, 1e-4)

        // 8. Directions path-based with !1d=lon !2d=lat
        val g8 = MapLinkParser.parse(
            "https://www.google.com/maps/dir/Torino/Susa/Colle+delle+Finestre/@45.07,7.05,11z/data=!4m14!4m13!1m2!1d7.68!2d45.07!1m2!1d7.05!2d45.13!1m2!1d7.053!2d45.0715"
        )
        assertTrue(g8.hasCoordinates)
        assertEquals(45.0715, g8.lat!!, 1e-4)
        assertEquals(7.053, g8.lon!!, 1e-4)
        assertEquals("Colle delle Finestre", g8.label)
        assertEquals(1, g8.waypoints.size)
        assertEquals(45.13, g8.waypoints[0].first, 1e-4)
        assertEquals(7.05, g8.waypoints[0].second, 1e-4)

        // 9. OSM & Apple Maps
        val g9 = MapLinkParser.parse("https://www.openstreetmap.org/?mlat=46.0040&mlon=8.9510#map=15/46.0040/8.9510")
        assertTrue(g9.hasCoordinates)
        assertEquals(46.0040, g9.lat!!, 1e-4)
        assertEquals(8.9510, g9.lon!!, 1e-4)

        val g10 = MapLinkParser.parse("https://maps.apple.com/?ll=45.9,8.9&q=Monte+Generoso")
        assertTrue(g10.hasCoordinates)
        assertEquals(45.9, g10.lat!!, 1e-4)
        assertEquals(8.9, g10.lon!!, 1e-4)
        assertEquals("Monte Generoso", g10.label)
    }

    @Test
    fun directCapRouteSupportsIntermediateWaypoints() {
        val dest = DestinationCandidate("End", "End Point", 45.08, 7.08)
        val via = listOf(45.04 to 7.04)
        val route = RoutePlanner.buildDirectCapRoute(45.00, 7.00, dest, viaWaypoints = via)
        assertTrue(route.points.size >= 3)
        assertEquals(45.00, route.points.first().lat, 1e-5)
        assertEquals(45.08, route.points.last().lat, 1e-5)
        val hasVia = route.points.any { kotlin.math.abs(it.lat - 45.04) < 0.005 && kotlin.math.abs(it.lon - 7.04) < 0.005 }
        assertTrue(hasVia)
    }

    private fun makeLinearBundle(totalSteps: Int = 20, stepLatDeg: Double = 0.001): RoadbookBundle {
        val track = (0..totalSteps).map { i ->
            val lat = 45.0 + i * stepLatDeg
            DigitalTrackPoint(lat, 10.0, 100.0, haversineKm(45.0, 10.0, lat, 10.0), 0.0, TrackSurfaceKind.TRACK)
        }
        val distKm = track.last().cumKm
        val tulips = listOf(
            DigitalTulip(0, 1, ElementKind.START, 0.0, 0.0, "0,00", "0,00", track[0].lat, 10.0, symbolKey = "DSS", surfaceKind = TrackSurfaceKind.TRACK),
            DigitalTulip(1, 2, ElementKind.CURVE, track[10].cumKm, track[10].cumKm, formatEuropeanKm(track[10].cumKm), formatEuropeanKm(track[10].cumKm), track[10].lat, 10.0, symbolKey = "TURN_RIGHT", surfaceKind = TrackSurfaceKind.TRACK),
            DigitalTulip(2, 3, ElementKind.FINISH, distKm, distKm - track[10].cumKm, formatEuropeanKm(distKm), formatEuropeanKm(distKm - track[10].cumKm), track.last().lat, 10.0, symbolKey = "ASS", surfaceKind = TrackSurfaceKind.TRACK),
        )
        return RoadbookBundle(
            stage = StageMeta(1, "STAGE 1", distKm, formatEuropeanKm(distKm), distKm, formatEuropeanKm(distKm), false, Bounds(45.0, 10.0, track.last().lat, 10.0)),
            track = track,
            tulips = tulips,
            speedZones = emptyList(),
        )
    }

    @Test
    fun gnssOdometerFiltersPoorAccuracyJitterSpikesAndAppliesCalibration() {
        val bundle = makeLinearBundle(totalSteps = 20)
        val eng = RallySimEngine(bundle)
        eng.setMode(DriveMode.LIVE_GPS)
        eng.driftPct = 2.0

        // Seed anchor at start
        eng.onLiveLocation(45.0, 10.0, 0f, 0f, 100.0, false, 1.0, accuracyM = 5f)
        assertEquals(0.0, eng.odoKm, 1e-6)

        // Poor accuracy fix (> 30 m) must NOT add distance
        eng.onLiveLocation(45.0005, 10.0, 10f, 0f, 100.0, true, 1.0, accuracyM = 45f)
        assertEquals(0.0, eng.odoKm, 1e-6)

        // Sub-deadband jitter (~1.5 m at accuracy 6 m -> deadband 4.0 m) must NOT add distance
        eng.onLiveLocation(45.000013, 10.0, 1.0f, 0f, 100.0, true, 1.0, accuracyM = 6f)
        assertEquals(0.0, eng.odoKm, 1e-6)

        // Impossible spike (> 260 km/h in 1 s) re-anchors without adding distance
        eng.onLiveLocation(45.003, 10.0, 15f, 0f, 100.0, true, 1.0, accuracyM = 5f)
        assertEquals(0.0, eng.odoKm, 1e-6)

        // Steady movement (~111 m per step at 10 m/s over 8 s -> ~50 km/h) with !hasSpeed fallback
        val expectedKm = haversineKm(45.003, 10.0, 45.008, 10.0)
        for (i in 4..8) {
            eng.onLiveLocation(45.0 + i * 0.001, 10.0, 0f, 0f, 100.0, true, dtSec = 8.0, accuracyM = 5f, hasSpeed = false)
        }
        assertEquals(expectedKm * 1.02, eng.odoKm, expectedKm * 0.02)
    }

    @Test
    fun offTrackDetectionAndPositionAutoSnap() {
        val bundle = makeLinearBundle(totalSteps = 20)
        val eng = RallySimEngine(bundle)
        eng.setMode(DriveMode.LIVE_GPS)
        eng.positionAutoSnap = true

        // Start near 0 km, manually push ODO way behind
        eng.onLiveLocation(45.0, 10.0, 0f, 0f, 100.0, false, 1.0, accuracyM = 5f)
        eng.adjustOdo(-0.5)

        // Jump along the track past tulip #2 (10 * 0.001 deg = 1.112 km) using valid speed/dt
        val s1 = eng.onLiveLocation(45.0102, 10.0, 12f, 0f, 100.0, true, dtSec = 5.0, accuracyM = 5f)
        assertFalse(s1.isOffTrack)
        assertEquals(1, s1.activeTulipIdx)

        // Move ~80 m east off track (at lat 45 deg, 0.00102 lon ~ 80 m)
        val sOff = eng.onLiveLocation(45.0102, 10.00102, 10f, 90f, 100.0, true, dtSec = 8.0, accuracyM = 5f)
        assertTrue(sOff.isOffTrack)
        assertTrue(sOff.offTrackMeters > 60.0)
        assertNotNull(sOff.returnToTrackBearingDeg)
        assertNotNull(sOff.nearestTrackLat)
        assertNotNull(sOff.nearestTrackLon)
        assertTrue(eng.drainAudioCues().contains(AudioCue.OFF_TRACK))

        // Move back within 20 m -> clears off-track
        val sBack = eng.onLiveLocation(45.0102, 10.00018, 10f, 270f, 100.0, true, dtSec = 8.0, accuracyM = 5f)
        assertFalse(sBack.isOffTrack)
    }

    @Test
    fun dualModeSnapFimVsMap() {
        val bundle = makeLinearBundle(totalSteps = 20)
        val t1Km = bundle.tulips[1].cumKm // ~1.112 km
        val eng = RallySimEngine(bundle)
        eng.setMode(DriveMode.LIVE_GPS)
        eng.onLiveLocation(45.0, 10.0, 0f, 0f, 100.0, false, 1.0, accuracyM = 5f)

        // 1. FIM mode with autoScroll ON: ODO = t1Km - 0.05 -> snaps FORWARD to nearest tulip #2
        eng.adjustOdo(t1Km - 0.05)
        val fimRes = eng.snapOdoFim()
        assertNotNull(fimRes)
        assertEquals("FIM", fimRes!!.mode)
        assertEquals(2, fimRes.tulipMarginal)
        assertEquals(t1Km, eng.odoKm, 1e-6)
        assertEquals(t1Km, eng.trueKm, 1e-6)
        assertEquals(0.0, eng.partialKm, 1e-6)
        assertTrue(eng.autoScroll)

        // 2. FIM mode after manual scroll: snaps to manually selected tulip #3 and re-enables autoScroll
        eng.scrollTulip(1)
        assertFalse(eng.autoScroll)
        val fimMan = eng.snapOdoFim()
        assertEquals(3, fimMan!!.tulipMarginal)
        assertEquals(bundle.stage.distanceKm, eng.odoKm, 1e-6)
        assertTrue(eng.autoScroll)

        // 3. Map mode: GPS sits near 45.012 (~1.334 km), ODO wrongly at 0.10 -> snaps to GPS track progress
        eng.reset()
        eng.setMode(DriveMode.LIVE_GPS)
        eng.onLiveLocation(45.012, 10.0, 10f, 0f, 100.0, true, 1.0, accuracyM = 5f)
        eng.adjustOdo(-eng.odoKm + 0.10)
        val mapRes = eng.snapToGpsPosition()
        assertNotNull(mapRes)
        assertEquals("MAP", mapRes!!.mode)
        val expectedGpsKm = haversineKm(45.0, 10.0, 45.012, 10.0)
        assertEquals(expectedGpsKm, eng.odoKm, 0.01)
        assertEquals(expectedGpsKm, eng.trueKm, 0.01)
        assertEquals(1, eng.activeTulipIdx)
        assertEquals(expectedGpsKm - t1Km, eng.partialKm, 0.01)
        assertTrue(eng.autoScroll)
    }
}
