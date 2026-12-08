package com.meteocompare.app.domain.util

import com.meteocompare.app.domain.model.DailyForecast
import com.meteocompare.app.domain.model.ForecastSeries
import com.meteocompare.app.domain.model.HourlyForecast
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.model.WeatherModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

/** Deterministic edge cases; no network, no calibration dressed up as a confidence score. */
class ConditionDecisionEngineTest {
    private val utc = ZoneId.of("UTC")
    private val day = LocalDate.parse("2026-11-13")

    private fun source(
        timestamps: List<Instant>,
        wmo: List<Int?> = emptyList(),
        cloud: List<Int?> = emptyList(),
        precip: List<Double?> = emptyList(),
        temp: List<Double?> = emptyList(),
        dailyWmo: Int? = null
    ) = ForecastSeries(
        WeatherModel.GFS,
        HourlyForecast(timestamps, temp, precip, emptyList(), wmo, cloudCover = cloud),
        DailyForecast(listOf(day), emptyList(), emptyList(), emptyList(), emptyList(),
            weatherCode = listOf(dailyWmo))
    )

    private fun hours(date: LocalDate, zone: ZoneId): List<Instant> {
        val start = date.atStartOfDay(zone).toInstant()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant()
        return generateSequence(start) { it.plusSeconds(3600) }.takeWhile { it < end }.toList()
    }

    @Test fun `WMO takes precedence over contradictory rainfall totals`() {
        val x = source(listOf(Instant.EPOCH), listOf(0), precip = listOf(20.0), temp = listOf(-2.0))
        val result = ConditionDecisionEngine.hourly(x.hourly, 0)
        assertEquals(WeatherCondition.CLEAR, result.condition)
        assertEquals(ConditionStatus.RELIABLE, result.status)
        assertEquals(ConditionOrigin.HOURLY_WMO, result.origin)
        assertEquals(Instant.EPOCH, result.timeWindow?.start)
        assertEquals(ConditionWindowKind.HOURLY, result.timeWindow?.kind)
    }

    @Test fun `numeric fallback handles dry missing and warm measurable amounts without inventing phase`() {
        fun classify(amount: Double?, temperature: Double?) = ConditionDecisionEngine.hourly(
            source(listOf(Instant.EPOCH), precip = listOf(amount), temp = listOf(temperature)).hourly, 0)
        for (amount in listOf(null, 0.0)) {
            val result = classify(amount, 15.0)
            assertEquals(null, result.condition)
            assertEquals(ConditionStatus.UNAVAILABLE, result.status)
        }
        for (amount in listOf(0.3, 2.0, 10.0)) {
            val result = classify(amount, 12.0)
            assertEquals(WeatherCondition.RAIN, result.condition)
            assertEquals(ConditionStatus.ESTIMATED, result.status)
        }
        for (temperature in listOf(null, -2.0)) {
            val result = classify(10.0, temperature)
            assertEquals(null, result.condition)
            assertEquals(ConditionStatus.AMBIGUOUS, result.status)
            assertEquals(true, ConditionReason.PRECIPITATION_PHASE_UNCERTAIN in result.reasons)
        }
    }

    @Test fun `warm rain with missing WMO is explicitly estimated`() {
        val x = source(listOf(Instant.EPOCH), precip = listOf(2.0), temp = listOf(12.0))
        val result = ConditionDecisionEngine.hourly(x.hourly, 0)
        assertEquals(WeatherCondition.RAIN, result.condition)
        assertEquals(ConditionStatus.ESTIMATED, result.status)
        assertEquals(true, ConditionReason.PRECEDING_HOUR_PRECIPITATION in result.reasons)
        assertEquals(Instant.EPOCH.minusSeconds(3600), result.timeWindow?.start)
        assertEquals(Instant.EPOCH, result.timeWindow?.endExclusive)
        assertEquals(ConditionWindowKind.HOURLY_PRECEDING, result.timeWindow?.kind)
    }

