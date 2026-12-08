package com.meteocompare.app.domain.util

import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.usecase.ForecastConsensus
import com.meteocompare.app.domain.usecase.WeatherConditionConsensus
import java.time.LocalDate
import java.time.ZoneId

/** Shared daily/solar-period decision for the timeline and engine comparison.
 * Conditions are resolved per model first; never combine unrelated model variables.
 */
internal object ForecastConditionResolver {
    fun periodConsensus(
        forecast: CityForecast,
        date: LocalDate,
        zone: ZoneId,
        period: DailyConditionPeriod = DailyConditionPeriod.FULL_DAY,
        solar: ForecastSolarWindow? = null,
        nextSolar: ForecastSolarWindow? = null,
        cloudCoverPercent: Double? = null,
        cloudCoverFamilyCount: Int = 0
    ): ConditionDecision {
        val scope = forecast.conditionModelScope
        val window = solar ?: if (period != DailyConditionPeriod.FULL_DAY) forecastSolarWindow(forecast, date) else null
        val nextWindow = nextSolar ?: if (period == DailyConditionPeriod.NIGHT) forecastSolarWindow(forecast, date.plusDays(1)) else null
        val eligible = when (period) {
            DailyConditionPeriod.DAY -> window?.sunrise?.let(scope::at) ?: scope.on(date)
            DailyConditionPeriod.NIGHT -> window?.sunset?.let(scope::at) ?: scope.on(date)
            DailyConditionPeriod.FULL_DAY -> scope.on(date)
        }
        val byModel = forecast.seriesByModel.filterKeys { it in eligible }.map { (model, series) ->
            model to ConditionDecisionEngine.period(series, date, zone, period, window, nextWindow)
        }
        val decision = consensusFromDecisions(byModel, zone, cloudCoverPercent, cloudCoverFamilyCount, eligible - forecast.seriesByModel.keys)
        return if (period == DailyConditionPeriod.FULL_DAY) {
            val withEpisodes = decision.copy(significantEpisodes = forecast.precipitationEpisodes(date, zone))
            if (decision.condition == null && decision.precipitationEvidence == PrecipitationEvidence.DRY)
                withPeriodSky(withEpisodes, periodConsensus(forecast, date, zone, DailyConditionPeriod.DAY, solar),
                    periodConsensus(forecast, date, zone, DailyConditionPeriod.NIGHT, solar, nextSolar))
            else withEpisodes
        } else decision
    }

    /** Reuse already resolved periods where available; do not turn a missing period into dry evidence. */
    fun withPeriodSky(full: ConditionDecision, day: ConditionDecision, night: ConditionDecision): ConditionDecision {
        if (full.condition != null || full.precipitationEvidence != PrecipitationEvidence.DRY) return full
        val skies = listOf(day, night).flatMap { period ->
            if (period.coverage < 0.75 || period.precipitationEvidence != PrecipitationEvidence.DRY ||
                period.status == ConditionStatus.INCOMPLETE || period.status == ConditionStatus.UNAVAILABLE) emptyList()
            else {
                val selected = period.condition?.takeIf { it.isSky }
                val independent = period.skyCondition?.takeIf { it.isSky && (period.agreementDetails?.skyCoverage ?: 0.0) >= 0.75 }
                when {
                    selected != null -> listOf(selected)
                    independent != null -> listOf(independent)
                    period.agreementDetails?.occurrenceCorroborated == true && (period.agreementDetails.skyCoverage ?: 0.0) >= 0.75 -> {
                        val strongest = period.skyVoteShares.values.maxOrNull()
                        if (strongest == null) emptyList()
                        else period.skyVoteShares.filterValues { kotlin.math.abs(it - strongest) <= 1e-12 }.keys.toList()
                    }
                    else -> emptyList()
                }
            }
        }.distinct()
        return full.copy(periodSkyConditions = skies)
    }

