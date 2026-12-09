package com.meteocompare.app.notification

import android.app.Notification
import android.os.SystemClock
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.Log
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.meteocompare.app.R
import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.domain.model.ClockFormatPreference
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.util.ConditionDecision
import com.meteocompare.app.domain.util.ConditionOrigin
import com.meteocompare.app.domain.util.ConditionStatus
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PersistentWeatherNotificationTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val start = Instant.parse("2026-12-09T08:00:00Z")
    private val clear = ConditionDecision(WeatherCondition.CLEAR, ConditionStatus.RELIABLE, ConditionOrigin.MODEL_CONSENSUS, coverage = 1.0)
    private val snapshot = PersistentWeatherSnapshot("Paris", "Europe/Paris", start, 8.0, 5.0,
        clear, 15, 4.0, 11.0, 12.0, 87,
        List(6) { PersistentWeatherHour(start.plusSeconds(it * 3600L), 8.0 + it, clear, it, false) })
    private val settings = PersistentWeatherSettings().withCity("paris", true)
    private fun build(key: String = "paris", options: PersistentWeatherSettings = settings): Notification =
        PersistentWeatherNotifier(context).build(key, snapshot, options, WeatherUnits(), ClockFormatPreference.HOUR_24)

    @Test fun ongoingSilentPrivateAndIndependentActions() {
        val a = build()
        val b = build("miami")
        assertTrue(a.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertTrue(a.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertEquals(0, a.flags and Notification.FLAG_AUTO_CANCEL)
        assertEquals(Notification.VISIBILITY_PRIVATE, a.visibility)
        assertEquals(2, a.actions.size)
        assertNotEquals(a.contentIntent, b.contentIntent)
        assertNotEquals(a.deleteIntent, b.deleteIntent)
        assertNotEquals(a.actions[0].actionIntent, b.actions[0].actionIntent)
        assertEquals(a.contentIntent, build().contentIntent)
        assertEquals(PersistentWeatherNotifier.CHANNEL, a.channelId)
        assertNotEquals(PersistentWeatherStore.tag("paris"), PersistentWeatherStore.tag("miami"))
        assertEquals("current", persistentCityKey("current:977:47"))
    }

    @Suppress("DEPRECATION") // platform RemoteViews used intentionally to check the actual expanded layout
    @Test fun sixHoursAndOptionalSections() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val full = checkNotNull(build().bigContentView).apply(context, FrameLayout(context))
            assertEquals(View.VISIBLE, full.findViewById<View>(R.id.persistent_weather_hour_row_0).visibility)
            assertEquals(View.VISIBLE, full.findViewById<View>(R.id.persistent_weather_hour_row_1).visibility)
            assertTrue(full.findViewById<TextView>(R.id.persistent_weather_hour_5).text.toString().contains("14:00"))
            val compact = checkNotNull(build(options = settings.copy(hourly = false, convergence = false, temperatureIcon = false)).bigContentView).apply(context, FrameLayout(context))
            assertEquals(View.GONE, compact.findViewById<View>(R.id.persistent_weather_hour_row_0).visibility)
            assertEquals(View.GONE, compact.findViewById<View>(R.id.persistent_weather_hour_row_1).visibility)
        }
    }

    @Suppress("DEPRECATION") // platform RemoteViews used intentionally to check the actual expanded layout
    @Test fun expandedValuesAreSeparatedAndSemanticColorsFollowTheForecast() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val full = checkNotNull(build().bigContentView).apply(context, FrameLayout(context))
            fun field(id: Int) = full.findViewById<TextView>(id)
            assertEquals("Paris", field(R.id.persistent_weather_expanded_title).text.toString())
            assertEquals("8°", field(R.id.persistent_weather_expanded_temperature).text.toString())
            assertTrue(field(R.id.persistent_weather_expanded_temperature).textSize > field(R.id.persistent_weather_expanded_title).textSize)
            assertEquals("4°", field(R.id.persistent_weather_min).text.toString())
            assertEquals("11°", field(R.id.persistent_weather_max).text.toString())
            assertEquals("87%", field(R.id.persistent_weather_convergence).text.toString())
            assertEquals(ContextCompat.getColor(context, R.color.notification_text_convergence_high), field(R.id.persistent_weather_convergence).currentTextColor)
            assertEquals("15%", field(R.id.persistent_weather_probability).text.toString())
            assertEquals("0%", field(R.id.persistent_weather_probability_0).text.toString())
            assertEquals("5%", field(R.id.persistent_weather_probability_5).text.toString())
            assertNotEquals(field(R.id.persistent_weather_probability_0).currentTextColor, field(R.id.persistent_weather_probability_5).currentTextColor)
            assertNotEquals(field(R.id.persistent_weather_min).currentTextColor, field(R.id.persistent_weather_max).currentTextColor)
            assertTrue(field(R.id.persistent_weather_freshness).text.isNotBlank())
            val disabled = checkNotNull(build(options = settings.copy(convergence = false)).bigContentView).apply(context, FrameLayout(context))
            assertEquals(View.GONE, disabled.findViewById<View>(R.id.persistent_weather_convergence_group).visibility)
        }
        assertEquals(R.color.notification_text_convergence_high, PersistentWeatherNotifier.convergenceColorRes(80))
        assertEquals(R.color.notification_text_convergence_medium, PersistentWeatherNotifier.convergenceColorRes(79))
        assertEquals(R.color.notification_text_convergence_medium, PersistentWeatherNotifier.convergenceColorRes(50))
        assertEquals(R.color.notification_text_low_confidence, PersistentWeatherNotifier.convergenceColorRes(49))
    }

    @Suppress("DEPRECATION")
    @Test fun weatherAccentUsesThePublicConditionAndNightPalette() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val notifier = PersistentWeatherNotifier(context)
            val rain = ConditionDecision(WeatherCondition.RAIN, ConditionStatus.RELIABLE, ConditionOrigin.MODEL_CONSENSUS, coverage = 1.0)
            for ((forecast, expectedAccent, expectedText) in listOf(
                Triple(snapshot, R.color.notification_accent_sunny, R.color.notification_text_weather),
                Triple(snapshot.copy(isNight = true), R.color.notification_accent_default, R.color.notification_text_info),
                Triple(snapshot.copy(current = rain), R.color.notification_accent_rain, R.color.notification_text_precipitation)
            )) {
                val notification = notifier.build("paris", forecast, settings, WeatherUnits(), ClockFormatPreference.HOUR_24)
                assertEquals(ContextCompat.getColor(context, expectedAccent), notification.color)
                val full = checkNotNull(notification.bigContentView).apply(context, FrameLayout(context))
                val headline = full.findViewById<TextView>(R.id.persistent_weather_expanded_condition).text as Spanned
                assertTrue(headline.getSpans(0, headline.length, ForegroundColorSpan::class.java)
                    .any { it.foregroundColor == ContextCompat.getColor(context, expectedText) })
            }
        }
    }

    @Suppress("DEPRECATION")
    @Test fun missingMetricsStayHiddenAndTwelveHourLabelsStayCompact() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val notifier = PersistentWeatherNotifier(context)
            val unavailable = notifier.build("paris", PersistentWeatherSnapshot("Paris"), settings, WeatherUnits(), ClockFormatPreference.HOUR_24)
            val empty = checkNotNull(unavailable.bigContentView).apply(context, FrameLayout(context))
            for (id in listOf(R.id.persistent_weather_current_metrics, R.id.persistent_weather_daily_metrics,
                R.id.persistent_weather_hour_row_0, R.id.persistent_weather_hour_row_1)) {
                assertEquals(View.GONE, empty.findViewById<View>(id).visibility)
            }
            assertEquals("—", empty.findViewById<TextView>(R.id.persistent_weather_expanded_temperature).text.toString())
            val twelve = notifier.build("paris", snapshot, settings, WeatherUnits(), ClockFormatPreference.HOUR_12)
            val full = checkNotNull(twelve.bigContentView).apply(context, FrameLayout(context))
            assertEquals("2 PM", full.findViewById<TextView>(R.id.persistent_weather_hour_5).text.toString())
            assertTrue(full.findViewById<View>(R.id.persistent_weather_cell_5).contentDescription.toString().contains("2:00 PM"))
        }
    }

    @Suppress("DEPRECATION")
    @Test fun expandedGridUsesFullContentWidthAndEqualTilesWithoutSystemLargeIcon() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val notification = build()
            // A system large icon reserves an end column outside our RemoteViews.
            assertNull(notification.getLargeIcon())
            val configuration = android.content.res.Configuration(context.resources.configuration).apply { fontScale = 1f }
            val display = context.createConfigurationContext(configuration)
            for (widthDp in listOf(280, 340)) {
                val full = checkNotNull(notification.bigContentView).apply(display, FrameLayout(display))
                val width = (widthDp * display.resources.displayMetrics.density).toInt()
                full.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                full.layout(0, 0, full.measuredWidth, full.measuredHeight)
                assertEquals(View.VISIBLE, full.findViewById<View>(R.id.persistent_weather_current_icon).visibility)
                val rows = listOf(R.id.persistent_weather_current_metrics, R.id.persistent_weather_daily_metrics,
                    R.id.persistent_weather_hour_row_0, R.id.persistent_weather_hour_row_1)
                for (id in rows) {
                    val row = full.findViewById<android.widget.LinearLayout>(id)
                    assertEquals(width, row.width)
                    assertEquals(3, row.childCount)
                    val tiles = (0 until row.childCount).map { row.getChildAt(it) }
                    assertTrue(tiles.maxOf { it.width } - tiles.minOf { it.width } <= 1)
                    assertEquals(1, tiles.map { it.height }.distinct().size)
                    assertTrue(tiles.all { it.width > 0 && it.height > 0 })
                }
                assertTrue(full.findViewById<View>(R.id.persistent_weather_cell_5).bottom > 0)
                fun field(id: Int) = full.findViewById<TextView>(id)
                assertEquals(field(R.id.persistent_weather_min).textSize, field(R.id.persistent_weather_probability_5).textSize, 0.01f)
                assertEquals(field(R.id.persistent_weather_wind_label).textSize, field(R.id.persistent_weather_hour_5).textSize, 0.01f)
                for (id in listOf(R.id.persistent_weather_wind, R.id.persistent_weather_convergence_label,
                    R.id.persistent_weather_hour_5, R.id.persistent_weather_temperature_5, R.id.persistent_weather_probability_5)) {
                    val textLayout = checkNotNull(field(id).layout)
                    assertEquals(0, textLayout.getEllipsisCount(0))
                }
            }
        }
    }

    @Test fun dynamicTemperatureIconIsMonochromeAndBounded() {
        for (value in listOf(-35, 0, 8, 105)) {
            val bitmap = PersistentWeatherNotifier.temperatureBitmap(value)
            assertEquals(72, bitmap.width)
            assertEquals(72, bitmap.height)
            assertEquals(0, bitmap.getPixel(0, 0))
            assertTrue((0 until bitmap.width).any { x -> (0 until bitmap.height).any { y -> bitmap.getPixel(x, y) ushr 24 != 0 } })
        }
    }

    /** Local rendering benchmark, without posting notifications or network traffic. No emulator-specific SLA. */
    @Test fun notificationRenderingBenchmark() {
        val notifier = PersistentWeatherNotifier(context)
        val units = WeatherUnits()
        for (hourly in listOf(false, true)) {
            val options = settings.copy(hourly = hourly)
            repeat(10) { notifier.build("paris", snapshot, options, units, ClockFormatPreference.HOUR_24) }
            val nanos = List(40) {
                val before = SystemClock.elapsedRealtimeNanos()
                notifier.build("paris", snapshot, options, units, ClockFormatPreference.HOUR_24)
                SystemClock.elapsedRealtimeNanos() - before
            }.sorted()
            Log.i("MeteoCompare/Notif", "PERSISTENT_WEATHER_RENDER hourly=$hourly n=${nanos.size} p50_ns=${nanos[nanos.size / 2]} p95_ns=${nanos[37]}")
            assertTrue(nanos.first() > 0)
        }
    }
}