    @Test fun `weak probability does not turn an inferred rain scenario into the main icon`() {
        val timestamp = listOf(Instant.EPOCH)
        val hourly = HourlyForecast(
            timestamps = timestamp, temperature2m = listOf(14.0), precipitation = listOf(0.4),
            windSpeed10m = emptyList(), precipitationProbability = listOf(20)
        )
        val result = ConditionDecisionEngine.hourly(hourly, 0)
        assertEquals(null, result.condition)
        assertEquals(ConditionStatus.AMBIGUOUS, result.status)
        assertEquals(listOf(WeatherCondition.RAIN), result.alternatives)
        val withCloud = hourly.copy(cloudCover = listOf(0))
        assertEquals(WeatherCondition.CLEAR, ConditionDecisionEngine.hourly(withCloud, 0).condition)
        val withNative = hourly.copy(weatherCode = listOf(61))
        assertEquals(WeatherCondition.RAIN, ConditionDecisionEngine.hourly(withNative, 0).condition)
    }

    @Test fun `near freezing 2m temperature alone cannot prove snow or rain`() {
        val x = source(listOf(Instant.EPOCH), precip = listOf(2.0), temp = listOf(-1.0), cloud = listOf(5))
        val result = ConditionDecisionEngine.hourly(x.hourly, 0)
        assertEquals(null, result.condition)
        assertEquals(ConditionStatus.AMBIGUOUS, result.status)
        assertEquals(true, WeatherCondition.SNOW in result.alternatives)
        assertEquals(ConditionWindowKind.HOURLY_PRECEDING, result.timeWindow?.kind)
    }

    @Test fun `invalid negative precipitation cannot create a wet event`() {
        val x = source(listOf(Instant.EPOCH), precip = listOf(-2.0), cloud = listOf(25))
        val result = ConditionDecisionEngine.hourly(x.hourly, 0)
        assertEquals(WeatherCondition.MAINLY_CLEAR, result.condition)
        assertEquals(true, ConditionReason.INVALID_PHYSICAL_VALUE in result.reasons)
        assertEquals(ConditionWindowKind.HOURLY, result.timeWindow?.kind)
    }

    @Test fun `unrecognised native WMO is marked and cloud fallback is used`() {
        val x = source(listOf(Instant.EPOCH), wmo = listOf(999), cloud = listOf(100))
        val result = ConditionDecisionEngine.hourly(x.hourly, 0)
        assertEquals(WeatherCondition.OVERCAST, result.condition)
        assertEquals(true, ConditionReason.INVALID_WMO in result.reasons)
    }

    @Test fun `partial cloud layers can only prove fully covered sky`() {
        val t = listOf(Instant.EPOCH)
        val x = source(t).copy(hourly = HourlyForecast(t, emptyList(), emptyList(), emptyList(),
            cloudCoverLow = listOf(95), cloudCoverMid = emptyList(), cloudCoverHigh = listOf(10)))
        val result = ConditionDecisionEngine.hourly(x.hourly, 0)
        assertEquals(WeatherCondition.OVERCAST, result.condition)
        assertEquals(true, ConditionReason.PARTIAL_CLOUD_LAYERS in result.reasons)
    }

    @Test fun `partial cloud layers must not invent clear skies`() {
        val t = listOf(Instant.EPOCH)
        val x = source(t).copy(hourly = HourlyForecast(t, emptyList(), emptyList(), emptyList(),
            cloudCoverLow = listOf(5), cloudCoverMid = emptyList(), cloudCoverHigh = listOf(10)))
        assertEquals(null, ConditionDecisionEngine.hourly(x.hourly, 0).condition)
    }

    @Test fun `a daily leaf with 16 of 24 hours is proven despite eight missing hours`() {
        val t = hours(day, utc)
        val x = source(t, wmo = List(24) { if (it < 16) 0 else null }, dailyWmo = 95)
        val result = ConditionDecisionEngine.period(x, day, utc)
        assertEquals(WeatherCondition.CLEAR, result.condition)
        assertEquals(ConditionOrigin.HOURLY_DOMINANT, result.origin)
        assertEquals(true, ConditionReason.IRREVERSIBLE_MAJORITY in result.reasons)
    }

    @Test fun `short severe storm is tracked separately from dominant clear sky`() {
        val t = hours(day, utc)
        val x = source(t, wmo = List(24) { if (it == 14) 95 else 0 }, dailyWmo = 95)
        val result = ConditionDecisionEngine.period(x, day, utc)
        assertEquals(WeatherCondition.CLEAR, result.condition)
        assertEquals(WeatherCondition.THUNDERSTORM, result.notablePhenomenon)
    }

