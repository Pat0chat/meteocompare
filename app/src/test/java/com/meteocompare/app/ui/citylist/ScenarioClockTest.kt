package com.meteocompare.app.ui.citylist

import com.meteocompare.app.domain.model.ClockFormatPreference
import com.meteocompare.app.domain.model.ScenarioWindow
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScenarioClockTest {
    @Test fun city_timezone_and_clock_preference_are_used() {
        val start = Instant.parse("2026-07-15T00:30:00Z")
        val zone = ZoneId.of("Asia/Kolkata")
        assertEquals("06h–09h", ScenarioClock(start, zone, Locale.FRANCE, ClockFormatPreference.HOUR_24).window(ScenarioWindow(0, 3)))
        assertEquals("6 AM–9 AM", ScenarioClock(start, zone, Locale.US, ClockFormatPreference.HOUR_12).window(ScenarioWindow(0, 3)))
    }

    @Test fun midnight_includes_both_dates() {
        val clock = ScenarioClock(Instant.parse("2026-07-15T20:00:00Z"), ZoneId.of("Europe/Paris"), Locale.FRANCE, ClockFormatPreference.HOUR_24)
        assertEquals("15/07 · 22:00–16/07 · 01:00", clock.window(ScenarioWindow(0, 3)))
    }

    @Test fun fall_back_repeated_hour_is_disambiguated() {
        val clock = ScenarioClock(Instant.parse("2026-10-25T00:00:00Z"), ZoneId.of("Europe/Paris"), Locale.FRANCE, ClockFormatPreference.HOUR_24)
        assertTrue(clock.at(0).contains("+02:00"))
        assertTrue(clock.at(1).contains("+01:00"))
        assertEquals("03h", clock.at(2))
    }

    @Test fun spring_forward_does_not_invent_nonexistent_hour() {
        val clock = ScenarioClock(Instant.parse("2026-03-29T00:00:00Z"), ZoneId.of("Europe/Paris"), Locale.FRANCE, ClockFormatPreference.HOUR_24)
        assertEquals("01h–03h", clock.window(ScenarioWindow(0, 1)))
    }
}
