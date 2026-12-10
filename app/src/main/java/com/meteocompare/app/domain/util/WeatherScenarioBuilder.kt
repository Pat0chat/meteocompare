package com.meteocompare.app.domain.util

import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.ForecastSeries
import com.meteocompare.app.domain.model.ForecastPhysicalLimits
import com.meteocompare.app.domain.model.PrecipitationThresholds
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.model.WeatherScenario
import com.meteocompare.app.domain.model.ScenarioHour
import com.meteocompare.app.domain.model.SCENARIO_HOUR_COUNT
import com.meteocompare.app.domain.model.ScenarioMember
import com.meteocompare.app.domain.model.WeatherScenarioKind
import com.meteocompare.app.domain.model.WeatherScenarioTiming
import com.meteocompare.app.domain.model.isScenarioHazard
import com.meteocompare.app.domain.usecase.ForecastConsensus
import java.time.Instant
import kotlin.math.roundToInt

/**
 * Regroupe les prévisions déterministes modèle par modèle en quelques scénarios
 * pédagogiques sur les 12 prochaines heures.
 *
 * Important : le soutien affichable est équilibré par familles de modèles et ne
 * doit jamais être interprété comme une probabilité météo. Des modèles issus de
 * familles proches peuvent partager des dépendances et ne constituent pas des
 * tirages indépendants.
 */
object WeatherScenarioBuilder {

    fun next12h(
        forecast: CityForecast,
        now: Instant = Instant.now(),
        maxScenarios: Int = 3
    ): List<WeatherScenario> {
        if (maxScenarios <= 0) return emptyList()

        val startInstant = HourlySampling.anchor(forecast, now)
        val modelSummaries = forecast.seriesByModel.mapNotNull { (model, series) ->
            summarizeModel(model, series, startInstant)
        }
        if (modelSummaries.isEmpty()) return emptyList()

        val totalModelCount = modelSummaries.size
        val familyWeights = ForecastConsensus.familyBalancedWeights(modelSummaries.map { it.model })
        val totalVoteWeight = familyWeights.values.sum().takeIf { it > 0.0 } ?: 1.0
        val totalFamilyCount = modelSummaries.map { ForecastConsensus.groupFor(it.model) }.distinct().size
        val groups = modelSummaries.groupBy { ScenarioKey(it.kind, it.timing) }
            .map { (key, models) ->
                Triple(key, models, models.sumOf { familyWeights[it.model] ?: 0.0 } * 100.0 / totalVoteWeight)
            }.sortedWith(compareByDescending<Triple<ScenarioKey, List<ModelScenario>, Double>> { it.third }
                .thenByDescending { it.first.kind.importance })
        val shares = roundedScenarioShares(groups.map { it.third })
        val grouped = groups.mapIndexed { index, (key, models, _) ->
            models.toScenario(key, totalModelCount, totalFamilyCount, shares[index], startInstant)
        }

        if (grouped.size <= maxScenarios) return grouped

        // Ne jamais fabriquer un pseudo-scénario OTHER à partir de groupes
        // météorologiquement incompatibles : ses min/max (pluie, température,
        // rafales) n'auraient aucune signification. On affiche uniquement de
        // vrais groupes cohérents et on expose séparément le nombre de variantes
        // masquées pour que l'UI puisse le signaler sans agréger leurs métriques.
        val displayed = grouped.take(maxScenarios)
        val hidden = grouped.drop(maxScenarios)
        val hiddenVariantCount = hidden.size
        val hiddenModelCount = hidden.sumOf { it.modelCount }
        return displayed.map { scenario ->
            scenario.copy(
                hiddenVariantCount = hiddenVariantCount,
                hiddenModelCount = hiddenModelCount
            )
        }
    }

