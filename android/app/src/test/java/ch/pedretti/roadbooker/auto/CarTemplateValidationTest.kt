package ch.pedretti.roadbooker.auto

import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.navigation.model.NavigationTemplate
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
}
