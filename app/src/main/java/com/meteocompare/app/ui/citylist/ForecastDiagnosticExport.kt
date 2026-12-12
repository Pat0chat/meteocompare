package com.meteocompare.app.ui.citylist

import com.meteocompare.app.core.util.resolveZoneOrUtc
import com.meteocompare.app.domain.model.ConfidenceScore
import com.meteocompare.app.domain.model.DailyForecast
import com.meteocompare.app.domain.model.DayConfidence
import com.meteocompare.app.domain.model.ForecastCalibrationProfile
import com.meteocompare.app.domain.model.ForecastDisplayHorizon
import com.meteocompare.app.domain.model.ForecastEngine
import com.meteocompare.app.domain.model.ForecastEngineContext
import com.meteocompare.app.domain.model.HourlyForecast
import com.meteocompare.app.domain.model.PrecipitationConfidence
import com.meteocompare.app.domain.model.PrecipitationConsensusMeta
import com.meteocompare.app.domain.model.ScenarioGustChange
import com.meteocompare.app.domain.model.ScenarioHour
import com.meteocompare.app.domain.model.ScenarioMember
import com.meteocompare.app.domain.model.ScenarioWindow
import com.meteocompare.app.domain.model.WeatherScenario
import com.meteocompare.app.domain.model.modelAvailability
import com.meteocompare.app.domain.usecase.ConfidenceCalculator
import com.meteocompare.app.domain.usecase.ForecastConsensus
import com.meteocompare.app.domain.usecase.SunshineEstimate
import com.meteocompare.app.domain.usecase.estimatedHourlySunshineDetailsFromModels
import com.meteocompare.app.domain.usecase.estimatedSunshineDetails
import com.meteocompare.app.domain.usecase.solarModelDiagnostics
import com.meteocompare.app.domain.util.ConditionDecision
import com.meteocompare.app.domain.util.ConditionAgreementDetails
import com.meteocompare.app.domain.util.ConditionVoteDetail
import com.meteocompare.app.domain.util.ConditionDecisionEngine
import com.meteocompare.app.domain.util.ConditionTimeWindow
import com.meteocompare.app.domain.util.ConvectiveHour
import com.meteocompare.app.domain.util.DailyConditionPeriod
import com.meteocompare.app.domain.util.DailyConvectivePotential
import com.meteocompare.app.domain.util.DailyPrecipitationPeak
import com.meteocompare.app.domain.util.ForecastAggregates
import com.meteocompare.app.domain.util.HourlyForecastAggregate
import com.meteocompare.app.domain.util.HourlyPrecipitationPeak
import com.meteocompare.app.domain.util.forecastSolarWindow
import com.meteocompare.app.ui.citydetail.DisplayMode
import com.meteocompare.app.ui.citydetail.MetricConsensus
import com.meteocompare.app.ui.citydetail.SimplifiedTimelinePoint
import com.meteocompare.app.ui.citydetail.buildSimplifiedTimeline
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Versioned, language-independent diagnostic export. Uses the production engines;
 * no network access, no UI formatting/rounding, no reflection or raw API errors.
 * Only invoked from the explicit Home export action. */
internal object ForecastDiagnosticExport {
    fun fileName(cityName: String, calculatedAt: Instant): String {
        val safeName = cityName.replace(Regex("[^\\p{L}\\p{N}._-]+"), "_")
            .trim('.', '_', '-').take(60).ifBlank { "locality" }
        val time = calculatedAt.toString().replace(':', '-')
        return "meteocompare-${safeName}-${time}.json"
    }