    /** Preserve every model decision, including null conditions and diagnostics. */
    internal fun consensusFromDecisions(
        byModel: List<Pair<WeatherModel, ConditionDecision>>,
        zone: ZoneId,
        cloudCoverPercent: Double? = null,
        cloudCoverFamilyCount: Int = 0,
        unavailableModels: Collection<WeatherModel> = emptyList(),
        captureVotes: Boolean = false
    ): ConditionDecision {
        val native = byModel.mapNotNull { (model, decision) ->
            decision.condition?.takeIf {
                decision.status == ConditionStatus.RELIABLE && decision.origin == ConditionOrigin.HOURLY_DOMINANT
            }?.let { ForecastConsensus.Entry(model, it) }
        }
        val derived = byModel.mapNotNull { (model, decision) ->
            decision.condition?.takeUnless {
                decision.status == ConditionStatus.RELIABLE && decision.origin == ConditionOrigin.HOURLY_DOMINANT
            }?.let { ForecastConsensus.Entry(model, it) }
        }
        val result = WeatherConditionConsensus.resolveDecision(
            nativeEntries = native,
            derivedEntries = derived,
            cloudCoverPercent = cloudCoverPercent,
            cloudCoverFamilyCount = cloudCoverFamilyCount,
            supportModels = byModel.map { it.first } + unavailableModels,
            modelDecisions = byModel,
            captureVotes = captureVotes,
            periodWeighted = true
        )
        val winningModels = byModel.filter { (_, decision) -> decision.condition != null && decision.condition == result.condition }
        val winners = winningModels.map { it.second }
        val allAlternatives = byModel.flatMap { (_, d) -> listOfNotNull(d.condition) + d.alternatives }
            .filterNot { it == WeatherCondition.UNKNOWN }.distinct()
        // One incomplete sibling must not downgrade a robust, fully covered
        // majority. Compare family-balanced support, not number of model variants.
        val partial = if (result.status == ConditionStatus.RELIABLE || winningModels.isEmpty()) false else {
            val weights = ForecastConsensus.familyBalancedWeights(byModel.map { it.first } + unavailableModels)
            fun mass(row: Pair<WeatherModel, ConditionDecision>) = (weights[row.first] ?: 0.0) * row.second.coverage
            val incompleteMass = winningModels.filter { it.second.status == ConditionStatus.INCOMPLETE }.sumOf(::mass)
            incompleteMass > 0.0 && 2 * incompleteMass >= winningModels.sumOf(::mass) - 1e-12
        }
        val noneUsable = result.condition == null
        val status = when {
            noneUsable && (allAlternatives.isNotEmpty() || result.precipitationEvidence != PrecipitationEvidence.UNKNOWN) -> ConditionStatus.AMBIGUOUS
            noneUsable && byModel.any { it.second.status == ConditionStatus.INCOMPLETE } -> ConditionStatus.INCOMPLETE
            noneUsable -> ConditionStatus.UNAVAILABLE
            partial -> ConditionStatus.INCOMPLETE
            else -> result.status
        }
        return result.copy(
            status = status,
            alternatives = allAlternatives.filter { it != result.condition },
            reasons = result.reasons + if (noneUsable) byModel.flatMap { it.second.reasons }
                else winners.flatMap { it.reasons } + byModel.flatMap { it.second.reasons }.filter { it == ConditionReason.PRECIPITATION_PHASE_UNCERTAIN || it == ConditionReason.POSSIBLE_FOG },
            notablePhenomenon = (byModel.mapNotNull { it.second.notablePhenomenon } + listOfNotNull(result.notablePhenomenon))
                .maxByOrNull { it.severityRank },
            // Only claim a common interval when every resolved model used the
            // same civil/solar bounds; differing solar windows are not merged.
            timeWindow = byModel.mapNotNull { it.second.timeWindow }
                .distinctBy { it.start to it.endExclusive }.singleOrNull()?.copy(zone = zone)
        )
    }
}
