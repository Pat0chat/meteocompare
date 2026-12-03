package com.meteocompare.app.ui.citylist

import com.meteocompare.app.core.locale.WeatherTimeFormat
import com.meteocompare.app.domain.model.ClockFormatPreference
import com.meteocompare.app.domain.model.SCENARIO_HOUR_COUNT
import com.meteocompare.app.domain.model.ScenarioWindow
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** The scenario uses elapsed-hour offsets, including across civil-day/DST boundaries. */
internal class ScenarioClock(
    private val start: Instant,
    private val zone: ZoneId,
    private val locale: Locale,
    private val preference: ClockFormatPreference
) {
    private val crossesDate = start.atZone(zone).toLocalDate() !=
        start.plusSeconds(SCENARIO_HOUR_COUNT * 3600L).atZone(zone).toLocalDate()

    fun at(offset: Int): String {
        val time = start.plusSeconds(offset * 3600L).atZone(zone)
        val formatter = if (crossesDate) WeatherTimeFormat.shortDateClock(locale, preference)
        else if (time.minute != 0) WeatherTimeFormat.clock(locale, preference)
        else WeatherTimeFormat.hourPadded(locale, preference)
        val text = formatter.format(time)
        // Distinguish both occurrences of a repeated civil hour.
        return if (zone.rules.getValidOffsets(time.toLocalDateTime()).size > 1) "$text (${time.offset})" else text
    }

    fun window(window: ScenarioWindow): String = "${at(window.startOffset)}–${at(window.endOffset)}"
}