    @Test fun `twelve hours dry twelve hours wet remain ambiguous`() {
        val t = hours(day, utc)
        val x = source(t + t.last().plusSeconds(3600), wmo = List(25) { if (it <= 12) 0 else 61 })
        val result = ConditionDecisionEngine.period(x, day, utc)
        assertEquals(null, result.condition)
        assertEquals(ConditionStatus.AMBIGUOUS, result.status)
        assertEquals(true, ConditionReason.NO_DOMINANT_CONDITION in result.reasons)
    }

    @Test fun `absent daily date does not hide a demonstrable hourly majority`() {
        val t = hours(day, utc)
        val x = source(t, wmo = List(24) { 0 }).copy(daily = DailyForecast(
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList()))
        assertEquals(WeatherCondition.CLEAR, ConditionDecisionEngine.period(x, day, utc).condition)
    }

    @Test fun `missing next sunrise is explained instead of inventing a night`() {
        val x = source(hours(day, utc), wmo = List(24) { 0 })
        val solar = ForecastSolarWindow(Instant.parse("2026-11-13T07:00:00Z"),
            Instant.parse("2026-11-13T17:00:00Z"))
        val result = ConditionDecisionEngine.period(x, day, utc, DailyConditionPeriod.NIGHT, solar)
        assertEquals(ConditionStatus.UNAVAILABLE, result.status)
        assertEquals(true, ConditionReason.MISSING_FOLLOWING_SUNRISE in result.reasons)
    }

    @Test fun `DST spring actual 23 hours are used rather than a nominal 24`() {
        val d = LocalDate.parse("2026-03-29")
        val zone = ZoneId.of("Europe/Paris")
        val t = hours(d, zone)
        assertEquals(23, t.size)
        val x = source(t, wmo = List(23) { if (it < 12) 0 else null })
        val result = ConditionDecisionEngine.period(x, d, zone)
        assertEquals(WeatherCondition.CLEAR, result.condition)
        assertEquals(true, ConditionReason.IRREVERSIBLE_MAJORITY in result.reasons)
    }

    @Test fun `DST autumn actual 25 hours are used rather than a nominal 24`() {
        val d = LocalDate.parse("2026-10-25")
        val zone = ZoneId.of("Europe/Paris")
        val t = hours(d, zone)
        assertEquals(25, t.size)
        val x = source(t, wmo = List(25) { if (it < 12) 0 else null })
        val result = ConditionDecisionEngine.period(x, d, zone)
        assertEquals(null, result.condition)
    }

    @Test fun `duplicates at one instant do not multiply the majority`() {
        val t = hours(day, utc)
        val x = source(t + t.last().plusSeconds(3600) + List(25) { t[0] }, wmo = List(25) { if (it <= 12) 0 else 61 } + List(25) { 0 })
        val result = ConditionDecisionEngine.period(x, day, utc)
        assertEquals(null, result.condition)
        assertEquals(1.0, result.coverage, 1e-9)
    }

    @Test fun `three cloud observations do not create a representative daily icon`() {
        val hours = listOf(9L, 13L, 17L).map {
            day.atStartOfDay(utc).toInstant().plusSeconds(it * 3600L)
        }
        val result = ConditionDecisionEngine.period(
            source(hours, cloud = List(3) { 60 }), day, utc)
        assertEquals(null, result.condition)
        assertEquals(ConditionStatus.INCOMPLETE, result.status)
        assertEquals(3.0 / 24.0, result.coverage, 1e-9)
    }

    @Test fun `daily numerical metrics alone do not manufacture a condition`() {
        val result = ConditionDecisionEngine.period(source(emptyList()), day, utc)
        assertEquals(null, result.condition)
        assertEquals(ConditionStatus.UNAVAILABLE, result.status)
        assertEquals(0.0, result.coverage, 1e-9)
    }

