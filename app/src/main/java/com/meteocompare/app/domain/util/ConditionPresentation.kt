package com.meteocompare.app.domain.util

import com.meteocompare.app.domain.model.PrecipitationThresholds
import com.meteocompare.app.domain.model.WeatherCondition

/**
 * One display contract across the hourly table, daily timeline and graphic view.
 * This is a visual treatment, NOT a forecast probability or an extra forecast.
 */
internal enum class ConditionVisualTreatment {
    NORMAL, ALTERNATIVES, PARTIAL_MARKER, NO_DATA
}

/** Public headline is deliberately separate from the frozen deterministic vote. */
internal enum class PublicForecastQualifier { NORMAL, TRACE_POSSIBLE, PRECIPITATION_PROBABLE, PRECIPITATION_POSSIBLE, VARIABLE_WITH_PRECIPITATION, VARIABLE_SKY }
internal data class PublicForecastCondition(val condition: WeatherCondition?, val qualifier: PublicForecastQualifier = PublicForecastQualifier.NORMAL, val secondaryCondition: WeatherCondition? = null)

internal fun publicForecastCondition(condition: WeatherCondition?, decision: ConditionDecision?): PublicForecastCondition {
    val original = PublicForecastCondition(condition)
    if (decision == null || decision.status == ConditionStatus.UNAVAILABLE || decision.status == ConditionStatus.INCOMPLETE || decision.coverage < 0.75) return original
    val detail = decision.agreementDetails
    val probability = decision.precipitationProbabilityRaw?.takeIf { it.isFinite() && it in 0.0..1.0 }
    val amount = decision.centralPrecipitationMm
    val sky = decision.skyCondition?.takeIf { it.isSky && (detail?.skyCoverage ?: 0.0) >= 0.75 } ?: condition?.takeIf { it.isSky } ?: decision.centralCloudPercent?.takeIf { (detail?.skyCoverage ?: 0.0) >= 0.75 && it.isFinite() && it in 0.0..100.0 }?.let(WeatherCondition::fromCloudCover)
    val candidates = (listOfNotNull(condition) + decision.alternatives).distinct()
    val serious = candidates.any { it == WeatherCondition.FREEZING_RAIN || it == WeatherCondition.THUNDERSTORM || it == WeatherCondition.SNOW || it == WeatherCondition.SNOW_SHOWERS || it == WeatherCondition.FROZEN_PRECIPITATION_UNCERTAIN }
    val liquid = candidates.any { it == WeatherCondition.RAIN || it == WeatherCondition.RAIN_SHOWERS || it == WeatherCondition.DRIZZLE || it == WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN }
    val wetIcon = if (liquid && !serious) WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN else WeatherCondition.PRECIPITATION_TYPE_UNCERTAIN
    val daily = decision.timeWindow?.kind == ConditionWindowKind.PERIOD
    val knownAmounts = (detail?.amountCoverage ?: 0.0) >= 0.75
    val measurable = detail?.measurableShare ?: 0.0
    val snowWithAmountShare = detail?.snowWithAmountShare ?: 0.0
    val traceOnly = knownAmounts && detail?.measurableShare != null && measurable <= 1e-12 && (detail.traceShare ?: 0.0) > 0.0
    val selectedHazard = condition == WeatherCondition.SNOW || condition == WeatherCondition.SNOW_SHOWERS ||
        condition == WeatherCondition.FROZEN_PRECIPITATION_UNCERTAIN || condition == WeatherCondition.FREEZING_RAIN ||
        condition == WeatherCondition.THUNDERSTORM
    // A qualified generic condition retains its phase and any genuine hazard alternative.
    val secondaryHazard = if (serious) {
        candidates.firstOrNull { it == WeatherCondition.FREEZING_RAIN || it == WeatherCondition.THUNDERSTORM }
            ?: candidates.firstOrNull { it == WeatherCondition.SNOW || it == WeatherCondition.SNOW_SHOWERS || it == WeatherCondition.FROZEN_PRECIPITATION_UNCERTAIN }
    } else null
    if (decision.timeWindow?.kind != ConditionWindowKind.HOURLY && !daily) return original
    if (amount == 0.0 && condition?.isGenericPrecipitation == true && (serious || !liquid || sky == null))
        return PublicForecastCondition(condition, PublicForecastQualifier.PRECIPITATION_POSSIBLE, secondaryHazard?.takeUnless { it == condition })
    // Dry categorical vote and nonzero measurable central amount are different dimensions.
    // Preserve the sky, but surface the corroborated wet alternative without promoting it to certainty.
    val occurrenceThreshold = if (daily) PrecipitationThresholds.DAILY_OCCURRENCE_MM else PrecipitationThresholds.HOURLY_OCCURRENCE_MM
    if (condition?.isSky == true && decision.precipitationEvidence == PrecipitationEvidence.DRY &&
        (!daily || decision.significantEpisodes.isEmpty()) &&
        knownAmounts && measurable > 0.0 && amount != null && amount > occurrenceThreshold && probability != null && probability >= 0.50)
        return PublicForecastCondition(condition, PublicForecastQualifier.PRECIPITATION_POSSIBLE, secondaryHazard ?: wetIcon)
    if (daily) {
        if ((condition == null || condition.isSky) && (decision.significantEpisodes.isNotEmpty() || (probability != null && probability >= 0.60 && amount != null && amount > PrecipitationThresholds.DAILY_OCCURRENCE_MM))) {
            val episode = decision.significantEpisodes.maxByOrNull { it.condition.severityRank }?.condition
            val secondary = episode ?: wetIcon
            return PublicForecastCondition(sky ?: secondary, PublicForecastQualifier.VARIABLE_WITH_PRECIPITATION, secondary)
        }
        // The daily accumulation cannot establish drop size. A wet dominant day
        // with a measurable total is better summarized by its liquid parent.
        if (condition == WeatherCondition.DRIZZLE && amount != null && amount > PrecipitationThresholds.DAILY_OCCURRENCE_MM &&
            decision.precipitationEvidence == PrecipitationEvidence.WET)
            return PublicForecastCondition(WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN)
        if (condition == null && decision.precipitationEvidence == PrecipitationEvidence.DRY && amount == 0.0 &&
            probability != null && probability < 0.20 && decision.periodSkyConditions.isNotEmpty()) {
            val representative = sky ?: decision.periodSkyConditions.first()
            return PublicForecastCondition(representative, PublicForecastQualifier.VARIABLE_SKY)
        }
        // The separate day/night rows do not carry the full-day PoP or amount.
        // A corroborated dry period with conflicting sky votes can still be
        // described as variable, without copying a numeric total across periods.
        if (condition == null && decision.precipitationEvidence == PrecipitationEvidence.DRY &&
            detail?.occurrenceCorroborated == true && (detail.skyCoverage ?: 0.0) >= 0.75 &&
            decision.skyVoteShares.size >= 2 && amount == null && probability == null && !serious) {
            val representative = sky ?: decision.skyVoteShares.maxByOrNull { it.value }?.key
            return PublicForecastCondition(representative, PublicForecastQualifier.VARIABLE_SKY)
        }
        if (selectedHazard && amount == 0.0)
            return PublicForecastCondition(condition, PublicForecastQualifier.PRECIPITATION_POSSIBLE)
        if (condition?.isGenericPrecipitation == true && amount == 0.0)
            return PublicForecastCondition(condition, PublicForecastQualifier.PRECIPITATION_POSSIBLE, secondaryHazard?.takeUnless { it == condition })
        // Daily sky may have no single winner even though independent evidence is complete.
        if (condition == null && (detail?.skyCoverage ?: 0.0) >= 0.75) {
            val shares = decision.skyVoteShares
            val strongest = shares.values.maxOrNull()
            val tied = shares.filterValues { it == strongest }.keys
            val representative = sky ?: WeatherCondition.PARTLY_CLOUDY.takeIf { it in tied }
                ?: decision.periodSkyConditions.firstOrNull { it in tied }
                ?: tied.minByOrNull { it.ordinal } ?: decision.periodSkyConditions.firstOrNull()
            if (representative != null) {
                val possibleWet = knownAmounts && (measurable > 0.0 || traceOnly) &&
                    (probability?.let { it >= 0.20 } == true || serious ||
                        (measurable > 0.0 && (detail?.wetShare ?: 0.0) >= 0.5))
                if (possibleWet) return PublicForecastCondition(representative, PublicForecastQualifier.PRECIPITATION_POSSIBLE, secondaryHazard ?: wetIcon)
                if (!serious && (decision.precipitationEvidence == PrecipitationEvidence.DRY ||
                    (knownAmounts && measurable == 0.0 && !traceOnly && probability != null && probability < 0.20)))
                    return PublicForecastCondition(representative, PublicForecastQualifier.VARIABLE_SKY)
            }
        }
        return original
    }
    if (selectedHazard && amount == 0.0)
        return PublicForecastCondition(condition, PublicForecastQualifier.PRECIPITATION_POSSIBLE)
    // A trace of snow can be meaningful even when PoP (>0.1 mm) is near zero.
    if (condition == null && sky != null && amount == 0.0 && traceOnly &&
        snowWithAmountShare >= 0.5 &&
        candidates.none { it == WeatherCondition.FREEZING_RAIN || it == WeatherCondition.THUNDERSTORM } &&
        candidates.any { it == WeatherCondition.SNOW || it == WeatherCondition.SNOW_SHOWERS || it == WeatherCondition.FROZEN_PRECIPITATION_UNCERTAIN })
        return PublicForecastCondition(sky, PublicForecastQualifier.PRECIPITATION_POSSIBLE, WeatherCondition.FROZEN_PRECIPITATION_UNCERTAIN)
    // Only downplay known trace-only liquid signals, never unknown amounts or hazards.
    if (!serious && liquid && sky != null && probability != null && amount == 0.0 && traceOnly) {
        val primary = if (condition?.isSky == true) condition else sky
        return if (probability < 0.20) PublicForecastCondition(primary, PublicForecastQualifier.TRACE_POSSIBLE)
        else PublicForecastCondition(primary, PublicForecastQualifier.PRECIPITATION_POSSIBLE, wetIcon)
    }
    // Preserve the deterministic tie in diagnostics. Use native-probability consolidation only with positive measurable evidence.
    if (decision.precipitationEvidence == PrecipitationEvidence.UNCERTAIN && probability != null && (detail?.amountCoverage ?: 0.0) >= 0.75) {
        if (probability >= 0.60 && amount != null && amount > PrecipitationThresholds.HOURLY_OCCURRENCE_MM && (detail?.measurableShare ?: 0.0) > 0.0)
            return PublicForecastCondition(wetIcon, PublicForecastQualifier.PRECIPITATION_PROBABLE)
        if (sky != null && measurable > 0.0 && (amount == 0.0 || probability >= 0.20))
            return PublicForecastCondition(sky, PublicForecastQualifier.PRECIPITATION_POSSIBLE, wetIcon)
    }
    // A selected wet category can coexist with a dry numerical central scenario.
    // Keep snow, freezing rain and thunderstorm icons intact; do not infer their phase from PoP.
    if (!serious && liquid && sky != null && decision.precipitationEvidence == PrecipitationEvidence.WET &&
        probability != null && probability < 0.50 && amount == 0.0 &&
        (detail?.amountCoverage ?: 0.0) >= 0.75 && (detail?.measurableShare ?: 0.0) > 0.0) {
        return PublicForecastCondition(sky, PublicForecastQualifier.PRECIPITATION_POSSIBLE, wetIcon)
    }
    if (condition == null && decision.precipitationEvidence == PrecipitationEvidence.DRY && sky != null &&
        knownAmounts && probability != null && amount == 0.0 && probability < 0.20 && !serious)
        return PublicForecastCondition(sky, PublicForecastQualifier.VARIABLE_SKY)
    if (condition?.isGenericPrecipitation == true && amount == 0.0)
        return PublicForecastCondition(condition, PublicForecastQualifier.PRECIPITATION_POSSIBLE, secondaryHazard?.takeUnless { it == condition })
    // A concrete liquid category may also be overconfident at zero central amount
    // (e.g. drizzle competing with a thunderstorm). Keep the hazard as a secondary signal.
    if (amount == 0.0 && decision.precipitationEvidence == PrecipitationEvidence.WET &&
        (condition == WeatherCondition.DRIZZLE || condition == WeatherCondition.RAIN || condition == WeatherCondition.RAIN_SHOWERS)) {
        return if (serious || sky == null) PublicForecastCondition(WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN,
            PublicForecastQualifier.PRECIPITATION_POSSIBLE, secondaryHazard)
        else PublicForecastCondition(sky, PublicForecastQualifier.PRECIPITATION_POSSIBLE, wetIcon)
    }
    // Amount is not a physical definition of drizzle. Generalize only when measurable
    // accumulation and competing rain subtypes make the exact label overly precise.
    if (condition == WeatherCondition.DRIZZLE && amount != null && amount > 0.5 && knownAmounts && measurable > 0.0 &&
        candidates.any { it == WeatherCondition.RAIN || it == WeatherCondition.RAIN_SHOWERS || it == WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN })
        return PublicForecastCondition(WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN, secondaryCondition = secondaryHazard)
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
