package com.meteocompare.app

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.notification.PersistentWeatherReceiver
import com.meteocompare.app.notification.persistentCityKey
import com.meteocompare.app.testutil.FakeCityRepository
import com.meteocompare.app.testutil.FakeClimateNormalsRepository
import com.meteocompare.app.testutil.FakeForecastRepository
import com.meteocompare.app.testutil.FakeRadarRepository
import com.meteocompare.app.testutil.FakeUserPreferencesRepository
import com.meteocompare.app.testutil.TestFixtures
import com.meteocompare.app.ui.citydetail.TAG_DETAIL_CITY_TITLE
import com.meteocompare.app.ui.citylist.TAG_CITY_CARD
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Configure preferences before creating the activity, as on a genuine cold start. */
@HiltAndroidTest
class StartupCityNavigationTest {
    @get:Rule(order = 0) val hiltRule = HiltAndroidRule(this)
    @get:Rule(order = 1) val composeRule = createEmptyComposeRule()

    @Inject lateinit var cities: FakeCityRepository
    @Inject lateinit var forecasts: FakeForecastRepository
    @Inject lateinit var preferences: FakeUserPreferencesRepository
    @Inject lateinit var normals: FakeClimateNormalsRepository
    @Inject lateinit var radar: FakeRadarRepository

    @Before
    fun setUp() {
        hiltRule.inject()
        cities.reset()
        forecasts.reset()
        preferences.reset()
        normals.reset()
        radar.reset()
        cities.setFavorites(listOf(TestFixtures.paris, TestFixtures.lyon))
        forecasts.setForecast(TestFixtures.paris)
        forecasts.setForecast(TestFixtures.lyon)
        runBlocking { cities.setStartupCity(TestFixtures.paris.id, true) }
    }

    private fun launchIntent() =
        Intent(InstrumentationRegistry.getInstrumentation().targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun waitForCity(city: City) {
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodes(hasTestTag(TAG_DETAIL_CITY_TITLE) and hasText(city.name))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(TAG_DETAIL_CITY_TITLE).assertTextEquals(city.name)
    }

    @Test
    fun cold_start_opens_default_city_and_recreation_keeps_detail() {
        ActivityScenario.launch<MainActivity>(launchIntent()).use { scenario ->
            waitForCity(TestFixtures.paris)
            scenario.recreate()
            waitForCity(TestFixtures.paris)
            // The phone retains Home under the detail. Tablet layouts already show both panes.
            val home = hasTestTag("$TAG_CITY_CARD${TestFixtures.paris.id}")
            if (composeRule.onAllNodes(home).fetchSemanticsNodes().isEmpty()) {
                scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                composeRule.waitUntil(timeoutMillis = 10_000) {
                    composeRule.onAllNodes(home).fetchSemanticsNodes().isNotEmpty()
                }
                scenario.moveToState(Lifecycle.State.CREATED)
                scenario.moveToState(Lifecycle.State.RESUMED)
                composeRule.onNodeWithTag("$TAG_CITY_CARD${TestFixtures.paris.id}").assertExists()
                composeRule.onNodeWithTag(TAG_DETAIL_CITY_TITLE).assertDoesNotExist()
            }
        }
    }

    @Test
    fun explicit_notification_city_overrides_default() {
        val intent = launchIntent()
            .setAction(PersistentWeatherReceiver.OPEN)
            .setData(Uri.Builder().scheme("meteocompare").authority("persistent-weather")
                .appendPath(persistentCityKey(TestFixtures.lyon.id)).build())
        ActivityScenario.launch<MainActivity>(intent).use {
            waitForCity(TestFixtures.lyon)
        }
    }

    @Test
    fun cleared_default_opens_home_on_phone() {
        runBlocking { cities.setStartupCity(TestFixtures.paris.id, false) }
        ActivityScenario.launch<MainActivity>(launchIntent()).use {
            composeRule.waitUntil(timeoutMillis = 10_000) {
                composeRule.onAllNodes(hasTestTag("$TAG_CITY_CARD${TestFixtures.paris.id}"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
        }
    }
}