    private fun summarizeModel(model: WeatherModel, series: ForecastSeries, startInstant: Instant): ModelScenario? {
        val samples = buildList {
            repeat(SCENARIO_HOUR_COUNT) { offset ->
                val target = startInstant.plusSeconds(offset * 3_600L)
                val index = series.hourly.exactIndex(target) ?: return@repeat

                val decision = ConditionDecisionEngine.upcomingHour(series.hourly, index)
                add(
                    Sample(
                        offset = offset,
                        temperature = ForecastPhysicalLimits.temperature(series.hourly.temperature2m.getOrNull(index)),
                        // The scenario's slot is [H,H+1h): precipitation
                        // stamped H+1 accumulates over exactly that interval.
                        precipitation = ForecastPhysicalLimits.precipitation(
                            HourlySampling.precipitationForSlot(series.hourly, index).amountMm
                        ),
                        // Sky/fog at H; precipitation code and amount at H+1.
                        condition = decision.condition,
                        skyCondition = decision.skyCondition,
                        occurrence = decision.precipitationEvidence,
                        possibleWet = ConditionReason.POSSIBLE_PRECIPITATION in decision.reasons,
                        cloudCover = ForecastPhysicalLimits.percentage(series.hourly.cloudCover.getOrNull(index)),
                        gust = ForecastPhysicalLimits.gust(HourlySampling.gustForSlot(series.hourly, index))
                    )
                )
            }
        }
        if (samples.isEmpty()) return null
        if (samples.none { sample ->
                sample.temperature != null || sample.precipitation != null ||
                    sample.condition != null || sample.cloudCover != null || sample.gust != null
            }
        ) return null

        val temperatures = samples.mapNotNull { it.temperature }
        val clouds = samples.mapNotNull { it.cloudCover }.sorted()
        val gusts = samples.mapNotNull { it.gust }
        val precipitation = samples.mapNotNull { it.precipitation }
        // Un "cumul 12 h" n'est honnête que si les 12 échéances et leurs
        // quantités sont toutes présentes. Une fenêtre partielle peut encore
        // qualifier le scénario (codes WMO / pluie observée), mais ne publie
        // jamais un faux total sous-estimé.
        val totalPrecip = precipitation.sum().takeIf {
            samples.size == SCENARIO_HOUR_COUNT && precipitation.size == SCENARIO_HOUR_COUNT
        }

        val wetSamples = samples.filter { it.occurrence == PrecipitationEvidence.WET }
        // A trace can be a real drop, but is not a measurable hourly rain event.
        // Do not suppress snow/ice/thunder or native wet evidence with missing amounts.
        val primaryWet = wetSamples.filter { sample ->
            sample.precipitation == null || sample.precipitation > PrecipitationThresholds.HOURLY_OCCURRENCE_MM ||
                sample.condition.isScenarioHazard()
        }
        val possibleWetSamples = samples.filter { it.occurrence == PrecipitationEvidence.UNCERTAIN || it.possibleWet }
        val possibleEvents = possibleWetSamples.filter { sample ->
            sample.precipitation == null || sample.precipitation > PrecipitationThresholds.HOURLY_OCCURRENCE_MM ||
                sample.condition.isScenarioHazard()
        }
        val wetConditions = primaryWet.mapNotNull { it.condition }
        val severeKind = when {
            WeatherCondition.THUNDERSTORM in wetConditions -> WeatherScenarioKind.THUNDERSTORM
            WeatherCondition.FREEZING_RAIN in wetConditions -> WeatherScenarioKind.FREEZING_RAIN
            wetConditions.any { it == WeatherCondition.SNOW || it == WeatherCondition.SNOW_SHOWERS } -> WeatherScenarioKind.SNOW
            else -> null
        }
        val dominantSky = drySkyKind(samples, clouds)
        val kind = severeKind ?: when {
            primaryWet.any { it.condition == null } -> WeatherScenarioKind.PRECIPITATION_UNCERTAIN
            primaryWet.isNotEmpty() && wetConditions.all { it == WeatherCondition.RAIN_SHOWERS } -> WeatherScenarioKind.SHOWERS
            primaryWet.isNotEmpty() -> WeatherScenarioKind.RAIN
            possibleEvents.isNotEmpty() -> WeatherScenarioKind.PRECIPITATION_UNCERTAIN
            else -> dominantSky
        }
        // The title of a snow/ice/thunder scenario describes that hazard's timing,
        // not an unrelated rain episode elsewhere in the twelve-hour period.
        val timed = when (severeKind) {
            WeatherScenarioKind.THUNDERSTORM -> primaryWet.filter { it.condition == WeatherCondition.THUNDERSTORM }
            WeatherScenarioKind.FREEZING_RAIN -> primaryWet.filter { it.condition == WeatherCondition.FREEZING_RAIN }
            WeatherScenarioKind.SNOW -> primaryWet.filter { it.condition == WeatherCondition.SNOW || it.condition == WeatherCondition.SNOW_SHOWERS }
            else -> primaryWet + possibleEvents
        }
        val timing = rainTiming(timed.map { it.offset }.distinct())

        return ModelScenario(
            model = model,
            kind = kind,
            dominantSkyKind = dominantSky,
            timing = timing,
            temperatureMinC = temperatures.minOrNull(),
            temperatureMaxC = temperatures.maxOrNull(),
            precipitationTotalMm = totalPrecip,
            cloudCoverMedianPercent = clouds.medianInt(),
            gustMaxKmh = gusts.maxOrNull(),
            member = ScenarioMember(model, (0 until SCENARIO_HOUR_COUNT).map { offset ->
                val sample = samples.firstOrNull { it.offset == offset }
                ScenarioHour(
                    offset = offset,
                    temperatureC = sample?.temperature,
                    precipitationMm = sample?.precipitation,
                    cloudPercent = sample?.cloudCover,
                    gustKmh = sample?.gust,
                    condition = sample?.condition,
                    possibleEvent = sample != null && sample in possibleEvents,
                    wet = when {
                        sample == null -> null
                        sample in wetSamples -> true
                        sample in possibleWetSamples -> null
                        sample.occurrence == PrecipitationEvidence.DRY && sample.precipitation != null -> false
                        sample.precipitation == 0.0 -> false
                        else -> null
                    }
                )
            })
        )
    }

