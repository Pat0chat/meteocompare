package com.meteocompare.app.domain.util

import com.meteocompare.app.domain.model.WeatherCondition

/**
 * One display contract across the hourly table, daily timeline and graphic view.
 * This is a visual treatment, NOT a forecast probability or an extra forecast.
 */
internal enum class ConditionVisualTreatment {
    NORMAL, ALTERNATIVES, PARTIAL_MARKER, NO_DATA
}

/** Public headline is deliberately separate from the frozen deterministic vote. */
internal enum class PublicForecastQualifier { NORMAL, TRACE_POSSIBLE, PRECIPITATION_PROBABLE, PRECIPITATION_POSSIBLE, VARIABLE_WITH_PRECIPITATION }
internal data class PublicForecastCondition(val condition: WeatherCondition?, val qualifier: PublicForecastQualifier = PublicForecastQualifier.NORMAL, val secondaryCondition: WeatherCondition? = null)

internal fun publicForecastCondition(condition: WeatherCondition?, decision: ConditionDecision?): PublicForecastCondition {
    val original = PublicForecastCondition(condition)
    if (decision == null || decision.status == ConditionStatus.UNAVAILABLE || decision.status == ConditionStatus.INCOMPLETE || decision.coverage < 0.75) return original
    val detail = decision.agreementDetails
    val probability = decision.precipitationProbabilityRaw?.takeIf { it.isFinite() && it in 0.0..1.0 }
    val amount = decision.centralPrecipitationMm
    val sky = decision.skyCondition ?: decision.centralCloudPercent?.takeIf { (detail?.skyCoverage ?: 0.0) >= 0.75 && it.isFinite() && it in 0.0..100.0 }?.let(WeatherCondition::fromCloudCover)
    val candidates = (listOfNotNull(condition) + decision.alternatives).distinct()
    val serious = candidates.any { it == WeatherCondition.FREEZING_RAIN || it == WeatherCondition.THUNDERSTORM || it == WeatherCondition.SNOW || it == WeatherCondition.SNOW_SHOWERS || it == WeatherCondition.FROZEN_PRECIPITATION_UNCERTAIN }
    val liquid = candidates.any { it == WeatherCondition.RAIN || it == WeatherCondition.RAIN_SHOWERS || it == WeatherCondition.DRIZZLE || it == WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN }
    val wetIcon = if (liquid && !serious) WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN else WeatherCondition.PRECIPITATION_TYPE_UNCERTAIN
    val daily = decision.timeWindow?.kind == ConditionWindowKind.PERIOD
    if (daily) {
        if ((condition == null || condition.isSky) && (decision.significantEpisodes.isNotEmpty() || (probability != null && probability >= 0.60 && amount != null && amount > 0.1))) {
            val episode = decision.significantEpisodes.maxByOrNull { it.condition.severityRank }?.condition
            val secondary = episode ?: wetIcon
            return PublicForecastCondition(sky ?: secondary, PublicForecastQualifier.VARIABLE_WITH_PRECIPITATION, secondary)
        }
        return original
    }
    if (decision.timeWindow?.kind != ConditionWindowKind.HOURLY) return original
    // Only downplay known trace-only liquid signals, never unknown amounts or hazards.
    if (!serious && liquid && sky != null && probability != null && probability <= 0.10 && amount == 0.0 &&
        (detail?.amountCoverage ?: 0.0) >= 0.75 && (detail?.measurableShare ?: 1.0) <= 1e-12 && (detail?.traceShare ?: 0.0) > 0.0) {
        return PublicForecastCondition(if (condition?.isSky == true) condition else sky, PublicForecastQualifier.TRACE_POSSIBLE)
    }
    // Preserve the deterministic tie in diagnostics. Use native-probability consolidation only with positive measurable evidence.
    if (decision.precipitationEvidence == PrecipitationEvidence.UNCERTAIN && probability != null && (detail?.amountCoverage ?: 0.0) >= 0.75) {
        if (probability >= 0.60 && amount != null && amount > 0.1 && (detail?.measurableShare ?: 0.0) > 0.0)
            return PublicForecastCondition(wetIcon, PublicForecastQualifier.PRECIPITATION_PROBABLE)
        if (sky != null && probability >= 0.20 && (detail?.measurableShare ?: 0.0) > 0.0)
            return PublicForecastCondition(sky, PublicForecastQualifier.PRECIPITATION_POSSIBLE, wetIcon)
    }
    // A selected wet category can coexist with a dry numerical central scenario.
    // Keep snow, freezing rain and thunderstorm icons intact; do not infer their phase from PoP.
    if (!serious && liquid && sky != null && decision.precipitationEvidence == PrecipitationEvidence.WET &&
        probability != null && probability < 0.50 && amount == 0.0 &&
        (detail?.amountCoverage ?: 0.0) >= 0.75 && (detail?.measurableShare ?: 0.0) > 0.0) {
        return PublicForecastCondition(sky, PublicForecastQualifier.PRECIPITATION_POSSIBLE, wetIcon)
    }
    if (condition == WeatherCondition.DRIZZLE && amount != null && amount >= 1.0 && (detail?.measurableShare ?: 0.0) >= 0.5 && (detail?.phaseAgreement ?: 1.0) < 0.75 && liquid && !serious)
        return PublicForecastCondition(WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN)
    return original
}

