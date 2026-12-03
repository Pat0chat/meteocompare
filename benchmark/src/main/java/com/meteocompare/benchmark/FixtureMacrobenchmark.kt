package com.meteocompare.benchmark

import android.content.Intent
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.regex.Pattern
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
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

    @Test fun openCityDetail() = measure("home", "city_card_perf0") {
        // Tap the upper part of the expanded card, away from inner controls.
        val bounds = checkNotNull(device.findObject(By.res("city_card_perf0"))).visibleBounds
        device.click(bounds.centerX(), bounds.top + minOf(bounds.height() / 4, 60))
        awaitTag("detail_loaded")
    }

    @Test fun switchHourlyDaily() = measure("timeline", "timeline_mode_selector") {
        clickMode("display_mode_hourly")
        awaitPoint("instant")
        clickMode("display_mode_daily")
        awaitPoint("date")
    }

    @Test fun navigateTenDays() = measure("timeline", "timeline_mode_selector") {
        clickTag("perf_last")
        awaitTag("timeline_point_focused")
    }

    private fun measure(screen: String, ready: String, block: MacrobenchmarkScope.() -> Unit) {
        rule.measureRepeated(packageName = PACKAGE, metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.None(), iterations = 8, setupBlock = {
                pressHome()
                startActivityAndWait(Intent().setClassName(PACKAGE, ACTIVITY)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    .putExtra("screen", screen))
                awaitTag(ready)
                device.waitForIdle()
                if (screen == "timeline") awaitPoint("date")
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

    private fun MacrobenchmarkScope.clickTag(tag: String) {
        awaitTag(tag)
        checkNotNull(device.findObject(By.res(tag))).click()
    }

    private companion object {
        const val PACKAGE = "com.meteocompare.app"
        const val ACTIVITY = "com.meteocompare.app.performance.PerformanceActivity"
    }
}
