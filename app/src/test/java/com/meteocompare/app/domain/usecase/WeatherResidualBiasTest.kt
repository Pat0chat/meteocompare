package com.meteocompare.app.domain.usecase

import com.meteocompare.app.domain.model.*
import com.meteocompare.app.domain.util.*
import com.meteocompare.app.ui.citydetail.DisplayMode
import com.meteocompare.app.ui.citydetail.buildSimplifiedTimeline
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

/** Counterexamples, physical invariants, and cross-view checks, not fitted observations. */
class WeatherResidualBiasTest {
    private val date = LocalDate.of(2026, 12, 21)
    private val h = date.atTime(12, 0).toInstant(ZoneOffset.UTC)
    private val times = List(25) { h.plusSeconds(it*3600L) }
    private val city = City("residual", "Synthetic", country="FR", latitude=48.86, longitude=2.35, timezone="UTC")
    private val daily = DailyForecast(listOf(date), listOf(4.0), listOf(0.0), listOf(2.0), listOf(10.0),
        sunrise=listOf(h), sunset=listOf(h.plusSeconds(3600)))
    private val wet = listOf(WeatherModel.GFS, WeatherModel.ECMWF, WeatherModel.ICON_GLOBAL)
    private fun rows(temp: Double=0.5, amount: Double=2.0, code: Int?=null, probability: Int?=80,
                     clouds: Int?=98) = HourlyForecast(times, List(25){temp}, List(25){amount}, List(25){5.0},
        weatherCode=List(25){code}, precipitationProbability=List(25){probability}, cloudCover=List(25){clouds})
    private fun forecast(vararg models: Pair<WeatherModel, HourlyForecast>) = CityForecast(city,
        models.associate { (m, hourly) -> m to ForecastSeries(m,hourly,daily) })
    private fun slot(f: CityForecast) = ForecastAggregates.currentConditionDecision(f,h)

    @Test fun unknownPhaseIsWetEvidenceAcrossAllFourEnginesAndViews() {
        val f = forecast(*(wet.map { it to rows() } + (WeatherModel.ARPEGE_EUROPE to rows(amount=0.0,code=3))).toTypedArray())
        for (engine in ForecastEngine.entries) {
            val context = ForecastEngineContext(engine)
            val central = ForecastAggregates.currentConditionDecision(f,h,context)
            val timeline = buildSimplifiedTimeline(f,DisplayMode.HOURLY,h,context).first { it.instant==h }.conditionDiagnostic!!
            for (decision in listOf(central,timeline)) {
                assertEquals(WeatherCondition.PRECIPITATION_TYPE_UNCERTAIN, decision.condition)
                assertEquals(PrecipitationEvidence.WET, decision.precipitationEvidence)
                assertEquals(ConditionStatus.ESTIMATED, decision.status)
                assertTrue(ConditionReason.PRECIPITATION_TYPE_DISAGREEMENT in decision.reasons)
                assertTrue(ConditionReason.PRECIPITATION_PHASE_UNCERTAIN in decision.reasons)
                assertTrue(WeatherCondition.RAIN in decision.alternatives)
                assertTrue(WeatherCondition.SNOW in decision.alternatives)
                assertEquals(1.0,decision.coverage,0.0)
            }
        }
        val dailyResult = ForecastConditionResolver.periodConsensus(f,date,ZoneOffset.UTC,DailyConditionPeriod.DAY,
            ForecastSolarWindow(h,h.plusSeconds(3600)))
        assertEquals(WeatherCondition.PRECIPITATION_TYPE_UNCERTAIN, dailyResult.condition)
        assertEquals(PrecipitationEvidence.WET,dailyResult.precipitationEvidence)
    }

