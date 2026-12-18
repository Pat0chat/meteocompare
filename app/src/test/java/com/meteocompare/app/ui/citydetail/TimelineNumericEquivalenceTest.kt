package com.meteocompare.app.ui.citydetail

import com.meteocompare.app.domain.model.*
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Test

/** Frozen numeric projection from the unmodified v1.25.1 source (issue #72 base).
 * Solar and categorical diagnostics are intentionally changed by the reliability fix;
 * the original complete v1.25.0 digests are archived in docs/weather-reliability for historical comparison.
 */
class TimelineNumericEquivalenceTest {
    private data class Location(val zone: String, val date: String, val lat: Double, val lon: Double)
    private val locations = listOf(
        Location("Europe/Paris", "2026-03-29", 48.86, 2.35),
        Location("Europe/Paris", "2026-10-25", 48.86, 2.35),
        Location("Asia/Kathmandu", "2028-02-29", 27.72, 85.32),
        Location("Australia/Lord_Howe", "2026-10-04", -31.55, 159.08),
        Location("Pacific/Kiritimati", "2026-12-31", 1.87, -157.4),
        Location("Europe/Oslo", "2026-12-21", 69.65, 18.96),
        Location("Europe/Oslo", "2026-06-21", 69.65, 18.96),
        Location("Pacific/Apia", "2011-12-29", -13.83, -171.76)
    )

