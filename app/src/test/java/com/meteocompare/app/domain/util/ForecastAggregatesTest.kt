package com.meteocompare.app.domain.util

import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.DailyForecast
import com.meteocompare.app.domain.model.ForecastEngineContext
import com.meteocompare.app.domain.model.ForecastEngineVariable
import com.meteocompare.app.domain.model.ForecastSeries
import com.meteocompare.app.domain.model.HourlyForecast
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.model.WeatherModel
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForecastAggregatesTest {

    private val now = Instant.parse("2026-07-15T12:00:00Z")

    @Test
    fun notificationHoursReuseTheSameAnchorAndValues() {
        val forecast = forecastOf(WeatherModel.GFS to hourly(
            temperatures = listOf(10.0, 20.0),
            precipitationProbabilities = listOf(20, 40),
            precipitationAmounts = listOf(0.2, 1.0)
        ))
        val full = ForecastAggregates.next12h(forecast, now, true)
        for (expanded in listOf(false, true)) {
            val count = if (expanded) 6 else 1
            val notification = ForecastAggregates.notificationHours(forecast, now, ForecastEngineContext.DEFAULT, expanded)
            assertEquals(full.startInstant, notification.startInstant)
            assertEquals(full.temperatures.take(count), notification.temperatures)
            assertEquals(full.precipitationProbabilities.take(count), notification.precipitationProbabilities)
            assertEquals(full.precipitationAmountsMm.take(count), notification.precipitationAmountsMm)
            assertEquals(full.conditionDiagnostics.take(count), notification.conditionDiagnostics)
        }
    }

    @Test
    fun `precipitation est attribuee au creneau prochain tandis que temperature reste instantanee`() {
        val forecast = forecastOf(
            WeatherModel.GFS to hourly(
                temperatures = listOf(10.0, 20.0),
                precipitationProbabilities = listOf(20, 40),
                precipitationAmounts = listOf(0.2, 1.0)
            ),
            WeatherModel.ICON_GLOBAL to hourly(
                temperatures = listOf(20.0, 30.0),
                precipitationProbabilities = listOf(40, 60),
                precipitationAmounts = listOf(0.4, 2.0)
            )
        )

        val result = ForecastAggregates.next12h(forecast, now, includeConditions = true)

        assertEquals(12, result.temperatures.size)
        assertEquals(12, result.precipitationProbabilities.size)
        assertEquals(12, result.precipitationAmountsMm.size)
        assertEquals(12, result.conditions.size)
        assertEquals(15.0, result.temperatures[0] ?: error("temperature manquante"), 0.001)
        assertEquals(25.0, result.temperatures[1] ?: error("temperature manquante"), 0.001)
        assertEquals(50, result.precipitationProbabilities[0])
        assertNull(result.precipitationProbabilities[1])
        // At 13h the rain for 12h–13h is stored at 13h (not 12h).
        assertEquals(1.5, result.precipitationAmountsMm[0] ?: error("pluie manquante"), 0.001)
        assertNull(result.precipitationAmountsMm[1])
        // Une famille annonce une pluie possible, l’autre une pluie dominante.
        // Le consensus ne tranche pas artificiellement cette égalité.
        assertNull(result.conditions[0])
        assertEquals(PrecipitationEvidence.UNCERTAIN, result.conditionDiagnostics[0].precipitationEvidence)
        assertNull(result.conditions[1])
        assertNull(result.temperatures[2])
        assertNull(result.precipitationProbabilities[2])
        assertNull(result.precipitationAmountsMm[2])
        assertNull(result.conditions[2])
    }

    @Test
    fun `une heure voisine est ignoree meme si elle est tres proche`() {
        val timestamps = listOf(now.plusSeconds(60L))
        val forecast = forecastOf(
            WeatherModel.GFS to HourlyForecast(
                timestamps = timestamps,
                temperature2m = listOf(18.0),
                precipitation = listOf(null),
                windSpeed10m = listOf(null),
                precipitationProbability = listOf(70)
            )
        )

        val result = ForecastAggregates.next12h(forecast, now, includeConditions = true)

        assertNull(result.temperatures.first())
        assertNull(result.precipitationProbabilities.first())
        assertNull(result.precipitationAmountsMm.first())
        assertNull(result.conditions.first())
    }

    @Test
    fun `un modele sans echeance exacte est exclu sans biaiser le consensus`() {
        val exact = HourlyForecast(
            timestamps = listOf(now),
            temperature2m = listOf(20.0),
            precipitation = listOf(0.0),
            windSpeed10m = listOf(null),
            precipitationProbability = listOf(20)
        )
        val neighborOnly = HourlyForecast(
            timestamps = listOf(now.plusSeconds(3_600L)),
            temperature2m = listOf(40.0),
            precipitation = listOf(10.0),
            windSpeed10m = listOf(null),
            precipitationProbability = listOf(100)
        )
        val forecast = forecastOf(
            WeatherModel.GFS to exact,
            WeatherModel.ECMWF to neighborOnly
        )

        val result = ForecastAggregates.next12h(forecast, now)

        assertEquals(20.0, result.temperatures.first() ?: error("temperature manquante"), 0.001)
        assertNull(result.precipitationProbabilities.first())
        assertNull(result.precipitationAmountsMm.first())
    }

    @Test
    fun `calcul des conditions reste désactivé pour les consommateurs qui nen ont pas besoin`() {
        val forecast = forecastOf(
            WeatherModel.GFS to hourly(
                temperatures = listOf(18.0),
                precipitationProbabilities = listOf(0),
                precipitationAmounts = listOf(0.0),
                weatherCodes = listOf(0)
            )
        )

        val result = ForecastAggregates.next12h(forecast, now)

        assertEquals(emptyList<WeatherCondition?>(), result.conditions)
    }

    @Test
    fun `ponderations locales sont appliquees a la temperature et a la pluie`() {
        val forecast = forecastOf(
            WeatherModel.GFS to hourly(
                temperatures = listOf(0.0, 0.0),
                precipitationProbabilities = listOf(0, 0),
                precipitationAmounts = listOf(0.0, 0.0)
            ),
            WeatherModel.ECMWF to hourly(
                temperatures = listOf(10.0, 10.0),
                precipitationProbabilities = listOf(100, 100),
                precipitationAmounts = listOf(2.0, 2.0)
            )
        )
        val baseline = ForecastAggregates.next12h(forecast, now)
        val weighted = ForecastAggregates.next12h(
            forecast,
            now,
            engineContext = ForecastEngineContext(
                localWeightsByVariable = mapOf(
                    ForecastEngineVariable.TEMPERATURE to mapOf(
                        WeatherModel.GFS to 0.5,
                        WeatherModel.ECMWF to 1.5
                    ),
                    ForecastEngineVariable.PRECIPITATION to mapOf(
                        WeatherModel.GFS to 0.5,
                        WeatherModel.ECMWF to 1.5
                    )
                )
            )
        )

        assertTrue(weighted.temperatures.first()!! > baseline.temperatures.first()!!)
        assertTrue(
            weighted.precipitationProbabilities.first()!! >
                baseline.precipitationProbabilities.first()!!
        )
    }

    @Test
    fun `condition horaire utilise le vote majoritaire des familles météo`() {
        val forecast = forecastOf(
            WeatherModel.GFS to hourly(
                temperatures = listOf(18.0),
                precipitationProbabilities = listOf(20),
                precipitationAmounts = listOf(0.0),
                weatherCodes = listOf(2)
            ),
            WeatherModel.ICON_GLOBAL to hourly(
                temperatures = listOf(18.0),
                precipitationProbabilities = listOf(20),
                precipitationAmounts = listOf(0.0),
                weatherCodes = listOf(2)
            ),
            WeatherModel.ECMWF to hourly(
                temperatures = listOf(18.0),
                precipitationProbabilities = listOf(70),
                precipitationAmounts = listOf(1.0),
                weatherCodes = listOf(61)
            )
        )

        val result = ForecastAggregates.next12h(forecast, now, includeConditions = true)

        assertEquals(WeatherCondition.PARTLY_CLOUDY, result.conditions.first())
    }

    @Test
    fun `avec plusieurs familles WMO le ciel est affine par la nebulosite robuste`() {
        val forecast = forecastOf(
            WeatherModel.AROME_FRANCE_HD to hourly(listOf(18.0), listOf(10), listOf(0.0), listOf(3), listOf(64)),
            WeatherModel.ARPEGE_EUROPE to hourly(listOf(18.0), listOf(10), listOf(0.0), listOf(3), listOf(65)),
            WeatherModel.GFS to hourly(listOf(18.0), listOf(10), listOf(0.0), listOf(3), listOf(66)),
            WeatherModel.ECMWF to hourly(listOf(18.0), listOf(10), listOf(0.0), listOf(2), listOf(61)),
            WeatherModel.UKMO_GLOBAL to hourly(listOf(18.0), listOf(10), listOf(0.0), listOf(2), listOf(62)),
            WeatherModel.GEM_GLOBAL to hourly(listOf(18.0), listOf(10), listOf(0.0), listOf(1), listOf(58)),
            WeatherModel.METNO_NORDIC to hourly(listOf(18.0), listOf(10), listOf(0.0), listOf(1), listOf(60)),
            WeatherModel.KNMI_HARMONIE_EU to hourly(listOf(18.0), listOf(10), listOf(0.0), listOf(0), listOf(56)),
            WeatherModel.BOM_ACCESS to hourly(listOf(18.0), listOf(10), listOf(0.0), listOf(0), listOf(59))
        )

        val result = ForecastAggregates.next12h(forecast, now, includeConditions = true)

        assertEquals(WeatherCondition.PARTLY_CLOUDY, result.conditions.first())
    }

    @Test
    fun `trois familles seches peuvent contrebalancer deux familles WMO pluvieuses`() {
        val forecast = forecastOf(
            WeatherModel.GFS to hourly(listOf(18.0,18.0), listOf(80,80), listOf(0.0,2.0), listOf(3,61), listOf(95,95)),
            WeatherModel.ECMWF to hourly(listOf(18.0,18.0), listOf(80,80), listOf(0.0,2.0), listOf(3,61), listOf(95,95)),
            WeatherModel.ICON_GLOBAL to hourly(listOf(18.0), listOf(0), listOf(0.0), listOf(null), listOf(10)),
            WeatherModel.UKMO_GLOBAL to hourly(listOf(18.0), listOf(0), listOf(0.0), listOf(null), listOf(10)),
            WeatherModel.GEM_GLOBAL to hourly(listOf(18.0), listOf(0), listOf(0.0), listOf(null), listOf(10))
        )

        val result = ForecastAggregates.next12h(forecast, now, includeConditions = true)

        assertEquals(WeatherCondition.CLEAR, result.conditions.first())
    }

    @Test
    fun `widget 12h peut inferer le ciel depuis cloud cover sans weather code`() {
        val forecast = forecastOf(
            WeatherModel.GFS to hourly(
                temperatures = listOf(18.0),
                precipitationProbabilities = listOf(null),
                precipitationAmounts = listOf(0.0),
                weatherCodes = listOf(null),
                cloudCover = listOf(82)
            )
        )

        val result = ForecastAggregates.next12h(forecast, now, includeConditions = true)

        assertEquals(WeatherCondition.PARTLY_CLOUDY, result.conditions.first())
    }

    @Test
    fun `égalité de conditions sèches et humides reste indéterminée`() {
        assertEquals(
            null,
            ForecastAggregates.conditionConsensus(
                listOf(WeatherCondition.CLEAR, WeatherCondition.RAIN)
            )
        )
    }

    @Test
    fun `helper sans modeles utilise aussi la hierarchie pour les precipitations liquides`() {
        assertEquals(
            null,
            ForecastAggregates.conditionConsensus(
                listOf(
                    WeatherCondition.CLEAR,
                    WeatherCondition.MAINLY_CLEAR,
                    WeatherCondition.DRIZZLE,
                    WeatherCondition.RAIN_SHOWERS,
                    WeatherCondition.RAIN
                )
            )
        )
    }

    @Test
    fun `modèle sec sans weather code ne fabrique pas une icône de ciel clair`() {
        val forecast = forecastOf(
            WeatherModel.GFS to hourly(
                temperatures = listOf(18.0),
                precipitationProbabilities = listOf(null),
                precipitationAmounts = listOf(0.0),
                weatherCodes = listOf(null)
            )
        )

        val result = ForecastAggregates.next12h(forecast, now, includeConditions = true)

        assertNull(result.conditions.first())
    }

    @Test
    fun `startInstant correspond au premier slot reellement echantillonne`() {
        val lateNow = Instant.parse("2026-07-15T12:56:00Z")
        val forecast = CityForecast(
            city = City(
                id = "1", name = "Paris", country = "France",
                latitude = 48.85, longitude = 2.35, timezone = "Europe/Paris"
            ),
            seriesByModel = mapOf(
                WeatherModel.GFS to ForecastSeries(
                    model = WeatherModel.GFS,
                    hourly = HourlyForecast(
                        timestamps = listOf(Instant.parse("2026-07-15T13:00:00Z")),
                        temperature2m = listOf(19.0),
                        precipitation = listOf(0.0),
                        windSpeed10m = listOf(5.0)
                    ),
                    daily = DailyForecast(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
                )
            )
        )

        val result = ForecastAggregates.next12h(forecast, lateNow)

        assertEquals(Instant.parse("2026-07-15T12:00:00Z"), result.startInstant)
        assertNull(result.temperatures.first())
        assertEquals(19.0, result.temperatures[1] ?: error("temperature manquante"), 0.001)
    }

    @Test
    fun `cloud cover consensus is aligned with hourly home forecast`() {
        val forecast = forecastOf(
            WeatherModel.GFS to hourly(
                temperatures = listOf(20.0, 21.0),
                precipitationProbabilities = listOf(0, 0),
                precipitationAmounts = listOf(0.0, 0.0),
                cloudCover = listOf(40, null)
            )
        )
        val result = ForecastAggregates.next24h(forecast, now, includeConditions = true)
        assertEquals(24, result.cloudCoverPercents.size)
        assertEquals(40, result.cloudCoverPercents[0])
        assertNull(result.cloudCoverPercents[1])
        assertNull(result.cloudCoverPercents[23])
        assertTrue(ForecastAggregates.next24h(forecast, now).cloudCoverPercents.isEmpty())
    }

    @Test
    fun `home recognizes a solar high veil without hourly WMO but keeps opaque cloud covered`() {
        fun forecast(sunshine: Double?, opaque: Boolean = false): CityForecast {
            val hourly = HourlyForecast(
                timestamps = listOf(now, now.plusSeconds(3600)),
                temperature2m = listOf(20.0, 20.0),
                precipitation = listOf(0.0, 0.0),
                windSpeed10m = listOf(null, null),
                cloudCover = listOf(95, 95),
                cloudCoverLow = List(2) { if (opaque) 88 else 5 },
                cloudCoverMid = List(2) { if (opaque) 75 else 8 },
                cloudCoverHigh = List(2) { if (opaque) 20 else 93 },
                sunshineDuration = listOf(null, sunshine)
            )
            return forecastOf(WeatherModel.GFS to hourly)
        }
        assertEquals(WeatherCondition.OVERCAST,
            ForecastAggregates.next24h(forecast(null), now, true).conditions.first())
        assertEquals(WeatherCondition.OVERCAST,
            ForecastAggregates.next24h(forecast(2640.0, opaque = true), now, true).conditions.first())
        assertEquals(WeatherCondition.VEILED,
            ForecastAggregates.next24h(forecast(2640.0), now, true).conditions.first())
    }

    @Test
    fun `home next24h delivers last hour values and aligned conditions`() {
        val temps = List(24) { 11.0 + it }
        val forecast = forecastOf(
            WeatherModel.GFS to hourly(
                temperatures = temps,
                precipitationProbabilities = List(24) { it },
                precipitationAmounts = List(24) { 0.0 },
                weatherCodes = List(24) { 0 }
            )
        )
        val result = ForecastAggregates.next24h(forecast, now, includeConditions = true)
        assertEquals(24, result.temperatures.size)
        assertEquals(24, result.precipitationProbabilities.size)
        assertEquals(24, result.precipitationAmountsMm.size)
        assertEquals(24, result.conditions.size)
        assertEquals(34.0, result.temperatures[23] ?: error("missing hour 24"), 0.001)
        assertEquals(WeatherCondition.CLEAR, result.conditions[23])
        assertEquals(now, result.startInstant)
    }

    @Test
    fun `home next24h pads incomplete forecast without duplicating old values`() {
        val forecast = forecastOf(
            WeatherModel.GFS to hourly(
                temperatures = listOf(12.0, 13.0),
                precipitationProbabilities = listOf(30, 40),
                precipitationAmounts = listOf(0.0, 0.0)
            )
        )
        val result = ForecastAggregates.next24h(forecast, now, includeConditions = true)
        assertEquals(24, result.temperatures.size)
        assertEquals(13.0, result.temperatures[1] ?: error("missing hour 2"), 0.001)
        assertNull(result.temperatures[23])
        assertNull(result.conditions[23])
        assertEquals(12, ForecastAggregates.next12h(forecast, now).temperatures.size)
    }

    @Test
    fun `condition actuelle et première case du mini forecast partagent le même diagnostic`() {
        val forecast = forecastOf(
            WeatherModel.GFS to hourly(listOf(18.0), listOf(0), listOf(0.0), listOf(0)),
            WeatherModel.ECMWF to hourly(listOf(18.0,18.0), listOf(0,100), listOf(0.0,2.0), listOf(3,61))
        )
        val current = ForecastAggregates.currentConditionDecision(forecast, now)
        val strip = ForecastAggregates.next24h(forecast, now, includeConditions = true)
        assertEquals(strip.conditionDiagnostics.first(), current)
        assertEquals(strip.conditions.first(), current.condition)
        assertEquals(ConditionStatus.AMBIGUOUS, current.status)
        assertEquals(now, current.timeWindow?.start)
        assertEquals(now.plusSeconds(3600), current.timeWindow?.endExclusive)
        assertEquals(ConditionWindowKind.HOURLY, current.timeWindow?.kind)
    }

    @Test
    fun `precipitation only home condition uses next hour and never past rain`() {
        val forecast = forecastOf(WeatherModel.GFS to hourly(
            temperatures = listOf(12.0, 12.0),
            precipitationProbabilities = listOf(0, 90),
            precipitationAmounts = listOf(0.0, 2.0)
        ))
        val result = ForecastAggregates.currentConditionDecision(forecast, now)
        assertEquals(WeatherCondition.RAIN, result.condition)
        assertEquals(ConditionWindowKind.HOURLY, result.timeWindow?.kind)
        assertEquals(now, result.timeWindow?.start)
        assertEquals(now.plusSeconds(3600), result.timeWindow?.endExclusive)
        assertTrue(ConditionReason.UPCOMING_HOUR_PRECIPITATION in result.reasons ||
            result.origin == ConditionOrigin.MODEL_CONSENSUS)
        assertEquals(90, ForecastAggregates.next12h(forecast, now).precipitationProbabilities.first())
    }

    @Test
    fun `mixed native WMO and derived rain share the future slot`() {
        val forecast = forecastOf(
            WeatherModel.GFS to hourly(listOf(12.0, 12.0), listOf(0, 40), listOf(0.0, 0.0), listOf(3, null)),
            WeatherModel.ICON_GLOBAL to hourly(listOf(12.0, 12.0), listOf(0, 90), listOf(0.0, 3.0))
        )
        val result = ForecastAggregates.currentConditionDecision(forecast, now)
        assertEquals(ConditionWindowKind.HOURLY, result.timeWindow?.kind)
        assertEquals(now, result.timeWindow?.start)
    }

    @Test
    fun `home does not reuse previous rain if H plus one is missing`() {
        val forecast = forecastOf(WeatherModel.GFS to hourly(
            temperatures = listOf(12.0),
            precipitationProbabilities = listOf(90),
            precipitationAmounts = listOf(2.0)
        ))
        val result = ForecastAggregates.next12h(forecast, now, true)
        assertNull(result.conditions.first())
        assertNull(result.precipitationProbabilities.first())
        assertNull(result.precipitationAmountsMm.first())
    }

    @Test
    fun `native WMO consensus is estimated when a family has no usable slot`() {
        val forecast = forecastOf(
            WeatherModel.GFS to hourly(listOf(12.0), listOf(40), listOf(0.0), listOf(3)),
            WeatherModel.ECMWF to hourly(listOf(12.0), listOf(40), listOf(0.0), listOf(3)),
            WeatherModel.ICON_GLOBAL to hourly(listOf(12.0), listOf(90), listOf(2.0))
        )
        val result = ForecastAggregates.currentConditionDecision(forecast, now)
        assertEquals(ConditionStatus.ESTIMATED, result.status)
        assertEquals(2.0 / 3, result.coverage, 1e-9)
        assertEquals(ConditionWindowKind.HOURLY, result.timeWindow?.kind)
    }

    @Test
    fun `une échéance sans météo conserve un diagnostic explicite et aligné`() {
        val forecast = forecastOf(WeatherModel.GFS to hourly(
            temperatures = listOf(19.0),
            precipitationProbabilities = listOf(null),
            precipitationAmounts = listOf(null)
        ))
        val current = ForecastAggregates.currentConditionDecision(forecast, now)
        assertNull(current.condition)
        assertEquals(ConditionStatus.UNAVAILABLE, current.status)
        assertEquals(now, current.timeWindow?.start)
        assertEquals(now.plusSeconds(3600), current.timeWindow?.endExclusive)
        assertEquals(current, ForecastAggregates.next12h(forecast, now, true).conditionDiagnostics.first())
    }

    private fun hourly(
        temperatures: List<Double?>,
        precipitationProbabilities: List<Int?>,
        precipitationAmounts: List<Double?>,
        weatherCodes: List<Int?> = List(temperatures.size) { null },
        cloudCover: List<Int?> = List(temperatures.size) { null }
    ): HourlyForecast = HourlyForecast(
        timestamps = temperatures.indices.map { now.plusSeconds(it * 3_600L) },
        temperature2m = temperatures,
        precipitation = precipitationAmounts,
        windSpeed10m = List(temperatures.size) { null },
        weatherCode = weatherCodes,
        precipitationProbability = precipitationProbabilities,
        cloudCover = cloudCover
    )

    private fun forecastOf(
        vararg series: Pair<WeatherModel, HourlyForecast>
    ): CityForecast = CityForecast(
        city = City(
            id = "1",
            name = "Paris",
            country = "France",
            latitude = 48.85,
            longitude = 2.35
        ),
        seriesByModel = series.associate { (model, hourly) ->
            model to ForecastSeries(
                model = model,
                hourly = hourly,
                daily = DailyForecast(
                    dates = emptyList(),
                    tempMax = emptyList(),
                    tempMin = emptyList(),
                    precipitationSum = emptyList(),
                    windSpeedMax = emptyList()
                )
            )
        }
    )
}
