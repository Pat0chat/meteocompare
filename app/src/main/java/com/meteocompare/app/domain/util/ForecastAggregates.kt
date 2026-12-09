package com.meteocompare.app.domain.util

import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.ForecastEngineContext
import com.meteocompare.app.domain.model.ForecastEngineVariable
import com.meteocompare.app.domain.model.PrecipitationThresholds
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.model.effectiveCloudCover
import com.meteocompare.app.domain.usecase.ForecastConsensus
import com.meteocompare.app.domain.usecase.ForecastEngineV3
import com.meteocompare.app.domain.usecase.WeatherConditionConsensus
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/** Résultat agrégé utilisé par la liste des villes et le mini-forecast widget. */
internal data class HourlyForecastAggregate(
    val startInstant: Instant,
    val temperatures: List<Double?>,
    val precipitationProbabilities: List<Int?>,
    val precipitationAmountsMm: List<Double?>,
    val conditions: List<WeatherCondition?>,
    /** Consensus cloud cover, available when conditions were requested. */
    val cloudCoverPercents: List<Int?> = emptyList(),
    val conditionDiagnostics: List<ConditionDecision> = emptyList()
)

/**
 * Agrégats horaires (12 ou 24 h) construits avec le même moteur consensus robuste que le détail ville.
 * Les variantes apparentées partagent une voix ; température = médiane pondérée,
 * pluie = P(pluie) + quantité conditionnelle.
 */
internal object ForecastAggregates {
    private const val HOME_HOUR_COUNT = 24

    /** Canonical current-hour decision for Home, City Detail, widgets and notifications.
     * Uses the exact same UTC anchor and per-model decisions as the forecast strip. */
    fun currentConditionDecision(
        forecast: CityForecast,
        now: Instant = Instant.now(),
        engineContext: ForecastEngineContext = ForecastEngineContext.DEFAULT
    ): ConditionDecision = nextHours(forecast, now, true, engineContext, 1)
        .conditionDiagnostics.single()

    /** Conserve la fenêtre 12 h pour les appels historiques et les scénarios courts. */
    fun next12h(
        forecast: CityForecast,
        now: Instant = Instant.now(),
        includeConditions: Boolean = false,
        engineContext: ForecastEngineContext = ForecastEngineContext.DEFAULT
    ): HourlyForecastAggregate = nextHours(forecast, now, includeConditions, engineContext, 12)

    /** 24 échéances consécutives, partant de l'heure de référence réelle. */
    fun next24h(
        forecast: CityForecast,
        now: Instant = Instant.now(),
        includeConditions: Boolean = false,
        engineContext: ForecastEngineContext = ForecastEngineContext.DEFAULT,
        captureConditionVotes: Boolean = false
    ): HourlyForecastAggregate = nextHours(forecast, now, includeConditions, engineContext, HOME_HOUR_COUNT, captureConditionVotes)

    /** Notification strip reuses the Home calculation but does not calculate hidden hours. */
    fun notificationHours(
        forecast: CityForecast,
        now: Instant,
        engineContext: ForecastEngineContext,
        expanded: Boolean
    ): HourlyForecastAggregate = nextHours(forecast, now, true, engineContext, if (expanded) 6 else 1)