    internal fun snapshots(): List<String> = buildList {
        for ((locationIndex, loc) in locations.withIndex()) {
            val zone = ZoneId.of(loc.zone)
            val date = LocalDate.parse(loc.date)
            val now = date.atStartOfDay(zone).toInstant()
            val dates = List(10) { date.plusDays(it.toLong()) }
            val models = listOf(WeatherModel.GFS, WeatherModel.ECMWF, WeatherModel.ICON_GLOBAL)
            for (variant in 0..3) {
                val city = City("test", "Reference", country = "Test", latitude = loc.lat, longitude = loc.lon, timezone = loc.zone)
                val forecast = CityForecast(city, models.mapIndexed { m, model ->
                    val rows = (0..264).filter { variant != 1 || (it + m) % 7 != 0 }.toMutableList()
                    if (variant == 2) { rows.addAll(listOf(13, 14, 14, 41)); rows.sort() }
                    if (variant == 3) { rows.reverse(); rows.add(24) }
                    val hours = rows.map { now.plusSeconds(it * 3600L) }
                    fun values(f: (Int) -> Double?): List<Double?> = rows.map(f)
                    fun ints(f: (Int) -> Int?): List<Int?> = rows.map(f)
                    val dailyDates = if (variant == 3 && m == 1) dates.drop(2) else dates
                    model to ForecastSeries(model, HourlyForecast(hours,
                        values { if ((it+m)%11==0) null else -5.0 + it%31 + m },
                        values { if (it%9==0) 4.0 else 0.0 }, values { 10.0 + it%20 },
                        weatherCode = ints { if (variant==1 || (it+m)%5==0) null else listOf(0, 3, 61, 95, 73)[it%5] },
                        cloudCover = ints { listOf(0, 89, 90, 100, 40, -1)[(it+m)%6] },
                        cloudCoverLow = ints { it%80 }, cloudCoverMid = ints { it%50 }, cloudCoverHigh = ints { it%100 },
                        sunshineDuration = if (variant==0) values { if(it%4==0) null else 1800.0 } else emptyList(),
                        directNormalIrradiance = if(variant==2) values { 360.0 } else emptyList(),
                        windGusts10m = values { 25.0 + it%10 }, apparentTemperature = values { 10.0 + it%10 },
                        pressureMsl = values { 1000.0+it%20 }, relativeHumidity2m = ints { it%100 },
                        dewPoint2m = values { 3.0+it%12 }, cape = values { (it%8)*350.0 },
                        precipitationProbability = ints { it%100 }, windDirection10m = ints { it%360 }),
                        DailyForecast(dailyDates, dailyDates.map { 25.0+m }, dailyDates.map { 12.0+m },
                            dailyDates.map { 4.0 }, dailyDates.map { 25.0 }, weatherCode = dailyDates.map { 95 },
                            sunrise = if(variant==0) dailyDates.map { it.atTime(6, 15).atZone(zone).toInstant() } else emptyList(),
                            sunset = if(variant==0) dailyDates.map { it.atTime(18, 30).atZone(zone).toInstant() } else emptyList()))
                }.toMap(), fetchedAt = now)
                val uv = UvForecast(mapOf(now to 4.0), dates.associateWith { 6.0 })
                for (engine in ForecastEngine.entries) {
                    val profile = ForecastCalibrationProfile(1.0, 80, 2.0, 1.0, 30)
                    val context = ForecastEngineContext(engine,
                        calibrationByVariable = ForecastEngineVariable.entries.associateWith { mapOf(models[0] to profile) },
                        localWeightsByVariable = ForecastEngineVariable.entries.associateWith { mapOf(models[0] to 0.8, models[1] to 1.2) })
                    val hourly = buildSimplifiedTimeline(forecast, DisplayMode.HOURLY, now, context)
                    val daily = buildSimplifiedTimeline(forecast, DisplayMode.DAILY, now, context)
                    val enrichedHour = hourly.withAdaptationMetrics(forecast, DisplayMode.HOURLY, now).withUvIndex(uv)
                    val enrichedDay = daily.withAdaptationMetrics(forecast, DisplayMode.DAILY, now).withUvIndex(uv)
                    fun numeric(points: List<SimplifiedTimelinePoint>) = points.map { point ->
                        // History-only fields must never leak into a live forecast or its enrichment.
                        check(point.historicalCapeMax == null && point.historicalPrecipitationPeakMm == null &&
                            point.pastForecastLeadDays == null) {
                            "Historical metadata leaked into forecast at ${point.instant ?: point.date}"
                        }
                        point.copy(
                            estimatedSunHours = null, sunshineEstimate = null, solarSlotPhase = null, precipitationProbabilityRaw = null, condition = null, conditionDiagnostic = null,
                            dayCondition = null, dayConditionDiagnostic = null, nightCondition = null,
                            nightConditionDiagnostic = null, conditionModelCount = 0, familyCount = 0,
                            hasMultiModelEvidence = false, consensusPercent = null, consensusLevel = null,
                            metricConsensus = point.metricConsensus.filterKeys { it != ForecastMetric.CONDITION },
                            divergenceReasons = point.divergenceReasons - DivergenceReason.CONDITION
                        )
                    }
                    // Kotlin data-class toString includes new constructor fields even when null.
                    // Keep the frozen v1.25.1 projection: remove only validated history-only
                    // fields and the previously excluded solar/reliability metadata.
                    val bytes = listOf(hourly, daily, enrichedHour, enrichedDay).map(::numeric)
                        .toString()
                        .replace(", solarSlotPhase=null", "")
                        .replace(", precipitationProbabilityRaw=null", "")
                        .replace(", sunshineEstimate=null", "")
                        .replace(", historicalCapeMax=null, historicalPrecipitationPeakMm=null, pastForecastLeadDays=null)", ")")
                        .toByteArray(Charsets.UTF_8)
                    val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
                    add("$locationIndex/$variant/${engine.name}\t$digest")
                }
            }
        }
    }

    @Test fun allFourEnginesPreserveNumericForecastsFromV1251() {
        val expected = checkNotNull(javaClass.getResourceAsStream("/timeline_v1251_numeric_sha256.tsv"))
            .bufferedReader(Charsets.UTF_8).use { it.readLines() }
        val actual = snapshots()
        check(expected.size == 128 && actual.size == 128)
        expected.zip(actual).forEach { (before, after) -> check(before == after) { "Timeline changed: $before vs $after" } }
        println("METEOCOMPARE_CONSOLIDATION_V1 corpus=timeline_v1251 cases=128")
    }
}