    private fun drySkyKind(samples: List<Sample>, clouds: List<Int>): WeatherScenarioKind {
        // Fog is a visibility phenomenon, independent of total cloud cover.
        // Require a majority of the full horizon; short episodes remain secondary.
        if (samples.count { it.condition == WeatherCondition.FOG } > SCENARIO_HOUR_COUNT / 2) {
            return WeatherScenarioKind.FOG
        }
        val cloudMedian = clouds.medianInt()
        if (cloudMedian != null) {
            val supported = samples.count { it.condition != null }
            // Do not flatten a genuinely luminous high veil into opaque OVERCAST.
            if (supported > 0 &&
                samples.count { it.condition == WeatherCondition.VEILED } > supported / 2
            ) return WeatherScenarioKind.VEILED
            return when {
                cloudMedian < 30 -> WeatherScenarioKind.CLEAR
                cloudMedian < 90 -> WeatherScenarioKind.VARIABLE_SKY
                else -> WeatherScenarioKind.OVERCAST
            }
        }

        val knownConditions = samples.mapNotNull { it.skyCondition ?: it.condition }

        // Sans cloud_cover, ne pas laisser une seule heure OVERCAST dominer les
        // onze autres heures sèches. On classe chaque état de ciel puis on prend
        // la catégorie la plus fréquente ; en cas d'égalité, VARIABLE_SKY est le
        // compromis le plus honnête entre clair et couvert.
        val dryKinds = knownConditions.mapNotNull { condition ->
            when (condition) {
                WeatherCondition.CLEAR, WeatherCondition.MAINLY_CLEAR -> WeatherScenarioKind.CLEAR
                WeatherCondition.PARTLY_CLOUDY -> WeatherScenarioKind.VARIABLE_SKY
                WeatherCondition.VEILED -> WeatherScenarioKind.VEILED
                WeatherCondition.OVERCAST -> WeatherScenarioKind.OVERCAST
                else -> null
            }
        }
        if (dryKinds.isEmpty()) {
            return if (samples.size == SCENARIO_HOUR_COUNT && samples.all {
                    it.occurrence == PrecipitationEvidence.DRY || it.precipitation == 0.0
                }) WeatherScenarioKind.DRY_UNSPECIFIED else WeatherScenarioKind.UNDETERMINED
        }
        val counts = dryKinds.groupingBy { it }.eachCount()
        val best = counts.values.maxOrNull() ?: return WeatherScenarioKind.DRY_UNSPECIFIED
        val tied = counts.filterValues { it == best }.keys
        return when {
            WeatherScenarioKind.VARIABLE_SKY in tied -> WeatherScenarioKind.VARIABLE_SKY
            tied.size == 1 -> tied.first()
            else -> WeatherScenarioKind.VARIABLE_SKY
        }
    }

    private fun rainTiming(offsets: List<Int>): WeatherScenarioTiming {
        if (offsets.isEmpty()) return WeatherScenarioTiming.NONE
        val sorted = offsets.sorted()
        val first = sorted.first()
        val last = sorted.last()
        if (sorted.size >= 8 || (first <= 1 && last >= 9)) return WeatherScenarioTiming.THROUGHOUT

        val median = sorted[sorted.size / 2]
        return when {
            median <= 3 -> WeatherScenarioTiming.EARLY
            median >= 8 -> WeatherScenarioTiming.LATE
            else -> WeatherScenarioTiming.MIDDLE
        }
    }