    private fun nextHours(
        forecast: CityForecast,
        now: Instant,
        includeConditions: Boolean,
        engineContext: ForecastEngineContext,
        hourCount: Int,
        captureConditionVotes: Boolean = false
    ): HourlyForecastAggregate {
        val temperatures = ArrayList<Double?>(hourCount)
        val probabilities = ArrayList<Int?>(hourCount)
        val amounts = ArrayList<Double?>(hourCount)
        val conditions = if (includeConditions) ArrayList<WeatherCondition?>(hourCount) else null
        val clouds = if (includeConditions) ArrayList<Int?>(hourCount) else null
        val diagnostics = if (includeConditions) ArrayList<ConditionDecision>(hourCount) else null
        val startInstant = HourlySampling.anchor(forecast, now)
        val cityZone = forecast.city.timezone?.let { runCatching { ZoneId.of(it) }.getOrNull() }

        val temperatureOptions = ForecastEngineV3.ContinuousOptions(
            engine = engineContext.engine,
            localWeights = engineContext.localWeights(ForecastEngineVariable.TEMPERATURE),
            calibration = emptyMap(), // historique J+1 ≠ prévision horaire
            tight = 0.5,
            wide = 3.0
        )

        val precipitationOptions = ForecastEngineV3.PrecipitationOptions(
            engine = engineContext.engine,
            threshold = PrecipitationThresholds.HOURLY_OCCURRENCE_MM,
            localWeights = engineContext.localWeights(ForecastEngineVariable.PRECIPITATION),
            calibration = emptyMap(), // historique J+1 ≠ prévision horaire
            amountTight = 0.5,
            amountWide = 4.0
        )

        val cloudOptions = ForecastEngineV3.ContinuousOptions(
            engine = engineContext.engine,
            localWeights = engineContext.localWeights(ForecastEngineVariable.CLOUD),
            calibration = emptyMap(), // historique J+1 ≠ nébulosité horaire
            tight = 10.0,
            wide = 50.0,
            min = 0.0,
            max = 100.0
        )

        val occurrenceWeights = engineContext.localWeights(ForecastEngineVariable.PRECIPITATION)
        val skyWeights = engineContext.localWeights(ForecastEngineVariable.CLOUD)
        val conditionScope = if (includeConditions) forecast.conditionModelScope else null
        repeat(hourCount) { hourOffset ->
            val target = startInstant.plusSeconds(hourOffset * 3_600L)
            val tempRows = mutableListOf<ForecastConsensus.Entry<Double>>()
            val precipRows = mutableListOf<ForecastConsensus.PrecipitationRow>()
            val conditionRows = mutableListOf<ForecastConsensus.Entry<WeatherCondition>>()
            val derivedConditionRows = mutableListOf<ForecastConsensus.Entry<WeatherCondition>>()
            val cloudRows = mutableListOf<ForecastConsensus.Entry<Double>>()
            val modelDecisions = mutableListOf<Pair<WeatherModel, ConditionDecision>>()

            forecast.seriesByModel.forEach { (model, series) ->
                val index = series.hourly.exactIndex(target) ?: return@forEach

                series.hourly.temperature2m.getOrNull(index)?.let {
                    tempRows += ForecastConsensus.Entry(model, it)
                }
                // The cell labelled H covers upcoming [H,H+1h). Open-Meteo
                // precipitation/probability at H+1 describe precisely that hour.
                // Never mix them with instantaneous WMO / temperature at H.
                val slotPrecipitation = HourlySampling.precipitationForSlot(series.hourly, index)
                val amount = slotPrecipitation.amountMm
                val probability = slotPrecipitation.probabilityPercent
                if (amount != null || probability != null) {
                    precipRows += ForecastConsensus.PrecipitationRow(model, amount, probability)
                }
                if (conditions != null) {
                    // Keep the native code, but an uncertain native slot is not strong evidence.
                    val decision = ConditionDecisionEngine.upcomingHour(series.hourly, index)
                    modelDecisions += model to decision
                    decision.condition?.let { resolved ->
                        val row = ForecastConsensus.Entry(model, resolved)
                        if (decision.origin == ConditionOrigin.HOURLY_WMO && decision.status == ConditionStatus.RELIABLE) conditionRows += row
                        else derivedConditionRows += row
                    }
                    series.hourly.effectiveCloudCover(index)
                        ?.let { cloudRows += ForecastConsensus.Entry(model, it.toDouble()) }
                }
            }

            val temperatureCentral = ForecastEngineV3.continuous(
                tempRows,
                temperatureOptions
            ).central
            temperatures += temperatureCentral
            val precipitation = ForecastEngineV3.precipitation(
                precipRows,
                precipitationOptions
            )
            probabilities += precipitation.probabilityPercent
            amounts += precipitation.centralAmountMm
            if (conditions != null) {
                val cloudCentral = ForecastEngineV3.continuous(
                    cloudRows,
                    cloudOptions
                ).central
                clouds?.add(cloudCentral?.takeIf(Double::isFinite)?.roundToInt()?.coerceIn(0, 100))
                val result = WeatherConditionConsensus.resolveDecision(
                    nativeEntries = conditionRows,
                    derivedEntries = derivedConditionRows,
                    cloudCoverPercent = cloudCentral,
                    cloudCoverFamilyCount = cloudRows.map { ForecastConsensus.groupFor(it.model) }.distinct().size,
                    supportModels = conditionScope?.at(target).orEmpty(),
                    localWeights = occurrenceWeights,
                    skyLocalWeights = skyWeights,
                    modelDecisions = modelDecisions,
                    captureVotes = captureConditionVotes
                )
                // All contributors now describe the SAME displayed slot:
                // native WMO/cloud at H and rain fallback from accumulation H+1.
                val window = ConditionTimeWindow(
                    target, target.plusSeconds(3_600L), cityZone, ConditionWindowKind.HOURLY
                )
                diagnostics?.add(result.copy(timeWindow = window, centralPrecipitationMm = precipitation.centralAmountMm,
                    precipitationProbabilityRaw = precipitation.probabilityRaw, centralCloudPercent = cloudCentral))
                conditions += result.condition
            }
        }

        return HourlyForecastAggregate(
            startInstant, temperatures, probabilities, amounts, conditions.orEmpty(), clouds.orEmpty(),
            diagnostics.orEmpty()
        )
    }

    /**
     * Compatibilité des tests/utilitaires sans identifiants modèles.
     * Même hiérarchie sémantique que la production, avec une voix par valeur.
     */
    internal fun conditionConsensus(values: List<WeatherCondition>): WeatherCondition? =
        WeatherConditionConsensus.resolveUnweighted(values)
}
