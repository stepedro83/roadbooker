package ch.pedretti.roadbooker.auto

import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.navigation.model.Maneuver
import androidx.car.app.navigation.model.NavigationTemplate
import ch.pedretti.roadbooker.core.Bounds
import ch.pedretti.roadbooker.core.DigitalTulip
import ch.pedretti.roadbooker.core.DriveMode
import ch.pedretti.roadbooker.core.ElementKind
import ch.pedretti.roadbooker.core.RallySnapshot
import ch.pedretti.roadbooker.core.RoadbookBundle
import ch.pedretti.roadbooker.core.StageMeta
import ch.pedretti.roadbooker.core.StageState
import ch.pedretti.roadbooker.core.TrackSurfaceKind
import ch.pedretti.roadbooker.core.TulipBranch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class CarTemplateValidationTest {

    @Test
    fun navigationTemplateWithIconOnlyMapActionStripBuildsCleanly() {
        val primaryStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.APP_ICON)
                    .setOnClickListener {}
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.APP_ICON)
                    .setOnClickListener {}
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.APP_ICON)
                    .setTitle("Map")
                    .setOnClickListener {}
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.APP_ICON)
                    .setTitle("Menu")
                    .setOnClickListener {}
                    .build()
            )
            .build()

        val icoStrip = ActionStrip.Builder()
            .addAction(Action.Builder().setIcon(CarIcon.APP_ICON).setOnClickListener {}.build())
            .addAction(Action.Builder().setIcon(CarIcon.APP_ICON).setOnClickListener {}.build())
            .addAction(Action.Builder().setIcon(CarIcon.APP_ICON).setOnClickListener {}.build())
            .addAction(Action.Builder().setIcon(CarIcon.APP_ICON).setOnClickListener {}.build())
            .build()

        val template = NavigationTemplate.Builder()
            .setActionStrip(primaryStrip)
            .setMapActionStrip(icoStrip)
            .build()

        assertNotNull(template)
    }

    @Test(expected = IllegalArgumentException::class)
    fun mapActionStripWithCustomTitleFailsConstraintValidation() {
        val primaryStrip = ActionStrip.Builder()
            .addAction(Action.Builder().setTitle("Menu").setOnClickListener {}.build())
            .build()

        val invalidIcoStrip = ActionStrip.Builder()
            .addAction(Action.Builder().setTitle("SNAP").setOnClickListener {}.build())
            .build()

        NavigationTemplate.Builder()
            .setActionStrip(primaryStrip)
            .setMapActionStrip(invalidIcoStrip)
            .build()
    }

    @Test
    fun searchTemplateForAutoRoutingBuildsCleanly() {
        val tpl = androidx.car.app.model.SearchTemplate.Builder(
            object : androidx.car.app.model.SearchTemplate.SearchCallback {}
        )
            .setHeaderAction(Action.BACK)
            .setSearchHint("Destination or lat, lon")
            .setItemList(androidx.car.app.model.ItemList.Builder().build())
            .build()
        assertNotNull(tpl)
    }

    @Test
    fun carHudTripBuilderMapsManeuversAndBuildsValidTrip() {
        val dss = DigitalTulip(0, 1, ElementKind.START, 0.0, 0.0, "0,00", "0,00", 46.0, 8.9, symbolKey = "DSS", surfaceKind = TrackSurfaceKind.TRACK)
        val hairpin = DigitalTulip(1, 2, ElementKind.CURVE, 0.6, 0.6, "0,60", "0,60", 46.01, 8.91, symbolKey = "HAIRPIN_LEFT", surfaceKind = TrackSurfaceKind.TRACK)
        val branchRight = DigitalTulip(
            2, 3, ElementKind.CURVE, 1.8, 1.2, "1,80", "1,20", 46.02, 8.92,
            symbolKey = "STRAIGHT",
            surfaceKind = TrackSurfaceKind.ROAD,
            tulipBranches = listOf(
                TulipBranch(0.0, TrackSurfaceKind.TRACK, false),
                TulipBranch(90.0, TrackSurfaceKind.ROAD, true),
            ),
            osmName = "Via Monte",
            annotations = listOf("GRV"),
        )
        val ass = DigitalTulip(3, 4, ElementKind.FINISH, 3.0, 1.2, "3,00", "1,20", 46.03, 8.93, symbolKey = "ASS", surfaceKind = TrackSurfaceKind.ROAD)

        assertEquals(Maneuver.TYPE_DEPART, CarHudTripBuilder.maneuverTypeFor(dss))
        assertEquals(Maneuver.TYPE_U_TURN_LEFT, CarHudTripBuilder.maneuverTypeFor(hairpin))
        assertEquals(Maneuver.TYPE_TURN_NORMAL_RIGHT, CarHudTripBuilder.maneuverTypeFor(branchRight))
        assertEquals(Maneuver.TYPE_DESTINATION, CarHudTripBuilder.maneuverTypeFor(ass))

        val bundle = RoadbookBundle(
            stage = StageMeta(1, "STAGE 1", 3.0, "3,00", 3.0, "3,00", true, Bounds(46.0, 8.9, 46.03, 8.93)),
            track = emptyList(),
            tulips = listOf(dss, hairpin, branchRight, ass),
            speedZones = emptyList(),
        )
        val snap = RallySnapshot(
            lat = 46.015,
            lon = 8.915,
            ele = 650.0,
            trueKm = 1.0,
            odoKm = 1.0,
            partialKm = 0.4,
            speedKph = 45.0,
            capDeg = 228,
            mode = DriveMode.LIVE_GPS,
            running = true,
            stageState = StageState.RUNNING,
            elapsedSec = 80.0,
            penaltySec = 0.0,
            activeTulipIdx = 2,
            autoScroll = true,
            activeSpeedZone = null,
            openWaypoint = null,
            waypoints = emptyList(),
            events = emptyList(),
        )
        val trip = CarHudTripBuilder.buildTrip(bundle, snap, CarIcon.APP_ICON)
        assertNotNull(trip)
        assertEquals(1, trip!!.steps.size)
        assertEquals(1, trip.destinations.size)
    }
}
