package com.meteocompare.app.domain.usecase

import com.meteocompare.app.domain.model.*
import com.meteocompare.app.domain.util.*
import com.meteocompare.app.ui.citydetail.DisplayMode
import com.meteocompare.app.ui.citydetail.buildSimplifiedTimeline
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

/** Actual forecast snapshot, not an observation or synthetic expected forecast.
 * Only non-target numeric outputs are frozen from the original export. */
class ParisForecastReplayTest {
    private val now = Instant.parse("2026-12-08T07:23:45.496707Z")
    private val date = LocalDate.parse("2026-12-08")
    private val zone = ZoneId.of("Europe/Paris")
    private val fixture = "paris_2026_12_08"
    private fun forecast() = RealForecastReplay.forecast(fixture,
        City("paris-fixture", "Paris", country = "France", latitude = 48.85341,
            longitude = 2.3488, timezone = zone.id), Instant.parse("2026-12-08T07:21:40.495Z"),
        modelOrder = listOf(WeatherModel.ECMWF_AIFS, WeatherModel.ECMWF, WeatherModel.ICON_EU,
            WeatherModel.JMA_GSM, WeatherModel.AROME_FRANCE_HD, WeatherModel.ARPEGE_EUROPE,
            WeatherModel.NCEP_AIGFS, WeatherModel.GFS, WeatherModel.UKMO_GLOBAL))

    @Test fun physicalHorizonsIgnorePaddedDatesSunriseAndLongerProbabilityOnlyRows() {
        val f = forecast(); val scope = f.conditionModelScope
        val limits = mapOf(WeatherModel.AROME_FRANCE_HD to "2026-12-10T07:00:00Z",
            WeatherModel.ARPEGE_EUROPE to "2026-12-12T07:00:00Z",
            WeatherModel.ICON_EU to "2026-12-13T01:00:00Z",
            WeatherModel.UKMO_GLOBAL to "2026-12-14T13:00:00Z")
        for ((model, value) in limits) {
            val end = Instant.parse(value)
            assertEquals(model.name, end, scope.hourlyEndByModel[model])
            assertTrue(model.name, model in scope.at(end.minusSeconds(1)))
            assertFalse(model.name, model in scope.at(end))
            assertFalse(model.name, model in scope.solarAt(end))
        }
        val late = Instant.parse("2026-12-15T12:00:00Z")
        assertEquals(5, scope.at(late).size)
        assertEquals(3, scope.at(late).map(ForecastConsensus::groupFor).distinct().size)
        assertEquals(3, scope.on(LocalDate.parse("2026-12-15")).map(ForecastConsensus::groupFor).distinct().size)
        for (engine in ForecastEngine.entries) {
            val context = ForecastEngineContext(engine)
            val h = ForecastAggregates.currentConditionDecision(f, late, context)
            val timeline = buildSimplifiedTimeline(f, DisplayMode.HOURLY, late, context).first { it.instant == late }
            assertEquals(1.0, h.coverage, 1e-12)
            assertEquals(h.coverage, timeline.conditionDiagnostic?.coverage ?: -1.0, 1e-12)
        }
    }

    @Test fun interiorHolesRemainExpectedButTrailingPaddingDoesNot() {
        val t = (0L..5L).map { now.plusSeconds(it * 3600) }
        val h = HourlyForecast(t, listOf(2.0, null, 3.0, null, Double.NaN, null),
            listOf(null, null, null, 0.1, null, null), emptyList(),
            precipitationProbability = List(6) { 20 }, cloudCover = listOf(100, null, 90, null, null, null))
        val paddedDay = DailyForecast(listOf(date, date.plusDays(1)), listOf(3.0, null),
            listOf(2.0, null), listOf(0.1, null), emptyList())
        val f = CityForecast(City("holes", "Fixture", country = "FR", latitude = 48.8, longitude = 2.3,
            timezone = zone.id), mapOf(WeatherModel.GFS to ForecastSeries(WeatherModel.GFS, h, paddedDay)),
            errors = mapOf(WeatherModel.ECMWF to "missing"), fetchedAt = now)
        val scope = f.conditionModelScope
        assertEquals(t[3], scope.hourlyEndByModel[WeatherModel.GFS])
        assertTrue(WeatherModel.GFS in scope.at(t[1]))
        assertTrue(WeatherModel.GFS in scope.solarAt(t[2]))
        assertFalse(WeatherModel.GFS in scope.at(t[3]))
        assertFalse(WeatherModel.GFS in scope.on(date.plusDays(1)))
        assertTrue(WeatherModel.ECMWF in scope.at(t[3]))
    }