    @Test fun unknownPhaseAndKnownWetCannotBeMisclassifiedAsDryAtPeriodLevel() {
        val r = rows().copy(precipitation=List(25){if(it in 1..16) 2.0 else 0.0})
        val result = ConditionDecisionEngine.periodBetween(ForecastSeries(WeatherModel.GFS,r,daily),h,h.plusSeconds(24*3600L))
        assertNull(result.condition)
        assertEquals(PrecipitationEvidence.WET,result.precipitationEvidence)
        assertEquals(1.0,result.coverage,0.0)
        assertTrue(ConditionReason.PRECIPITATION_PHASE_UNCERTAIN in result.reasons)
        val dry = rows().copy(precipitation=List(25){if(it in 1..6) 2.0 else 0.0})
        assertEquals(WeatherCondition.OVERCAST,ConditionDecisionEngine.periodBetween(
            ForecastSeries(WeatherModel.GFS,dry,daily),h,h.plusSeconds(24*3600L)).condition)
    }

    @Test fun lowProbabilityZeroAmountConflictingWetCodesDoNotForceEitherOutcome() {
        val contradiction = rows(temp=10.0, amount=0.0,code=51,probability=5)
        val dry = rows(temp=10.0,amount=0.0,code=3,probability=0)
        val f = forecast(WeatherModel.GFS to contradiction, WeatherModel.ECMWF to contradiction, WeatherModel.ICON_GLOBAL to dry)
        val decision = slot(f)
        assertNull(decision.condition)
        assertEquals(PrecipitationEvidence.UNCERTAIN,decision.precipitationEvidence)
        assertTrue(WeatherCondition.DRIZZLE in decision.alternatives)
        assertTrue(ConditionReason.WMO_PRECIPITATION_DISAGREEMENT in decision.reasons)
        val trace = contradiction.copy(precipitation=List(25){0.05})
        val traceResult=slot(forecast(WeatherModel.GFS to trace, WeatherModel.ECMWF to trace, WeatherModel.ICON_GLOBAL to dry))
        assertEquals(WeatherCondition.DRIZZLE,traceResult.condition)
        assertEquals(PrecipitationEvidence.WET,traceResult.precipitationEvidence)
        val period=ConditionDecisionEngine.periodBetween(ForecastSeries(WeatherModel.GFS,contradiction,daily),h,h.plusSeconds(3600))
        assertNull(period.condition)
        assertEquals(PrecipitationEvidence.UNCERTAIN,period.precipitationEvidence)
    }

    @Test fun nativeAgreementIsNotInferredFromNativeProvenanceOrRelatedModels() {
        val dry=rows(temp=10.0,amount=0.0,code=3,probability=0)
        val rain=rows(temp=10.0,amount=2.0,code=61,probability=90)
        assertEquals(ConditionStatus.ESTIMATED,slot(forecast(WeatherModel.GFS to dry)).status)
        assertEquals(ConditionStatus.RELIABLE,slot(forecast(WeatherModel.GFS to dry,WeatherModel.ECMWF to dry)).status)
        assertEquals(ConditionStatus.ESTIMATED,slot(forecast(WeatherModel.ICON_EU to dry,WeatherModel.ICON_GLOBAL to dry)).status)
        val conflict=slot(forecast(WeatherModel.GFS to dry,WeatherModel.ECMWF to dry,WeatherModel.ICON_GLOBAL to rain))
        assertEquals(WeatherCondition.OVERCAST,conflict.condition)
        assertEquals(ConditionStatus.ESTIMATED,conflict.status)
        assertTrue(ConditionReason.MODEL_DISAGREEMENT in conflict.reasons)
        val incomplete=slot(forecast(WeatherModel.GFS to dry).copy(errors=mapOf(WeatherModel.ECMWF to "missing",WeatherModel.ICON_GLOBAL to "missing")))
        assertEquals(ConditionStatus.INCOMPLETE,incomplete.status)
        assertEquals(1.0/3,incomplete.coverage,1e-9)
        val snow=rain.copy(weatherCode=List(25){71})
        val phase=slot(forecast(WeatherModel.GFS to rain,WeatherModel.ECMWF to snow))
        assertEquals(WeatherCondition.PRECIPITATION_TYPE_UNCERTAIN, phase.condition)
        assertEquals(ConditionStatus.ESTIMATED, phase.status)
        assertEquals(PrecipitationEvidence.WET,phase.precipitationEvidence)
    }

