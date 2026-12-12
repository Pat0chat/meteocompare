package com.meteocompare.benchmark

import android.content.Intent
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.Metric
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.regex.Pattern
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import androidx.test.uiautomator.UiObject2
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FixtureMacrobenchmark {
    @get:Rule val rule = MacrobenchmarkRule()

    @Test fun populatedHomeScroll() = measure("home", "city_card_perf0") {
        repeat(5) {
            device.swipe(device.displayWidth / 2, device.displayHeight * 4 / 5,
                device.displayWidth / 2, device.displayHeight / 3, 15)
            device.waitForIdle()
        }
        check(device.findObject(By.res("city_card_perf0")) == null) { "Home did not scroll away from first city" }
    }

    @OptIn(ExperimentalMetricApi::class)
    @Test fun openCityDetail() = measure("home", "city_card_perf0",
        metrics = listOf(TraceSectionMetric("mcDetailOpenToDraw", mode = TraceSectionMetric.Mode.Sum))) {
        // Tap the upper part of the expanded card, away from inner controls.
        val bounds = checkNotNull(device.findObject(By.res("city_card_perf0"))).visibleBounds
        device.click(bounds.centerX(), bounds.top + minOf(bounds.height() / 4, 60))
        awaitTag("detail_loaded")
        check(device.findObject(By.res("city_card_perf0")) == null) { "Home still visible" }
        // The benchmark-only activity closes the trace after drawing the actual detail.
        awaitTag("perf_detail_drawn")
    }

    @Test fun switchHourlyDaily() = measure("timeline", "timeline_mode_selector") {
        clickMode("display_mode_hourly")
        awaitPoint("instant")
        clickMode("display_mode_daily")
        awaitPoint("date")
    }

    @Test fun navigateTenDays() = measure("timeline", "timeline_mode_selector") {
        val button = dayTenButton()
        val targetDate = checkNotNull(button.contentDescription).removePrefix("perf_day10:")
        val targetTag = "timeline_point_date:$targetDate"
        check(device.findObject(By.res(targetTag)) == null) { "Day 10 already visible before navigation" }
        button.click()
        // The highlight tag is temporary (1.8 s). Wait for the persistent
        // date-specific tag after the animation/highlight instead.
        awaitTag(targetTag)
        device.waitForIdle()
    }

    @Test fun openHistoricalDay() = measure("history", "history_show_past") {
        check(device.findObject(By.res("history_verification_dialog")) == null)
        checkNotNull(device.findObject(By.res("history_show_past"))).click()
        val selector = By.res(Pattern.compile("history_day_.*"))
        check(device.wait(Until.hasObject(selector), 15_000)) { "Missing previous day" }
        checkNotNull(device.findObject(selector)).click()
        awaitTag("history_verification_dialog")
        device.waitForIdle()
    }

    @Test fun heterogeneousHome25() = measure("home_mixed25", "city_card_perf0") {
        scrollMixedHome()
    }

    @Test fun heterogeneousHome50() = measure("home_mixed50", "city_card_perf0") {
        scrollMixedHome()
    }

    @Test fun switchHourlyDailyWithEvents() = measure("timeline_events", "timeline_mode_selector") {
        clickMode("display_mode_hourly")
        awaitPoint("instant")
        awaitTag("timeline_event_marker")
        clickMode("display_mode_daily")
        awaitPoint("date")
        awaitTag("timeline_event_marker")
    }

    @Test fun navigateTenDaysWithEvents() = measure("timeline_events", "timeline_mode_selector") {
        val button = dayTenButton()
        val targetDate = checkNotNull(button.contentDescription).removePrefix("perf_day10:")
        val targetTag = "timeline_point_date:$targetDate"
        check(device.findObject(By.res(targetTag)) == null) { "Day 10 already visible" }
        button.click()
        awaitTag(targetTag)
        awaitTag("timeline_event_marker")
        device.waitForIdle()
    }

    @Test fun switchChronoAndRanges() = measure("timeline_events", "timeline_layout_selector") {
        clickMode("timeline_layout_chrono")
        awaitTag("timeline_chrono_view")
        // Daily ranges toggle is below the chart; the fixture provides vertical scrolling.
        scrollToTag("timeline_daily_ranges_toggle")
        val toggle = checkNotNull(device.findObject(By.res("timeline_daily_ranges_toggle")))
        check(!toggle.isChecked) { "Daily ranges already enabled" }
        toggle.click()
        check(device.wait(Until.hasObject(By.res("timeline_daily_ranges_toggle").checked(true)), 15_000)) {
            "Daily ranges did not enable"
        }
        scrollToTag("timeline_layout_selector", backwards = true)
        clickMode("timeline_layout_columns")
        awaitPoint("date")
    }

    @Test fun realDetailSwitchRange() = measure("detail_extended", "detail_loaded") {
        // The real LoadedView starts hourly; its own state and event selection are used.
        clickMode("display_mode_daily")
        awaitPoint("date")
        clickMode("display_mode_hourly")
        awaitPoint("instant")
    }

    private fun MacrobenchmarkScope.scrollMixedHome() {
        repeat(5) {
            device.swipe(device.displayWidth / 2, device.displayHeight * 4 / 5,
                device.displayWidth / 2, device.displayHeight / 3, 15)
            device.waitForIdle()
        }
        check(device.findObject(By.res("city_card_perf0")) == null) { "Home did not scroll" }
        check(device.findObject(By.res(Pattern.compile("city_card_perf[0-9]+"))) != null) { "No city visible" }
    }

    private fun MacrobenchmarkScope.scrollToTag(tag: String, backwards: Boolean = false) {
        repeat(12) {
            if (device.hasObject(By.res(tag))) return
            val top = device.displayHeight / 4
            val bottom = device.displayHeight * 3 / 4
            device.swipe(device.displayWidth / 2, if (backwards) top else bottom,
                device.displayWidth / 2, if (backwards) bottom else top, 18)
            device.waitForIdle()
        }
        awaitTag(tag)
    }

    private fun measure(screen: String, ready: String, metrics: List<Metric> = listOf(FrameTimingMetric()),
        block: MacrobenchmarkScope.() -> Unit) {
        rule.measureRepeated(packageName = PACKAGE, metrics = metrics,
            compilationMode = CompilationMode.None(), iterations = 8, setupBlock = {
                pressHome()
                startActivityAndWait(Intent().setClassName(PACKAGE, ACTIVITY)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    .putExtra("screen", screen))
                awaitTag(ready)
                device.waitForIdle()
                if (screen == "timeline" || screen == "timeline_events") {
                    awaitPoint("date")
                    dayTenButton()
                }
                if (screen == "detail_extended") {
                    scrollToTag("timeline_mode_selector")
                    awaitPoint("instant")
                }
            }, measureBlock = block)
    }

    private fun MacrobenchmarkScope.awaitTag(tag: String) {
        check(device.wait(Until.hasObject(By.res(tag)), 15_000)) { "Missing UI state: $tag" }
    }

    private fun MacrobenchmarkScope.awaitPoint(kind: String) {
        check(device.wait(Until.hasObject(By.res(Pattern.compile("timeline_point_$kind:.*"))), 15_000)) {
            "No visible $kind point"
        }
    }

    private fun MacrobenchmarkScope.clickMode(resource: String) {
        val resources = InstrumentationRegistry.getInstrumentation().context.createPackageContext(PACKAGE, 0).resources
        val label = resources.getString(resources.getIdentifier(resource, "string", PACKAGE))
        val selector = By.text(label)
        check(device.wait(Until.hasObject(selector), 15_000)) { "Missing mode: $label" }
        checkNotNull(device.findObject(selector)).click()
    }

    private fun MacrobenchmarkScope.dayTenButton(): UiObject2 {
        return checkNotNull(device.wait(Until.findObject(By.desc(Pattern.compile("perf_day10:[0-9]{4}-[0-9]{2}-[0-9]{2}"))), 15_000)) {
            "Missing visible day-10 control (check fixture window insets and accessibility)"
        }
    }

    private companion object {
        const val PACKAGE = "com.meteocompare.app"
        const val ACTIVITY = "com.meteocompare.app.performance.PerformanceActivity"
    }
}