internal fun conditionVisualTreatment(condition: WeatherCondition?, decision: ConditionDecision?): ConditionVisualTreatment {
    val public = publicForecastCondition(condition, decision)
    if (public.qualifier != PublicForecastQualifier.NORMAL) return ConditionVisualTreatment.NORMAL
    return when (decision?.status) {
        ConditionStatus.ESTIMATED -> when {
            condition == null -> ConditionVisualTreatment.NO_DATA
            ConditionReason.SKY_INTERPOLATION in decision.reasons ||
                (condition == WeatherCondition.PRECIPITATION_TYPE_UNCERTAIN && decision.alternatives.size >= 2) -> ConditionVisualTreatment.ALTERNATIVES
            else -> ConditionVisualTreatment.NORMAL
        }
        ConditionStatus.INCOMPLETE -> ConditionVisualTreatment.PARTIAL_MARKER
        ConditionStatus.AMBIGUOUS -> ConditionVisualTreatment.ALTERNATIVES
        ConditionStatus.UNAVAILABLE -> ConditionVisualTreatment.NO_DATA
        ConditionStatus.RELIABLE, null -> if (condition == null) ConditionVisualTreatment.NO_DATA else ConditionVisualTreatment.NORMAL
    }
}

/** Broad scenario evidence is deliberately distinct from exact-condition status. */
internal fun hasCorroboratedOccurrence(decision: ConditionDecision?): Boolean =
    decision != null && decision.coverage >= 0.75 &&
        decision.status != ConditionStatus.INCOMPLETE && decision.status != ConditionStatus.UNAVAILABLE &&
        decision.agreementDetails?.occurrenceCorroborated == true &&
        (decision.precipitationEvidence == PrecipitationEvidence.WET || decision.precipitationEvidence == PrecipitationEvidence.DRY)

internal fun hasCorroboratedScenario(decision: ConditionDecision?): Boolean =
    hasCorroboratedOccurrence(decision) && decision?.status != ConditionStatus.AMBIGUOUS &&
        (decision?.agreementDetails?.parentConditionAgreement ?: 0.0) >= 0.75

/** Use distinct, genuine alternatives; never repeat the same icon twice. */
internal fun visibleConditionAlternatives(decision: ConditionDecision?): List<WeatherCondition> {
    val alternatives = decision?.alternatives.orEmpty().filter { it != WeatherCondition.UNKNOWN }.distinct()
    if (decision != null && ConditionReason.SKY_INTERPOLATION in decision.reasons) {
        val ordinal = listOf(WeatherCondition.CLEAR, WeatherCondition.MAINLY_CLEAR, WeatherCondition.PARTLY_CLOUDY, WeatherCondition.OVERCAST)
        val sky = alternatives.filter { it in ordinal }.sortedBy { ordinal.indexOf(it) }
        if (sky.size >= 2) return listOf(sky.first(), sky.last())
    }
    return if ((decision?.condition == null || decision.condition == WeatherCondition.PRECIPITATION_TYPE_UNCERTAIN) && decision?.precipitationEvidence == PrecipitationEvidence.WET)
        alternatives.sortedBy { it.isSky || it == WeatherCondition.FOG }.take(2)
    else alternatives.take(2)
}

/** Do not reinterpret a wet WMO code as dry. Explain a trace/weak-amount
 * signal when known quantities do not support majority measurable rain. */
fun hasWeakAmountWetSignal(decision: ConditionDecision?): Boolean {
    if (decision?.precipitationEvidence != PrecipitationEvidence.WET) return false
    val details = decision.agreementDetails
    return if (details != null) (details.amountCoverage ?: 0.0) >= 0.75 &&
        (details.measurableShare ?: 1.0) <= 0.5 && (details.traceShare ?: 0.0) > 0.0
    else decision.amountEvidence == PrecipitationAmountEvidence.TRACE
}

/** A wet categorical scenario is not a promise of positive central accumulation. */
fun hasWetZeroCentralAmount(decision: ConditionDecision?): Boolean =
    decision?.precipitationEvidence == PrecipitationEvidence.WET && decision.centralPrecipitationMm == 0.0