    @Test fun nativeMajorityIsNotDowngradedByConfirmingDerivedFamilyOrMinorityDisagreement() {
        val dry = rows(temp=10.0, amount=0.0, code=3, probability=0)
        val derived = dry.copy(weatherCode=emptyList())
        val rain = rows(temp=10.0, amount=2.0, code=61, probability=90)
        val cases = listOf(
            forecast(WeatherModel.GFS to dry, WeatherModel.ECMWF to dry, WeatherModel.ICON_GLOBAL to derived),
            forecast(WeatherModel.GFS to dry, WeatherModel.ECMWF to dry, WeatherModel.ICON_GLOBAL to dry, WeatherModel.UKMO_GLOBAL to rain),
            forecast(WeatherModel.GFS to dry, WeatherModel.ECMWF to dry, WeatherModel.ICON_GLOBAL to dry)
                .copy(errors=mapOf(WeatherModel.UKMO_GLOBAL to "failed"))
        )
        for (f in cases) for (engine in ForecastEngine.entries) {
            val context = ForecastEngineContext(engine)
            val decision = ForecastAggregates.currentConditionDecision(f,h,context)
            val timeline = buildSimplifiedTimeline(f,DisplayMode.HOURLY,h,context).first().conditionDiagnostic!!
            assertEquals(WeatherCondition.OVERCAST, decision.condition)
            assertEquals(ConditionStatus.RELIABLE, decision.status)
            assertEquals(decision.status, timeline.status)
            assertEquals(decision.coverage, timeline.coverage, 0.0)
        }
        assertTrue(WeatherCondition.RAIN in slot(cases[1]).alternatives)
        assertEquals(0.75,slot(cases[2]).coverage,1e-9)
        val contradiction = dry.copy(weatherCode=List(25){51},precipitationProbability=List(25){5})
        val uncertain = forecast(WeatherModel.GFS to dry,WeatherModel.ECMWF to dry,
            WeatherModel.ICON_GLOBAL to dry,WeatherModel.UKMO_GLOBAL to contradiction)
        assertEquals(ConditionStatus.ESTIMATED,slot(uncertain).status)
    }

    @Test fun coverageExcludesOnlyUnavailableOutsideOrExpiredModelsAndKeepsRealFailures() {
        val dry=rows(temp=10.0,amount=0.0,code=3,probability=0)
        val f=forecast(WeatherModel.GFS to dry,WeatherModel.ECMWF to dry)
            .copy(errors=mapOf(WeatherModel.HRRR_CONUS to "outside", WeatherModel.BOM_ACCESS to "retired"))
        assertEquals(1.0,slot(f).coverage,0.0)
        assertEquals(ConditionStatus.RELIABLE,slot(f).status)
        assertEquals(2.0/3,slot(f.copy(errors=f.errors + (WeatherModel.ICON_GLOBAL to "failed"))).coverage,1e-9)
        // Real data overrides the coarse geographic estimate.
        val outsideWithData=forecast(WeatherModel.GFS to dry,WeatherModel.ECMWF to dry,WeatherModel.HRRR_CONUS to dry)
        assertTrue(WeatherModel.HRRR_CONUS in ConditionModelScope(outsideWithData).at(h))
        // A short-horizon request is no longer an expected source after its
        // documented API request limit, but missing rows before it still count.
        val issued=f.copy(fetchedAt=h,errors=f.errors + (WeatherModel.AROME_FRANCE_HD to "missing"))
        val scope=ConditionModelScope(issued)
        assertTrue(WeatherModel.AROME_FRANCE_HD in scope.at(h))
        val expired=date.plusDays(WeatherModel.AROME_FRANCE_HD.maxForecastDays.toLong()).atStartOfDay(ZoneOffset.UTC).toInstant()
        assertFalse(WeatherModel.AROME_FRANCE_HD in scope.at(expired))
        assertFalse(WeatherModel.GFS in scope.at(expired)) // populated series ended earlier than its nominal limit
        val later = dry.copy(timestamps = dry.timestamps + expired,
            temperature2m = dry.temperature2m + 10.0)
        val extended = issued.copy(seriesByModel = issued.seriesByModel + (WeatherModel.GFS to
            ForecastSeries(WeatherModel.GFS, later, daily)))
        assertTrue(WeatherModel.GFS in extended.conditionModelScope.at(expired))
        // Without fetch metadata, do not invent an expiry.
        assertTrue(WeatherModel.AROME_FRANCE_HD in ConditionModelScope(issued.copy(fetchedAt=null)).at(expired))
    }