    @Test fun realSolarIsAvailableForTenDaysAndMatchesHourlyTimeline() {
        val f = forecast()
        for (i in 0L..9L) {
            val day = date.plusDays(i)
            val daily = checkNotNull(estimatedSunshineDetails(f, day)) { "Missing solar on $day" }
            val window = forecastSolarWindow(f, day)
            val start = day.atStartOfDay(zone).toInstant()
            val hours = (0L..23L).map { start.plusSeconds(it * 3600) }
                .map { checkNotNull(estimatedHourlySunshineDetailsFromModels(f, it, window)) }
            assertEquals(day.toString(), hours.sumOf { it.hours }, daily.hours, 1e-10)
            assertEquals(day.toString(), hours.sumOf { it.lowerHours }, daily.lowerHours, 1e-10)
            assertEquals(day.toString(), hours.sumOf { it.upperHours }, daily.upperHours, 1e-10)
            assertTrue(daily.lowerHours <= daily.hours && daily.hours <= daily.upperHours)
            assertTrue(daily.familyCoverage > 0.5)
            assertTrue(daily.dispersionFamilyCount >= 2)
            assertTrue(checkNotNull(daily.familyMinHours) <= checkNotNull(daily.familyMaxHours))
        }
        val gfs = solarModelDiagnostics(f, Instant.parse("2026-12-08T09:00:00Z"), forecastSolarWindow(f, date))
            .getValue(WeatherModel.GFS)
        assertTrue("SUNSHINE_WITH_HIGH_CLOUD_COVER" in (gfs.getValue("flags") as List<*>))
        assertTrue((gfs.getValue("differenceFromConsensusHours") as Double) > 0.0)
    }

    @Test fun parisTraceEventRetainsWetEvidenceWithoutClaimingMeasurableMajority() {
        val f = forecast()
        val target = Instant.parse("2026-12-09T02:00:00Z")
        val strip = ForecastAggregates.next24h(f, target, true, captureConditionVotes = true)
        val decision = strip.conditionDiagnostics.first()
        val details = checkNotNull(decision.agreementDetails)
        assertEquals(WeatherCondition.DRIZZLE, decision.condition)
        assertEquals(0.0, checkNotNull(strip.precipitationAmountsMm.first()), 1e-12)
        assertEquals(23, strip.precipitationProbabilities.first())
        assertTrue(hasWeakAmountWetSignal(decision))
        assertTrue(checkNotNull(details.traceShare) > checkNotNull(details.measurableShare))
        assertTrue(checkNotNull(details.measurableShare) < 0.5)
        assertNotNull(decision.agreement)
        assertNotNull(details.skyAgreement)
        val votes = checkNotNull(decision.votes)
        assertEquals(7.0, votes.sumOf { it.rawWeight }, 1e-12)
        assertEquals(7.0, votes.sumOf { it.occurrenceWeight }, 1e-12)
        assertEquals(PrecipitationAmountEvidence.MEASURABLE, votes.single { it.model == WeatherModel.JMA_GSM }.amount)
        assertEquals(PrecipitationAmountEvidence.TRACE, votes.single { it.model == WeatherModel.ICON_EU }.amount)
        assertEquals(PrecipitationAmountEvidence.ZERO, votes.single { it.model == WeatherModel.AROME_FRANCE_HD }.amount)
        assertNull(ForecastAggregates.currentConditionDecision(f, target).votes)
        assertEquals(ForecastAggregates.currentConditionDecision(f, target), decision.copy(votes = null))
    }

    @Test fun allFourEnginesPreserveOriginalParisNumericOutputs() {
        val count = RealForecastReplay.verifyNumericOutputs(fixture, forecast(), now)
        println("METEOCOMPARE_CONSOLIDATION_V1 corpus=real_paris cases=$count")
    }
}
