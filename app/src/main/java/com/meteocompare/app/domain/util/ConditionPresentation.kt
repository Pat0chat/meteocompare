package com.meteocompare.app.domain.util

import com.meteocompare.app.domain.model.WeatherCondition

/**
 * One display contract across the hourly table, daily timeline and graphic view.
 * This is a visual treatment, NOT a forecast probability or an extra forecast.
 */
internal enum class ConditionVisualTreatment {
    NORMAL, ESTIMATE_MARKER, ALTERNATIVES, PARTIAL_MARKER, NO_DATA
}

internal fun conditionVisualTreatment(
    condition: WeatherCondition?,
    decision: ConditionDecision?
): ConditionVisualTreatment = when (decision?.status) {
    ConditionStatus.RELIABLE -> if (condition == null) ConditionVisualTreatment.NO_DATA else ConditionVisualTreatment.NORMAL
    ConditionStatus.ESTIMATED -> when {
        condition == null -> ConditionVisualTreatment.NO_DATA
        ConditionReason.SKY_INTERPOLATION in decision.reasons ||
            (condition == WeatherCondition.PRECIPITATION_TYPE_UNCERTAIN && decision.alternatives.size >= 2) ->
            ConditionVisualTreatment.ALTERNATIVES
        condition.isGenericPrecipitation && hasCorroboratedScenario(decision) -> ConditionVisualTreatment.NORMAL
        else -> ConditionVisualTreatment.ESTIMATE_MARKER
    }
    ConditionStatus.INCOMPLETE -> ConditionVisualTreatment.PARTIAL_MARKER
    ConditionStatus.AMBIGUOUS -> ConditionVisualTreatment.ALTERNATIVES
    ConditionStatus.UNAVAILABLE -> ConditionVisualTreatment.NO_DATA
    null -> if (condition == null) ConditionVisualTreatment.NO_DATA else ConditionVisualTreatment.NORMAL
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