    @Test fun fogFallbackNeedsSaturationWindAndPersistenceAndDoesNotClaimVisibility() {
        val dry=rows(temp=4.0,amount=0.0,code=null,probability=0).copy(
            dewPoint2m=List(25){3.7},relativeHumidity2m=List(25){98})
        val estimated=ConditionDecisionEngine.upcomingHour(dry,1)
        assertEquals(WeatherCondition.OVERCAST,estimated.condition)
        assertTrue(WeatherCondition.FOG in estimated.alternatives)
        assertTrue(ConditionReason.POSSIBLE_FOG in estimated.reasons)
        val clear=ConditionDecisionEngine.upcomingHour(dry.copy(windSpeed10m=List(25){30.0}),1)
        assertFalse(WeatherCondition.FOG in clear.alternatives)
        val noPersistence=ConditionDecisionEngine.upcomingHour(dry.copy(relativeHumidity2m=List(25){if(it==1)98 else 50}),1)
        assertFalse(WeatherCondition.FOG in noPersistence.alternatives)
        val noDew=ConditionDecisionEngine.upcomingHour(dry.copy(dewPoint2m=emptyList()),1)
        assertFalse(WeatherCondition.FOG in noDew.alternatives)
        assertEquals(WeatherCondition.FOG,ConditionDecisionEngine.upcomingHour(dry.copy(weatherCode=List(25){45}),1).condition)
    }

    @Test fun solarNativeAndPhysicalBoundsHoldAcrossLatitudeSeasonAndCirrusCover() {
        var cases=0
        for (lat in listOf(-60.0,-30.0,0.0,30.0,48.86,60.0)) for (month in listOf(3,6,9,12)) {
            val day=LocalDate.of(2026,month,21)
            val start=day.atTime(12,0).toInstant(ZoneOffset.UTC)
            val window=ForecastSolarWindow(start,start.plusSeconds(3600))
            val geometry=SolarGeometry(lat,0.0,day)
            for (cover in 0..100 step 5) for (dni in 0..1500 step 50) {
                val result=hourlySunshineDetails(start,cover,window,0,0,cover,directNormalWm2=dni.toDouble(),solarGeometry=geometry)!!
                assertTrue(result.lowerHours <= result.hours + 1e-9 && result.hours <= result.upperHours + 1e-9)
                assertEquals(maxOf(0.0,(dni-120)/1380.0),result.lowerHours,1e-9)
                assertEquals(minOf(1.0,dni/120.0),result.upperHours,1e-9)
                cases++
            }
            val native=hourlySunshineDetails(start,100,window,0,0,100,1500.0,10.0,geometry)!!
            assertEquals(1500.0/3600,native.hours,1e-9)
            assertEquals(native.hours,native.lowerHours,0.0)
            assertEquals(native.hours,native.upperHours,0.0)
        }
        assertEquals(15624,cases)
        val summer=SolarGeometry(48.86,0.0,LocalDate.of(2026,6,21))
        val winter=SolarGeometry(48.86,0.0,date)
        val summerNoon=Instant.parse("2026-06-21T12:00:00Z")
        assertTrue(summer.clearSkyDni(summerNoon)!! > winter.clearSkyDni(h)!!)
        val a=hourlySunshineDetails(h,100,ForecastSolarWindow(h,h.plusSeconds(3600)),0,0,100,solarGeometry=winter)!!
        assertEquals(0.0,a.lowerHours,0.0)
        assertEquals(1.0,a.upperHours,0.0)
        assertTrue(a.hours in 0.0..1.0)
    }