    @Test fun `daily severe maximum fallback is tagged as maximum not dominance`() {
        val x = source(emptyList(), dailyWmo = 95)
        val result = ConditionDecisionEngine.period(x, day, utc)
        assertEquals(WeatherCondition.THUNDERSTORM, result.condition)
        assertEquals(ConditionOrigin.DAILY_WMO_MAXIMUM, result.origin)
        assertEquals(true, ConditionReason.DAILY_WMO_IS_MAXIMUM in result.reasons)
    }

    @Test fun `incomplete night with definite majority uses duration not daily severe maximum`() {
        val start = Instant.parse("2026-11-13T17:30:00Z")
        val end = Instant.parse("2026-11-14T07:30:00Z")
        val t = (0..13).map { Instant.parse("2026-11-13T17:00:00Z").plusSeconds(it * 3600L) }
        val x = source(t, wmo = List(14) { if (it < 11) 0 else null }, dailyWmo = 95)
        val result = ConditionDecisionEngine.periodBetween(x, start, end)
        assertEquals(WeatherCondition.CLEAR, result.condition)
        assertEquals(true, result.coverage > 0.5)
    }
    @Test fun `hourly evidence preserves fractional UTC offset timestamps`() {
        val instant = Instant.parse("2026-11-13T09:30:00Z") // 15:00 in Asia/Kolkata
        val code = ConditionDecisionEngine.hourly(source(listOf(instant), wmo = listOf(0)).hourly, 0)
        val rain = ConditionDecisionEngine.hourly(source(
            listOf(instant), precip = listOf(2.0), temp = listOf(12.0)
        ).hourly, 0)
        assertEquals(instant, code.timeWindow?.start)
        assertEquals(Instant.parse("2026-11-13T08:30:00Z"), rain.timeWindow?.start)
        assertEquals(instant, rain.timeWindow?.endExclusive)
    }

    @Test fun `hourly rain evidence crosses midnight without truncating UTC`() {
        val instant = Instant.parse("2026-11-13T00:00:00Z")
        val decision = ConditionDecisionEngine.hourly(source(
            listOf(instant), precip = listOf(2.0), temp = listOf(8.0)
        ).hourly, 0)
        assertEquals(Instant.parse("2026-11-12T23:00:00Z"), decision.timeWindow?.start)
        assertEquals(instant, decision.timeWindow?.endExclusive)
    }

    @Test fun `hourly condition exposes represented hour even when unavailable`() {
        val instant = Instant.parse("2026-11-13T08:00:00Z")
        val valid = ConditionDecisionEngine.hourly(source(listOf(instant), wmo = listOf(0)).hourly, 0)
        assertEquals(instant, valid.timeWindow?.start)
        assertEquals(instant.plusSeconds(3600), valid.timeWindow?.endExclusive)
        assertEquals(ConditionWindowKind.HOURLY, valid.timeWindow?.kind)
        val absent = ConditionDecisionEngine.hourly(source(listOf(instant)).hourly, 0)
        assertEquals(ConditionStatus.UNAVAILABLE, absent.status)
        assertEquals(valid.timeWindow, absent.timeWindow)
        assertEquals(null, ConditionDecisionEngine.hourly(source(emptyList()).hourly, 0).timeWindow)
    }

    @Test fun `full day window uses real 23 or 25 hour UTC duration`() {
        val zone = ZoneId.of("Europe/Paris")
        for ((date, expectedHours) in listOf("2026-03-29" to 23L, "2026-10-25" to 25L)) {
            val localDate = LocalDate.parse(date)
            val expectedStart = localDate.atStartOfDay(zone).toInstant()
            val expectedEnd = localDate.plusDays(1).atStartOfDay(zone).toInstant()
            val result = ConditionDecisionEngine.period(source(emptyList()), localDate, zone)
            assertEquals(expectedStart, result.timeWindow?.start)
            assertEquals(expectedEnd, result.timeWindow?.endExclusive)
            assertEquals(zone, result.timeWindow?.zone)
            assertEquals(expectedHours, java.time.Duration.between(expectedStart, expectedEnd).toHours())
        }
    }