    private fun List<ModelScenario>.toScenario(
        key: ScenarioKey,
        totalModelCount: Int,
        totalFamilyCount: Int,
        voteShare: Int,
        startInstant: Instant
    ): WeatherScenario = WeatherScenario(
        kind = key.kind,
        timing = key.timing,
        modelCount = size,
        totalModelCount = totalModelCount,
        voteSharePercent = voteShare,
        familyCount = map { ForecastConsensus.groupFor(it.model) }.distinct().size,
        totalFamilyCount = totalFamilyCount,
        temperatureMinC = mapNotNull { it.temperatureMinC }.minOrNull(),
        temperatureMaxC = mapNotNull { it.temperatureMaxC }.maxOrNull(),
        precipitationMinMm = mapNotNull { it.precipitationTotalMm }.minOrNull(),
        precipitationMaxMm = mapNotNull { it.precipitationTotalMm }.maxOrNull(),
        cloudCoverMinPercent = mapNotNull { it.cloudCoverMedianPercent }.minOrNull(),
        cloudCoverMaxPercent = mapNotNull { it.cloudCoverMedianPercent }.maxOrNull(),
        gustMinKmh = mapNotNull { it.gustMaxKmh }.minOrNull(),
        gustMaxKmh = mapNotNull { it.gustMaxKmh }.maxOrNull(),
        startInstant = startInstant,
        members = map { it.member },
        dominantSkyKind = map { it.dominantSkyKind }.distinct().singleOrNull()
    )

    private data class ScenarioKey(
        val kind: WeatherScenarioKind,
        val timing: WeatherScenarioTiming
    )

    private data class ModelScenario(
        val model: WeatherModel,
        val kind: WeatherScenarioKind,
        val dominantSkyKind: WeatherScenarioKind,
        val timing: WeatherScenarioTiming,
        val temperatureMinC: Double?,
        val temperatureMaxC: Double?,
        val precipitationTotalMm: Double?,
        val cloudCoverMedianPercent: Int?,
        val gustMaxKmh: Double?,
        val member: ScenarioMember
    )

    private data class Sample(
        val offset: Int,
        val temperature: Double?,
        val precipitation: Double?,
        val condition: WeatherCondition?,
        val skyCondition: WeatherCondition?,
        val occurrence: PrecipitationEvidence,
        val possibleWet: Boolean,
        val cloudCover: Int?,
        val gust: Double?
    )

    private val WeatherScenarioKind.importance: Int
        get() = when (this) {
            WeatherScenarioKind.THUNDERSTORM -> 8
            WeatherScenarioKind.FREEZING_RAIN -> 7
            WeatherScenarioKind.SNOW -> 6
            WeatherScenarioKind.RAIN -> 5
            WeatherScenarioKind.SHOWERS -> 4
            WeatherScenarioKind.PRECIPITATION_UNCERTAIN -> 4
            WeatherScenarioKind.OVERCAST -> 3
            WeatherScenarioKind.VEILED -> 2
            WeatherScenarioKind.VARIABLE_SKY -> 2
            WeatherScenarioKind.CLEAR -> 1
            WeatherScenarioKind.DRY_UNSPECIFIED -> 0
            WeatherScenarioKind.FOG -> 3
            WeatherScenarioKind.UNDETERMINED, WeatherScenarioKind.OTHER -> -1
        }

    private fun List<Int>.medianInt(): Int? {
        if (isEmpty()) return null
        val middle = size / 2
        return if (size % 2 == 1) this[middle]
        else ((this[middle - 1] + this[middle]) / 2.0).roundToInt()
    }

}

/** Largest remainder, on the full partition (including hidden groups). Stable ties
 * follow the exact-weight order; never inflate the displayed subset to 100%. */
internal fun roundedScenarioShares(shares: List<Double>): List<Int> {
    if (shares.isEmpty()) return emptyList()
    val floors = shares.map { kotlin.math.floor(it).toInt() }.toMutableList()
    val remaining = (100 - floors.sum()).coerceIn(0, shares.size)
    shares.indices.sortedByDescending { shares[it] - floors[it] }.take(remaining).forEach { floors[it]++ }
    return floors
}