    @Test fun missingSolarFamiliesCountAndIndependentNativeFamiliesAreBalanced() {
        val source=rows(temp=10.0,amount=0.0,code=3).copy(sunshineDuration=List(25){1800.0})
        val empty=source.copy(timestamps=emptyList(), sunshineDuration=emptyList(), cloudCover=emptyList())
        val window=ForecastSolarWindow(h,h.plusSeconds(3600))
        val missing=forecast(WeatherModel.GFS to source,WeatherModel.ICON_GLOBAL to empty,WeatherModel.ECMWF to empty)
        assertNull(estimatedHourlySunshineDetailsFromModels(missing,h,window))
        assertNull(estimatedSunshineDetails(missing,date))
        val f=forecast(WeatherModel.GFS to source,WeatherModel.ECMWF to source).copy(errors=mapOf(WeatherModel.ICON_GLOBAL to "failed"))
        val hourly=estimatedHourlySunshineDetailsFromModels(f,h,window)!!
        val day=estimatedSunshineDetails(f,date)!!
        for (estimate in listOf(hourly,day)) {
            assertEquals(0.5,estimate.hours,0.0)
            assertEquals(2.0/3,estimate.familyCoverage,1e-9)
        }
        val bright=source.copy(sunshineDuration=List(25){3600.0})
        val balanced=forecast(WeatherModel.GFS to source,WeatherModel.ECMWF to source,
            WeatherModel.ICON_GLOBAL to bright,WeatherModel.ICON_EU to bright)
        assertEquals(0.5,estimatedHourlySunshineDetailsFromModels(balanced,h,window)!!.hours,0.0)
    }

    @Test fun scenariosDoNotInventShowersOrDryPhaseAndKeepSeparateWetWindows() {
        val rain=rows(temp=10.0,amount=0.0,code=null,probability=90).copy(
            precipitation=List(25){if(it==1 || it==4) 0.4 else 0.0})
        val s=WeatherScenarioBuilder.next12h(forecast(WeatherModel.GFS to rain),h).single()
        assertEquals(WeatherScenarioKind.RAIN,s.kind)
        assertEquals(listOf(ScenarioWindow(0,1),ScenarioWindow(3,4)),s.wetWindows)
        val winter=rain.copy(temperature2m=List(25){0.0})
        val phase=WeatherScenarioBuilder.next12h(forecast(WeatherModel.GFS to winter),h).single()
        assertEquals(WeatherScenarioKind.PRECIPITATION_UNCERTAIN,phase.kind)
        assertEquals(s.wetWindows,phase.wetWindows)
        val shower=rain.copy(weatherCode=List(25){if(it==1 || it==4)80 else 3})
        assertEquals(WeatherScenarioKind.SHOWERS,WeatherScenarioBuilder.next12h(forecast(WeatherModel.GFS to shower),h).single().kind)
        val conflicting=rain.copy(weatherCode=List(25){51},precipitation=List(25){0.0},precipitationProbability=List(25){5})
        val possible=WeatherScenarioBuilder.next12h(forecast(WeatherModel.GFS to conflicting),h).single()
        // Zero known amounts and low PoP no longer turn the dominant sky into
        // a rain scenario. Native wet-code disagreement must remain unknown,
        // not be silently relabelled as a dry hourly vote.
        assertEquals(WeatherScenarioKind.OVERCAST,possible.kind)
        assertEquals(WeatherScenarioKind.OVERCAST,possible.dominantSkyKind)
        assertEquals(WeatherScenarioTiming.NONE,possible.timing)
        assertTrue(possible.wetWindows.isEmpty())
        assertTrue(possible.traceWindows.isEmpty())
        assertTrue(possible.measurableWindows.isEmpty())
        assertTrue(possible.members.single().hours.all { it.wet == null })
        // Missing quantities are not zero and must not suppress a native wet signal.
        val missing = conflicting.copy(precipitation=List(25){null})
        val unknownAmount = WeatherScenarioBuilder.next12h(forecast(WeatherModel.GFS to missing),h).single()
        assertEquals(WeatherScenarioKind.RAIN,unknownAmount.kind)
        assertNull(unknownAmount.precipitationMinMm)
        assertNull(unknownAmount.precipitationMaxMm)
    }
}