    @Test fun `night window displays sunset until following sunrise even with missing hours`() {
        val zone = ZoneId.of("Europe/Paris")
        val start = Instant.parse("2026-11-13T16:42:00Z")
        val end = Instant.parse("2026-11-14T06:57:00Z")
        val current = ForecastSolarWindow(Instant.parse("2026-11-13T06:48:00Z"), start)
        val following = ForecastSolarWindow(end, Instant.parse("2026-11-14T16:40:00Z"))
        val result = ConditionDecisionEngine.period(source(emptyList()), day, zone,
            DailyConditionPeriod.NIGHT, current, following)
        assertEquals(start, result.timeWindow?.start)
        assertEquals(end, result.timeWindow?.endExclusive)
        assertEquals(ConditionWindowKind.PERIOD, result.timeWindow?.kind)
        assertEquals(zone, result.timeWindow?.zone)
        assertEquals(ConditionStatus.UNAVAILABLE, result.status)
    }

    @Test fun `rain ending at midnight belongs to the previous civil day`() {
        val midnight = Instant.parse("2026-11-14T00:00:00Z")
        val x = source(listOf(midnight), precip = listOf(2.0), temp = listOf(12.0))
        val previous = ConditionDecisionEngine.periodBetween(x, midnight.minusSeconds(3600), midnight)
        val following = ConditionDecisionEngine.periodBetween(x, midnight, midnight.plusSeconds(3600))
        assertEquals(WeatherCondition.RAIN, previous.condition)
        assertEquals(1.0, previous.coverage, 1e-9)
        assertEquals(null, following.condition)
        assertEquals(0.0, following.coverage, 1e-9)
    }

    @Test fun `wet WMO at H describes preceding hour`() {
        val instant = Instant.parse("2026-11-13T15:00:00Z")
        val x = source(listOf(instant), wmo = listOf(61), precip = listOf(2.0), temp = listOf(12.0))
        val previous = ConditionDecisionEngine.periodBetween(x, instant.minusSeconds(3600), instant)
        val following = ConditionDecisionEngine.periodBetween(x, instant, instant.plusSeconds(3600))
        assertEquals(WeatherCondition.RAIN, previous.condition)
        assertEquals(null, following.condition)
    }

    @Test fun `rain at H overlaps solar sunrise only for its preceding minutes`() {
        val h = Instant.parse("2026-11-13T07:00:00Z")
        val x = source(listOf(h), precip = listOf(2.0), temp = listOf(12.0))
        val afterSunrise = ConditionDecisionEngine.periodBetween(x,
            h.minusSeconds(1800), h.plusSeconds(1800))
        assertEquals(0.5, afterSunrise.coverage, 1e-9)
        val onlyAfterRain = ConditionDecisionEngine.periodBetween(x,h,h.plusSeconds(1800))
        assertEquals(null, onlyAfterRain.condition)
        assertEquals(0.0, onlyAfterRain.coverage, 1e-9)
    }

    @Test fun `half hour offset precipitation period is not UTC truncated`() {
        val h = Instant.parse("2026-11-13T09:30:00Z") // 15:00 Asia/Kolkata
        val x = source(listOf(h), precip = listOf(2.0), temp = listOf(12.0))
        val halfBefore = ConditionDecisionEngine.periodBetween(x,
            h.minusSeconds(1800), h)
        val halfAfter = ConditionDecisionEngine.periodBetween(x,h,h.plusSeconds(1800))
        assertEquals(WeatherCondition.RAIN, halfBefore.condition)
        assertEquals(1.0, halfBefore.coverage, 1e-9)
        assertEquals(0.0, halfAfter.coverage, 1e-9)
    }

    @Test fun `autumn repeated UTC hours are distinct for precipitation classification`() {
        val date = LocalDate.parse("2026-10-25")
        val zone = ZoneId.of("Europe/Paris")
        val start = date.atStartOfDay(zone).toInstant()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant()
        val times = generateSequence(start.plusSeconds(3600)) { it.plusSeconds(3600) }
            .takeWhile { !it.isAfter(end) }.toList()
        assertEquals(25, times.size)
        val x = source(times, precip = List(times.size) { 2.0 }, temp = List(times.size) { 12.0 })
        val result = ConditionDecisionEngine.periodBetween(x,start,end)
        assertEquals(WeatherCondition.RAIN,result.condition)
        assertEquals(1.0,result.coverage,1e-9)
    }

}