    fun build(
        loaded: ForecastState.Loaded,
        calibratedContext: ForecastEngineContext,
        exportedAt: Instant,
        appVersion: String,
        confidenceCalculator: ConfidenceCalculator,
        cachedHistory: JsonElement? = null
    ): JsonObject {
        val snapshot = requireNotNull(loaded.exportSnapshot)
        val forecast = snapshot.forecast
        val now = requireNotNull(loaded.calculatedAt)
        val selected = snapshot.engineContext
        val zone = resolveZoneOrUtc(forecast.city.timezone)
        val scope = forecast.conditionModelScope
        val dates = forecast.seriesByModel.values.flatMap { series ->
            series.daily.dates + series.hourly.timestamps.map { it.atZone(zone).toLocalDate() }
        }.distinct().sorted().filterNot { it < now.atZone(zone).toLocalDate() }
            .take(ForecastDisplayHorizon.DAYS)
        val windows = (dates + dates.map { it.plusDays(1) }).distinct()
            .associateWith { forecastSolarWindow(forecast, it) }
        fun solar(date: LocalDate) = windows[date] ?: forecastSolarWindow(forecast, date)
        val models = (forecast.seriesByModel.keys + forecast.errors.keys).sortedBy { it.name }
        val raw = models.associateWith { model ->
            val series = forecast.seriesByModel[model]
            obj(
                "apiKey" to model.apiKey,
                "family" to ForecastConsensus.groupFor(model),
                "availability" to forecast.modelAvailability(model),
                "nominalForecastDays" to model.maxForecastDays,
                "nativeStepMinutes" to model.nativeStepMinutes,
                "effectiveHourlyEndExclusive" to scope.hourlyEndByModel[model],
                "effectiveDailyEndExclusive" to scope.dailyEndByModel[model],
                "hourly" to series?.hourly,
                "daily" to series?.daily,
                // Arrays are aligned with the raw timestamps, not shifted or deduplicated.
                "modelHourlyDecisions" to series?.hourly?.let { hourly ->
                    hourly.timestamps.indices.map { index ->
                        obj("atTimestamp" to ConditionDecisionEngine.hourly(hourly, index),
                            "upcomingHour" to ConditionDecisionEngine.upcomingHour(hourly, index))
                    }
                },
                "modelDailyDecisions" to series?.let {
                    dates.associate { date -> date.toString() to DailyConditionPeriod.entries.associateWith { period ->
                        ConditionDecisionEngine.period(it, date, zone, period,
                            solar(date), solar(date.plusDays(1)))
                    } }
                }
            )
        }
        val engines = ForecastEngine.entries.associateWith { engine ->
            val context = when {
                engine == selected.engine -> selected
                engine == ForecastEngine.ADAPTIVE || engine == ForecastEngine.CALIBRATION ->
                    calibratedContext.withEngine(engine)
                else -> ForecastEngineContext(engine = engine)
            }
            val hourly = buildSimplifiedTimeline(forecast, DisplayMode.HOURLY, now, context,
                hourlyHorizonHours = ForecastDisplayHorizon.GRAPHIC_HOURS, captureConditionVotes = true)
            val daily = buildSimplifiedTimeline(forecast, DisplayMode.DAILY, now, context,
                dailyHorizonDays = ForecastDisplayHorizon.DAYS, captureConditionVotes = true)
            obj(
                "context" to context,
                "contextOrigin" to when {
                    engine == selected.engine -> "CAPTURED_HOME"
                    engine == ForecastEngine.ADAPTIVE || engine == ForecastEngine.CALIBRATION ->
                        if (selected.engine == ForecastEngine.ADAPTIVE || selected.engine == ForecastEngine.CALIBRATION)
                            "CAPTURED_SHARED_CALIBRATION" else "LOCAL_CALIBRATION_AT_EXPORT"
                    else -> "UNCALIBRATED"
                },
                "currentTemperatureC" to confidenceCalculator.currentTemperature(forecast, now, context),
                "currentApparentTemperatureC" to confidenceCalculator.currentApparentTemperature(forecast, now, context),
                "currentCloudCoverPercent" to confidenceCalculator.currentCloudCover(forecast, now, context),
                "next24h" to ForecastAggregates.next24h(forecast, now, true, context, captureConditionVotes = true),
                "hourlyTimeline" to hourly,
                "dailyTimeline" to daily,
                "dayConfidence" to dates.map { confidenceCalculator.dayConfidence(forecast, it, context) }
            )
        }
        // Solar estimates are model-derived, independent of the selected numeric engine.
        val instants = forecast.seriesByModel.values.flatMap { it.hourly.timestamps }.distinct().sorted()
        val hourStart = now.atZone(zone).withMinute(0).withSecond(0).withNano(0).toInstant()
        val hours = instants.filter { it >= hourStart && it < hourStart.plusSeconds(ForecastDisplayHorizon.GRAPHIC_HOURS * 3600L) }
        return obj(
            "schemaVersion" to 7,
            "appVersion" to appVersion,
            "exportedAt" to exportedAt,
            "calculatedAt" to now,
            "fetchedAt" to forecast.fetchedAt,
            "selectedEngine" to selected.engine,
            "locality" to obj("name" to forecast.city.name, "country" to forecast.city.country,
                "latitude" to forecast.city.latitude, "longitude" to forecast.city.longitude,
                "timezone" to forecast.city.timezone, "effectiveTimezone" to zone.id),
            "semantics" to obj(
                "temperature" to "degC", "precipitation" to "mm", "wind" to "km/h",
                "cloudAndProbability" to "percent (0-100)", "pressure" to "hPa", "cape" to "J/kg",
                "rawSunshineDuration" to "seconds", "estimatedSunHours" to "hours", "DNI" to "W/m2",
                "time" to "UTC ISO-8601 instants; daily dates are local civil dates",
                "rawHourly" to "Precipitation, sunshine, DNI and wet WMO refer to the preceding hour; sky WMO and temperature are instantaneous. Raw columns use original indices; empty columns are unavailable.",
                "timelineHourly" to "Precipitation and condition concern the upcoming slot; see diagnostic timeWindow. Missing slots are not interpolated.",
                "null" to "missing, unavailable, not applicable or non-finite numeric input; never zero",
                "confidence" to "Agreement and coverage are not calibrated probabilities of accuracy.",
                "sunshineBounds" to "Evidence bounds, not statistical confidence intervals. Family dispersion is the range of family central values; daily central is the sum of the hourly central estimates.",
                "conditionAgreement" to "Selected exact condition support among expected families; sky mode support conditional on sky evidence; strongest precipitation type support conditional on wet evidence, including unknown phases in its denominator. Raw weights are uncalibrated family-balanced shares; for periods they are multiplied by actual temporal coverage, except a separately labelled daily WMO maximum fallback when no dominant hourly evidence exists. Effective weights are used for the hierarchy. Hierarchical sky agreement includes adjacent ordinal sky categories, not fog or optical veil.",
                "precipitationAmountEvidence" to "ZERO = 0 mm; TRACE = strictly positive up to 0.1 mm; MEASURABLE = above 0.1 mm. PoP refers to strictly above 0.1 mm; trace is not proof of drizzle. MIXED = conflicting known quantity categories without a selected majority trace or measurable category; UNKNOWN = insufficient quantity evidence. The central amount is independent of the wet/dry categorical scenario.",
                "parentConditionAgreement" to "Raw supporting family mass / expected families; liquid and snow exclude unknown phase and thunderstorms; other wet or dry conditions use occurrence. Generic exact agreement and native support are not applicable (null).",
                "strongDivergences" to "Available component convergence scores at or below 40; ordered from lowest. Descriptive, not a weather alert.",
                "precipitationType" to "A generic type means wet occurrence was selected but no concrete subtype had a strict majority of effective wet weight; generic labels are not native WMO codes.",
                "significantEpisodes" to "Contiguous hourly intervals; at least two independent families and at least half the eligible family mass each hour. Conditional amount is liquid-equivalent, not snow depth or probability. CAPE is ancillary, never a thunderstorm vote alone.",
                "convergenceDimensions" to "Legacy overallPercent retained; comprehensiveConvergencePercent averages available temperature extrema, occurrence, amount, wind, gust and native daily wet maximum type scores. None are accuracy probabilities.",
                "solarSlotPhase" to "Full upcoming interval: DAY, NIGHT, SUNRISE_TRANSITION, SUNSET_TRANSITION, BOTH_TRANSITIONS or UNKNOWN; isNight still refers to its start.",
                "currentSlot" to "Home, widgets and timeline use the city-local hour containing the calculation instant; no rounding forward.",
                "publicCondition" to "Public interpretation of the same interval; technical condition, status and votes are unchanged. Trace-only liquid evidence can be secondary to sky; likely precipitation requires unrounded probability >= 0.60 and positive measurable central amount; possible precipitation uses sufficiently covered independent sky, including zero central amounts at low risk. Selected snow, freezing rain and thunderstorm remain possible when central amount is zero. Daily wet drizzle may use its liquid parent; dry ambiguous periods can use day/night sky context. Thresholds are descriptive and not calibrated.",
                "skyVoteShares" to "Conditional effective sky-selection shares; independent cloud votes are labelled INDEPENDENT_EVIDENCE when there is no selected technical sky. Not a precipitation probability.",
                "scenarioWindows" to "Twelve upcoming elapsed hours. wetWindows is the union of technical wet votes; eventWindows excludes ordinary liquid traces and includes explicit possible events. fogWindows is the union of classified fog slots. Windows are possibilities across members, not continuous rain guarantees. Scenario support is family-balanced, not a weather probability. FOG and UNDETERMINED are explicit scenario kinds.",
                "horizon" to "Last usable physical row, not padded timestamps, sunrise or probability-only rows; trailing outages cannot be distinguished from actual run end."
            ),
            "homeDisplayed" to loaded,
            "rawModels" to raw,
            "eligibleConditionModelsByHour" to hours.associate { it.toString() to scope.at(it) },
            "eligibleConditionModelsByDay" to dates.associate { it.toString() to scope.on(it) },
            "sunshine" to obj(
                "hourly" to hours.associate { it.toString() to estimatedHourlySunshineDetailsFromModels(
                    forecast, it, solar(it.atZone(zone).toLocalDate())) },
                "daily" to dates.associate { it.toString() to estimatedSunshineDetails(forecast, it) },
                "eligibleModelsByHour" to hours.associate { it.toString() to scope.solarAt(it) },
                "modelDiagnosticsByHour" to hours.associate { it.toString() to solarModelDiagnostics(forecast, it, solar(it.atZone(zone).toLocalDate())) }
            ),
            "engines" to engines,
            "historicalWeather" to cachedHistory
        )
    }

