package com.meteocompare.app.ui.citylist

import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.DailyForecast
import com.meteocompare.app.domain.model.ForecastCalibrationProfile
import com.meteocompare.app.domain.model.ForecastDisplayHorizon
import com.meteocompare.app.domain.model.ForecastEngine
import com.meteocompare.app.domain.model.ForecastEngineContext
import com.meteocompare.app.domain.model.ForecastEngineVariable
import com.meteocompare.app.domain.model.ForecastSeries
import com.meteocompare.app.domain.model.HourlyForecast
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.usecase.ConfidenceCalculator
import com.meteocompare.app.domain.usecase.EqualWeighting
import com.meteocompare.app.domain.util.ForecastAggregates
import com.meteocompare.app.domain.util.WeatherScenarioBuilder
import com.meteocompare.app.ui.citydetail.DisplayMode
import com.meteocompare.app.ui.citydetail.buildSimplifiedTimeline
import java.time.Instant
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForecastDiagnosticExportTest {
    private val now = Instant.parse("2026-10-25T00:00:00Z") // repeated local hour in Paris
    private val date = LocalDate.parse("2026-10-25")
    private val calculator = ConfidenceCalculator(EqualWeighting())
    private val city = City("test-id-not-exported", "Paris / \"Test\" é", country = "France",
        latitude = 48.8566, longitude = 2.3522, timezone = "Europe/Paris")
    private val profile = ForecastCalibrationProfile(2.0, 80, 1.0, 1.0, 30)
    private val selected = ForecastEngineContext(ForecastEngine.CALIBRATION,
        calibrationByLeadDay = mapOf(ForecastEngineVariable.TEMPERATURE to
            mapOf(1 to mapOf(WeatherModel.ECMWF to profile))))

    private fun forecast(): CityForecast {
        fun series(model: WeatherModel, temp: Double): ForecastSeries = ForecastSeries(model,
            HourlyForecast(
                timestamps = List(48) { now.plusSeconds(it * 3600L) },
                temperature2m = List(48) { if (it == 2) Double.NaN else temp },
                precipitation = List(48) { when (it) { 0 -> 0.0; 1 -> 0.2; 2 -> null; else -> 0.0 } },
                windSpeed10m = List(48) { 7.0 },
                weatherCode = List(48) { if (it == 1) 61 else 3 },
                precipitationProbability = List(48) { if (it == 1) 95 else 0 },
                cloudCover = List(48) { 90 },
                sunshineDuration = List(48) { 0.0 },
                directNormalIrradiance = emptyList()
            ),
            DailyForecast(listOf(date, date.plusDays(1)), listOf(temp + 2, temp + 3),
                listOf(temp, temp + 1), listOf(0.2, 0.0), listOf(8.0, 9.0)))
        return CityForecast(city,
            linkedMapOf(WeatherModel.ECMWF to series(WeatherModel.ECMWF, 8.0),
                WeatherModel.GFS to series(WeatherModel.GFS, 10.0)),
            errors = mapOf(WeatherModel.ICON_EU to "private error URL?token=DO_NOT_EXPORT"),
            fetchedAt = now.minusSeconds(3600))
    }

    private fun loaded(forecast: CityForecast): ForecastState.Loaded {
        val aggregate = ForecastAggregates.next24h(forecast, now, true, selected)
        return ForecastState.Loaded(
            today = calculator.dayConfidence(forecast, date, selected),
            currentTemp = calculator.currentTemperature(forecast, now, selected),
            currentCondition = aggregate.conditions.first(),
            currentConditionDecision = aggregate.conditionDiagnostics.first(),
            fetchedAt = forecast.fetchedAt,
            calculatedAt = now,
            next24hTemps = aggregate.temperatures,
            next24hPrecipProb = aggregate.precipitationProbabilities,
            next24hPrecipMm = aggregate.precipitationAmountsMm,
            next24hConditions = aggregate.conditions,
            next24hConditionDiagnostics = aggregate.conditionDiagnostics,
            next12hScenarios = WeatherScenarioBuilder.next12h(forecast, now),
            hourlyStartInstant = aggregate.startInstant,
            exportSnapshot = HomeForecastExportSnapshot(forecast, selected)
        )
    }

    private fun export(loaded: ForecastState.Loaded): JsonObject = ForecastDiagnosticExport.build(
        loaded, selected.withEngine(ForecastEngine.ADAPTIVE), now.plusSeconds(60), "test-version", calculator
    )

    @Test
    fun `export preserves original home snapshot and all four production engine timelines`() {
        val forecast = forecast()
        val loaded = loaded(forecast)
        val document = export(loaded)
        assertEquals(JsonPrimitive(7), document["schemaVersion"])
        assertEquals(JsonPrimitive(now.toString()), document["calculatedAt"])
        assertEquals(JsonPrimitive("CALIBRATION"), document["selectedEngine"])
        val home = document.getValue("homeDisplayed").jsonObject
        assertEquals(loaded.currentTemp?.let { JsonPrimitive(it) } ?: JsonNull, home["currentTemp"])
        assertEquals(JsonPrimitive(requireNotNull(loaded.currentConditionDecision).status.name),
            home.getValue("currentConditionDecision").jsonObject["status"])
        val engines = document.getValue("engines").jsonObject
        assertEquals(ForecastEngine.entries.map { it.name }.toSet(), engines.keys)
        for (engine in ForecastEngine.entries) {
            val context = when (engine) {
                ForecastEngine.CALIBRATION, ForecastEngine.ADAPTIVE -> selected.withEngine(engine)
                else -> ForecastEngineContext(engine)
            }
            val data = engines.getValue(engine.name).jsonObject
            for ((mode, key) in listOf(DisplayMode.HOURLY to "hourlyTimeline", DisplayMode.DAILY to "dailyTimeline")) {
                val expected = buildSimplifiedTimeline(forecast, mode, now, context,
                    hourlyHorizonHours = ForecastDisplayHorizon.GRAPHIC_HOURS,
                    dailyHorizonDays = ForecastDisplayHorizon.DAYS)
                val actual = data.getValue(key).jsonArray
                assertEquals(expected.size, actual.size)
                expected.zip(actual).forEach { (point, element) ->
                    val row = element.jsonObject
                    assertEquals(point.instant?.let { JsonPrimitive(it.toString()) } ?: JsonNull, row["instant"])
                    assertEquals(point.date?.let { JsonPrimitive(it.toString()) } ?: JsonNull, row["date"])
                    assertEquals(point.temperatureC?.let { JsonPrimitive(it) } ?: JsonNull, row["temperatureC"])
                    assertEquals(point.precipitationMm?.let { JsonPrimitive(it) } ?: JsonNull, row["precipitationMm"])
                    assertEquals(point.condition?.let { JsonPrimitive(it.name) } ?: JsonNull, row["condition"])
                    val diagnostic = point.conditionDiagnostic
                    if (diagnostic != null) {
                        val exported = row.getValue("conditionDiagnostic").jsonObject
                        assertEquals(JsonPrimitive(diagnostic.status.name), exported["status"])
                        assertEquals(JsonPrimitive(diagnostic.coverage), exported["coverage"])
                        assertEquals(JsonObject(diagnostic.skyVoteShares.mapKeys { it.key.name }.mapValues { JsonPrimitive(it.value) }), exported["skyVoteShares"])
                        assertEquals(diagnostic.skySelectionReason?.let { JsonPrimitive(it.name) } ?: JsonNull, exported["skySelectionReason"])
                        assertEquals(JsonArray(diagnostic.periodSkyConditions.map { JsonPrimitive(it.name) }), exported["periodSkyConditions"])
                        assertEquals(diagnostic.reasons.map { JsonPrimitive(it.name) }.toSet(),
                            exported.getValue("reasons").jsonArray.toSet())
                    }
                }
            }
        }
        assertEquals(JsonPrimitive("CAPTURED_HOME"), engines.getValue("CALIBRATION").jsonObject["contextOrigin"])
        assertEquals(JsonPrimitive("CAPTURED_SHARED_CALIBRATION"), engines.getValue("ADAPTIVE").jsonObject["contextOrigin"])
        assertEquals(forecast, loaded.exportSnapshot?.forecast)
    }

    @Test
    fun `raw missing data and repeated civil hours stay distinct and private errors are omitted`() {
        val document = export(loaded(forecast()))
        val raw = document.getValue("rawModels").jsonObject
        val ecmwf = raw.getValue("ECMWF").jsonObject
        val hourly = ecmwf.getValue("hourly").jsonObject
        assertEquals(JsonPrimitive(0.0), hourly.getValue("precipitation").jsonArray[0])
        assertEquals(JsonNull, hourly.getValue("precipitation").jsonArray[2])
        assertEquals(JsonNull, hourly.getValue("temperature2m").jsonArray[2])
        assertEquals(JsonArray(emptyList()), hourly["directNormalIrradiance"])
        val times = hourly.getValue("timestamps").jsonArray
        assertEquals(JsonPrimitive("2026-10-25T00:00:00Z"), times[0])
        assertEquals(JsonPrimitive("2026-10-25T01:00:00Z"), times[1])
        assertEquals(48, ecmwf.getValue("modelHourlyDecisions").jsonArray.size)
        val missing = raw.getValue("ICON_EU").jsonObject
        assertEquals(JsonNull, missing["hourly"])
        assertEquals(JsonPrimitive("NO_DATA"), missing["availability"])
        val serialized = document.toString()
        assertFalse(serialized.contains("DO_NOT_EXPORT"))
        assertFalse(serialized.contains("test-id-not-exported"))
        assertEquals(document, Json.parseToJsonElement(serialized))
    }

    @Test
    fun `audit exports weights and separate evidence without changing the displayed snapshot`() {
        val document = export(loaded(forecast()))
        val home = document.getValue("homeDisplayed").jsonObject
        assertEquals(JsonNull, home.getValue("currentConditionDecision").jsonObject["votes"])
        val raw = document.getValue("rawModels").jsonObject.getValue("ECMWF").jsonObject
        assertEquals(JsonPrimitive(now.plusSeconds(48 * 3600L).toString()), raw["effectiveHourlyEndExclusive"])
        val engines = document.getValue("engines").jsonObject
        for (engine in engines.values) {
            val row = engine.jsonObject.getValue("hourlyTimeline").jsonArray.first().jsonObject
            val diagnostic = row.getValue("conditionDiagnostic").jsonObject
            val votes = diagnostic.getValue("votes").jsonArray.map { it.jsonObject }
            assertEquals(setOf(JsonPrimitive("ECMWF"), JsonPrimitive("GFS"), JsonPrimitive("ICON_EU")),
                votes.map { it.getValue("model") }.toSet())
            val ecmwf = votes.single { it["model"] == JsonPrimitive("ECMWF") }
            assertEquals(JsonPrimitive("MEASURABLE"), ecmwf["amount"])
            assertTrue(ecmwf.keys.containsAll(listOf("rawWeight", "occurrenceWeight", "skyWeight",
                "independentSkyWeight", "amountWeight", "skyCondition")))
            val details = diagnostic.getValue("agreementDetails").jsonObject
            assertTrue(details.keys.containsAll(listOf("occurrenceAgreement", "skyAgreement", "phaseAgreement",
                "traceShare", "measurableShare", "amountCoverage")))
        }
        val solar = document.getValue("sunshine").jsonObject
        assertTrue(solar.getValue("eligibleModelsByHour").jsonObject.isNotEmpty())
        assertTrue(solar.getValue("modelDiagnosticsByHour").jsonObject.values.any { it.jsonObject.isNotEmpty() })
    }

    @Test
    fun `file name is safe for document providers and identifies frozen calculation time`() {
        val name = ForecastDiagnosticExport.fileName("../Paris: é /\n", now)
        assertTrue(name.startsWith("meteocompare-Paris"))
        assertTrue(name.endsWith("2026-10-25T00-00-00Z.json"))
        assertFalse(name.contains('/'))
        assertFalse(name.contains(':'))
        assertFalse(name.contains('\n'))
        assertTrue(ForecastDiagnosticExport.fileName("/", now).startsWith("meteocompare-locality-"))
    }
}