    private fun obj(vararg fields: Pair<String, Any?>): JsonObject =
        JsonObject(fields.associate { (key, value) -> key to json(value) })

    // Explicit, stable field names survive R8 and do not expose private/internal fields.
    // JSON has no NaN or infinity; a missing numeric value is always null, never 0.
    private fun json(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is JsonElement -> value
        is String -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Double -> if (value.isFinite()) JsonPrimitive(value) else JsonNull
        is Float -> if (value.isFinite()) JsonPrimitive(value) else JsonNull
        is Number -> JsonPrimitive(value)
        is Enum<*> -> JsonPrimitive(value.name)
        is Instant, is LocalDate, is LocalDateTime, is LocalTime, is ZoneId -> JsonPrimitive(value.toString())
        is Iterable<*> -> JsonArray(value.map(::json))
        is Map<*, *> -> JsonObject(value.entries.associate { (key, entry) ->
            val name = when (key) {
                is Enum<*> -> key.name
                is String, is Int -> key.toString()
                else -> error("Unsupported diagnostic map key")
            }
            name to json(entry)
        })
        is PrecipitationConfidence -> {
            val specific = when (value) {
                is PrecipitationConfidence.NoRain -> obj("kind" to "NO_RAIN", "maxAmountMm" to value.maxAmountMm)
                is PrecipitationConfidence.Rain -> obj("kind" to "RAIN", "minMm" to value.minMm,
                    "maxMm" to value.maxMm, "meanMm" to value.meanMm)
                is PrecipitationConfidence.Divided -> obj("kind" to "DIVIDED", "modelsForRain" to value.modelsForRain,
                    "modelsAgainstRain" to value.modelsAgainstRain, "rainMinMm" to value.rainMinMm,
                    "rainMaxMm" to value.rainMaxMm, "rainMeanMm" to value.rainMeanMm)
            }
            JsonObject(specific + obj("percent" to value.percent, "modelCount" to value.modelCount,
                "convergencePercent" to value.convergencePercent,
                "amountConvergencePercent" to value.amountConvergencePercent, "meta" to value.meta))
        }
        is HourlyForecast -> obj(
            "timestamps" to value.timestamps,
            "temperature2m" to value.temperature2m,
            "precipitation" to value.precipitation,
            "windSpeed10m" to value.windSpeed10m,
            "weatherCode" to value.weatherCode,
            "windDirection10m" to value.windDirection10m,
            "precipitationProbability" to value.precipitationProbability,
            "cloudCover" to value.cloudCover,
            "cloudCoverLow" to value.cloudCoverLow,
            "cloudCoverMid" to value.cloudCoverMid,
            "cloudCoverHigh" to value.cloudCoverHigh,
            "sunshineDuration" to value.sunshineDuration,
            "directNormalIrradiance" to value.directNormalIrradiance,
            "windGusts10m" to value.windGusts10m,
            "apparentTemperature" to value.apparentTemperature,
            "pressureMsl" to value.pressureMsl,
            "relativeHumidity2m" to value.relativeHumidity2m,
            "dewPoint2m" to value.dewPoint2m,
            "cape" to value.cape
        )
        is DailyForecast -> obj(
            "dates" to value.dates,
            "tempMax" to value.tempMax,
            "tempMin" to value.tempMin,
            "precipitationSum" to value.precipitationSum,
            "windSpeedMax" to value.windSpeedMax,
            "weatherCode" to value.weatherCode,
            "windDirection10mDominant" to value.windDirection10mDominant,
            "precipitationProbabilityMax" to value.precipitationProbabilityMax,
            "windGustsMax" to value.windGustsMax,
            "sunrise" to value.sunrise,
            "sunset" to value.sunset
        )
        is ForecastEngineContext -> obj(
            "engine" to value.engine,
            "calibrationByVariable" to value.calibrationByVariable,
            "calibrationByLeadDay" to value.calibrationByLeadDay,
            "localWeightsByVariable" to value.localWeightsByVariable
        )
        is ForecastCalibrationProfile -> obj(
            "bias" to value.bias,
            "score" to value.score,
            "standardDeviation" to value.standardDeviation,
            "meanAbsoluteError" to value.meanAbsoluteError,
            "sampleSize" to value.sampleSize,
            "observedWetDays" to value.observedWetDays,
            "forecastWetDays" to value.forecastWetDays,
            "leadDay" to value.leadDay,
            "wetHitBias" to value.wetHitBias,
            "wetHitScore" to value.wetHitScore,
            "wetHitStandardDeviation" to value.wetHitStandardDeviation,
            "wetHitMeanAbsoluteError" to value.wetHitMeanAbsoluteError,
            "wetHitSampleSize" to value.wetHitSampleSize
        )
        is SimplifiedTimelinePoint -> obj(
            "instant" to value.instant,
            "date" to value.date,
            "temperatureC" to value.temperatureC,
            "apparentTemperatureC" to value.apparentTemperatureC,
            "apparentTemperatureMinAcrossModels" to value.apparentTemperatureMinAcrossModels,
            "apparentTemperatureMaxAcrossModels" to value.apparentTemperatureMaxAcrossModels,
            "apparentTemperatureModelCount" to value.apparentTemperatureModelCount,
            "apparentMinC" to value.apparentMinC,
            "apparentMaxC" to value.apparentMaxC,
            "apparentMinMinAcrossModels" to value.apparentMinMinAcrossModels,
            "apparentMinMaxAcrossModels" to value.apparentMinMaxAcrossModels,
            "apparentMinModelCount" to value.apparentMinModelCount,
            "apparentMaxMinAcrossModels" to value.apparentMaxMinAcrossModels,
            "apparentMaxMaxAcrossModels" to value.apparentMaxMaxAcrossModels,
            "apparentMaxModelCount" to value.apparentMaxModelCount,
            "pressureHpa" to value.pressureHpa,
            "pressureMinAcrossModels" to value.pressureMinAcrossModels,
            "pressureMaxAcrossModels" to value.pressureMaxAcrossModels,
            "pressureModelCount" to value.pressureModelCount,
            "humidityPercent" to value.humidityPercent,
            "humidityMinAcrossModels" to value.humidityMinAcrossModels,
            "humidityMaxAcrossModels" to value.humidityMaxAcrossModels,
            "humidityModelCount" to value.humidityModelCount,
            "dewPointC" to value.dewPointC,
            "dewPointMinAcrossModels" to value.dewPointMinAcrossModels,
            "dewPointMaxAcrossModels" to value.dewPointMaxAcrossModels,
            "dewPointModelCount" to value.dewPointModelCount,
            "tempMinC" to value.tempMinC,
            "tempMaxC" to value.tempMaxC,
            "temperatureMinAcrossModels" to value.temperatureMinAcrossModels,
            "temperatureMaxAcrossModels" to value.temperatureMaxAcrossModels,
            "tempMinMinAcrossModels" to value.tempMinMinAcrossModels,
            "tempMinMaxAcrossModels" to value.tempMinMaxAcrossModels,
            "tempMinModelCount" to value.tempMinModelCount,
            "precipitationPercent" to value.precipitationPercent,
            "precipitationSource" to value.precipitationSource,
            "precipitationModelCount" to value.precipitationModelCount,
            "wetModelCount" to value.wetModelCount,
            "precipitationMm" to value.precipitationMm,
            "precipitationConditionalMm" to value.precipitationConditionalMm,
            "precipitationExpectedMm" to value.precipitationExpectedMm,
            "precipitationMinAcrossModelsMm" to value.precipitationMinAcrossModelsMm,
            "precipitationMaxAcrossModelsMm" to value.precipitationMaxAcrossModelsMm,
            "precipitationAmountModelCount" to value.precipitationAmountModelCount,
            "precipitationProbabilityModelCount" to value.precipitationProbabilityModelCount,
            "precipitationAmountConvergencePercent" to value.precipitationAmountConvergencePercent,
            "precipitationProbabilityMin" to value.precipitationProbabilityMin,
            "precipitationProbabilityMax" to value.precipitationProbabilityMax,
            "cloudCoverPercent" to value.cloudCoverPercent,
            "estimatedSunHours" to value.estimatedSunHours,
            "cloudCoverMinAcrossModels" to value.cloudCoverMinAcrossModels,
            "cloudCoverMaxAcrossModels" to value.cloudCoverMaxAcrossModels,
            "cloudCoverModelCount" to value.cloudCoverModelCount,
            "windKmh" to value.windKmh,
            "windMinAcrossModels" to value.windMinAcrossModels,
            "windMaxAcrossModels" to value.windMaxAcrossModels,
            "windGustKmh" to value.windGustKmh,
            "windGustMinAcrossModels" to value.windGustMinAcrossModels,
            "windGustMaxAcrossModels" to value.windGustMaxAcrossModels,
            "windGustModelCount" to value.windGustModelCount,
            "windDirectionDeg" to value.windDirectionDeg,
            "condition" to value.condition,
            "conditionDiagnostic" to value.conditionDiagnostic,
            "dayCondition" to value.dayCondition,
            "dayConditionDiagnostic" to value.dayConditionDiagnostic,
            "nightCondition" to value.nightCondition,
            "nightConditionDiagnostic" to value.nightConditionDiagnostic,
            "uvIndex" to value.uvIndex,
            "isNight" to value.isNight,
            "solarSlotPhase" to value.solarSlotPhase,
            "centralAmountAudit" to centralAmountAudit(value.precipitationPercent, value.precipitationProbabilityRaw, value.precipitationMm, value.precipitationConditionalMm, value.precipitationExpectedMm),
            "modelCount" to value.modelCount,
            "familyCount" to value.familyCount,
            "temperatureModelCount" to value.temperatureModelCount,
            "windModelCount" to value.windModelCount,
            "conditionModelCount" to value.conditionModelCount,
            "hasMultiModelEvidence" to value.hasMultiModelEvidence,
            "consensusPercent" to value.consensusPercent,
            "consensusLevel" to value.consensusLevel,
            "metricConsensus" to value.metricConsensus,
            "divergenceReasons" to value.divergenceReasons,
            "precipitationPeak" to value.precipitationPeak,
            "convectivePotential" to value.convectivePotential
        )
        is MetricConsensus -> obj(
            "metric" to value.metric,
            "percent" to value.percent,
            "modelCount" to value.modelCount,
            "level" to value.level,
            "minimum" to value.minimum,
            "maximum" to value.maximum,
            "isDivergent" to value.isDivergent
        )
        is ConditionDecision -> {
            val public = com.meteocompare.app.domain.util.publicForecastCondition(value.condition, value)
            obj(
                "condition" to value.condition,
                "status" to value.status,
                "origin" to value.origin,
                "coverage" to value.coverage,
                "agreement" to value.agreement,
                "alternatives" to value.alternatives,
                "reasons" to value.reasons,
                "notablePhenomenon" to value.notablePhenomenon,
                "timeWindow" to value.timeWindow,
                "precipitationEvidence" to value.precipitationEvidence,
                "amountEvidence" to value.amountEvidence,
                "agreementDetails" to value.agreementDetails,
                "votes" to value.votes,
                "skyCondition" to value.skyCondition,
                "skyVoteShares" to value.skyVoteShares,
                "skySelectionReason" to value.skySelectionReason,
                "periodSkyConditions" to value.periodSkyConditions,
                "centralPrecipitationMm" to value.centralPrecipitationMm,
                "precipitationProbabilityRaw" to value.precipitationProbabilityRaw,
                "centralCloudPercent" to value.centralCloudPercent,
                "publicCondition" to public.condition,
                "publicQualifier" to public.qualifier,
                "publicSecondaryCondition" to public.secondaryCondition,
                "significantEpisodes" to value.significantEpisodes
            )
        }
        is com.meteocompare.app.domain.util.SignificantPrecipitationEpisode -> obj(
            "condition" to value.condition, "start" to value.start, "endExclusive" to value.endExclusive,
            "minimumFamilySupport" to value.minimumFamilySupport, "minimumSupportingFamilies" to value.minimumSupportingFamilies,
            "conditionalWaterEquivalentMm" to value.conditionalWaterEquivalentMm, "maximumCapeJkg" to value.maximumCapeJkg
        )
        is ConditionAgreementDetails -> obj(
            "occurrenceAgreement" to value.occurrenceAgreement,
            "skyAgreement" to value.skyAgreement,
            "phaseAgreement" to value.phaseAgreement,
            "nativeSupport" to value.nativeSupport,
            "uncertainShare" to value.uncertainShare,
            "traceShare" to value.traceShare,
            "measurableShare" to value.measurableShare,
            "amountCoverage" to value.amountCoverage,
            "wetShare" to value.wetShare,
            "dryShare" to value.dryShare,
            "skyCoverage" to value.skyCoverage,
            "hierarchicalSkyAgreement" to value.hierarchicalSkyAgreement,
            "occurrenceCorroborated" to value.occurrenceCorroborated,
            "zeroShare" to value.zeroShare,
            "snowWithAmountShare" to value.snowWithAmountShare,
            "thunderstormWithAmountShare" to value.thunderstormWithAmountShare,
            "freezingWithAmountShare" to value.freezingWithAmountShare,
            "parentConditionAgreement" to value.parentConditionAgreement
        )
        is ConditionVoteDetail -> obj(
            "model" to value.model, "family" to ForecastConsensus.groupFor(value.model),
            "condition" to value.condition, "occurrence" to value.occurrence,
            "amount" to value.amount, "native" to value.native, "eligible" to value.eligible,
            "rawWeight" to value.rawWeight, "occurrenceWeight" to value.occurrenceWeight,
            "skyWeight" to value.skyWeight,
            "skyCondition" to value.skyCondition,
            "independentSkyWeight" to value.independentSkyWeight,
            "amountWeight" to value.amountWeight,
            "temporalCoverage" to value.temporalCoverage
        )
        is ConditionTimeWindow -> obj(
            "start" to value.start,
            "endExclusive" to value.endExclusive,
            "zone" to value.zone,
            "kind" to value.kind
        )
        is DayConfidence -> obj(
            "date" to value.date,
            "tempMax" to value.tempMax,
            "tempMin" to value.tempMin,
            "precipitation" to value.precipitation,
            "windMax" to value.windMax,
            "windGustMax" to value.windGustMax,
            "overallPercent" to value.overallPercent,
            "comprehensiveConvergencePercent" to value.comprehensiveConvergencePercent,
            "strongDivergences" to value.strongDivergences,
            "occurrenceConvergencePercent" to value.occurrenceConvergencePercent,
            "intensityConvergencePercent" to value.intensityConvergencePercent,
            "dailyWetTypeConvergencePercent" to value.dailyWetTypeConvergencePercent,
            "convergencePercent" to value.convergencePercent
        )
        is ConfidenceScore -> obj(
            "percent" to value.percent,
            "minValue" to value.minValue,
            "maxValue" to value.maxValue,
            "meanValue" to value.meanValue,
            "stdDev" to value.stdDev,
            "modelCount" to value.modelCount,
            "familyCount" to value.familyCount,
            "convergencePercent" to value.convergencePercent
        )
        is PrecipitationConsensusMeta -> obj(
            "probabilityPercent" to value.probabilityPercent,
            "probabilityRaw" to value.probabilityRaw,
            "conditionalAmountMm" to value.conditionalAmountMm,
            "expectedAmountMm" to value.expectedAmountMm,
            "centralAmountMm" to value.centralAmountMm,
            "convergencePercent" to value.convergencePercent,
            "amountConvergencePercent" to value.amountConvergencePercent,
            "familyCount" to value.familyCount
        )
        is WeatherScenario -> obj(
            "kind" to value.kind,
            "timing" to value.timing,
            "modelCount" to value.modelCount,
            "totalModelCount" to value.totalModelCount,
            "temperatureMinC" to value.temperatureMinC,
            "temperatureMaxC" to value.temperatureMaxC,
            "precipitationMinMm" to value.precipitationMinMm,
            "precipitationMaxMm" to value.precipitationMaxMm,
            "cloudCoverMinPercent" to value.cloudCoverMinPercent,
            "cloudCoverMaxPercent" to value.cloudCoverMaxPercent,
            "gustMinKmh" to value.gustMinKmh,
            "gustMaxKmh" to value.gustMaxKmh,
            "voteSharePercent" to value.voteSharePercent,
            "familyCount" to value.familyCount,
            "totalFamilyCount" to value.totalFamilyCount,
            "hiddenVariantCount" to value.hiddenVariantCount,
            "hiddenModelCount" to value.hiddenModelCount,
            "traceWindows" to value.traceWindows,
            "measurableWindows" to value.measurableWindows,
            "dominantSkyKind" to value.dominantSkyKind,
            "startInstant" to value.startInstant,
            "members" to value.members,
            "wetWindows" to value.wetWindows,
            "eventWindows" to value.eventWindows,
            "fogWindows" to value.fogWindows,
            "gustChange" to value.gustChange
        )
        is ScenarioWindow -> obj(
            "startOffset" to value.startOffset,
            "endOffset" to value.endOffset
        )
        is ScenarioHour -> obj(
            "offset" to value.offset,
            "temperatureC" to value.temperatureC,
            "precipitationMm" to value.precipitationMm,
            "cloudPercent" to value.cloudPercent,
            "gustKmh" to value.gustKmh,
            "wet" to value.wet,
            "condition" to value.condition,
            "possibleEvent" to value.possibleEvent
        )
        is ScenarioMember -> obj(
            "model" to value.model,
            "hours" to value.hours,
            "wetWindows" to value.wetWindows,
            "gustChange" to value.gustChange
        )
        is ScenarioGustChange -> obj(
            "increasing" to value.increasing,
            "earliestOffset" to value.earliestOffset,
            "latestOffset" to value.latestOffset
        )
        is SunshineEstimate -> obj(
            "hours" to value.hours,
            "sources" to value.sources,
            "extrapolated" to value.extrapolated,
            "lowerHours" to value.lowerHours,
            "upperHours" to value.upperHours,
            "familyCoverage" to value.familyCoverage,
            "familyMinHours" to value.familyMinHours,
            "familyMaxHours" to value.familyMaxHours,
            "dispersionFamilyCount" to value.dispersionFamilyCount,
            "familyHours" to value.familyHours
        )
        is DailyPrecipitationPeak -> obj(
            "byModel" to value.byModel,
            "medianMm" to value.medianMm,
            "minMm" to value.minMm,
            "maxMm" to value.maxMm,
            "completeModels" to value.completeModels,
            "strongest" to value.strongest
        )
        is HourlyPrecipitationPeak -> obj(
            "amountMm" to value.amountMm,
            "start" to value.start,
            "end" to value.end,
            "validHours" to value.validHours,
            "expectedHours" to value.expectedHours,
            "complete" to value.complete
        )
        is DailyConvectivePotential -> obj(
            "peakCape" to value.peakCape,
            "strongestSignal" to value.strongestSignal,
            "capeHours" to value.capeHours
        )
        is ConvectiveHour -> obj(
            "instant" to value.instant,
            "capeMedian" to value.capeMedian,
            "capeMin" to value.capeMin,
            "capeMax" to value.capeMax,
            "capeModelCount" to value.capeModelCount,
            "unstableModelCount" to value.unstableModelCount,
            "coLocatedWetModelCount" to value.coLocatedWetModelCount,
            "thunderstormModelCount" to value.thunderstormModelCount,
            "weatherCodeModelCount" to value.weatherCodeModelCount,
            "modelCount" to value.modelCount,
            "unstablePrecipitationModelCount" to value.unstablePrecipitationModelCount,
            "capeByModel" to value.capeByModel,
            "signal" to value.signal
        )
        is HourlyForecastAggregate -> obj(
            "startInstant" to value.startInstant,
            "temperatures" to value.temperatures,
            "precipitationProbabilities" to value.precipitationProbabilities,
            "precipitationAmountsMm" to value.precipitationAmountsMm,
            "conditions" to value.conditions,
            "cloudCoverPercents" to value.cloudCoverPercents,
            "conditionDiagnostics" to value.conditionDiagnostics
        )
        is ForecastState.Loaded -> obj(
            "today" to value.today,
            "currentTemp" to value.currentTemp,
            "apparentTemp" to value.apparentTemp,
            "currentCondition" to value.currentCondition,
            "currentConditionDecision" to value.currentConditionDecision,
            "currentCloudCover" to value.currentCloudCover,
            "fetchedAt" to value.fetchedAt,
            "calculatedAt" to value.calculatedAt,
            "sourceModels" to value.sourceModels,
            "next24hTemps" to value.next24hTemps,
            "next24hPrecipProb" to value.next24hPrecipProb,
            "next24hPrecipMm" to value.next24hPrecipMm,
            "next24hConditions" to value.next24hConditions,
            "next24hConditionDiagnostics" to value.next24hConditionDiagnostics,
            "next24hSunshineHours" to value.next24hSunshineHours,
            "next24hSunshineUncertain" to value.next24hSunshineUncertain,
            "next12hScenarios" to value.next12hScenarios,
            "hourlyStartTime" to value.hourlyStartTime,
            "hourlyStartInstant" to value.hourlyStartInstant,
            "sunrise" to value.sunrise,
            "sunset" to value.sunset,
            "windDirectionDeg" to value.windDirectionDeg,
            "currentDewPointC" to value.currentDewPointC
        )
        else -> error("Unsupported diagnostic value: ${value::class.simpleName}")
    }
}

/** Diagnostic only: expose the exact unrounded threshold input. */
internal fun centralAmountAudit(probability: Int?, rawProbability: Double?, central: Double?, conditional: Double?, expected: Double?): Map<String, Any?> =
    mapOf("roundedProbabilityPercent" to probability, "rawProbability" to rawProbability,
        "selectionThreshold" to 0.5, "centralMm" to central, "conditionalMm" to conditional,
        "expectedMm" to expected, "roundedThresholdDisagreement" to
            (probability == 50 && rawProbability != null && rawProbability < 0.5 && central == 0.0))
