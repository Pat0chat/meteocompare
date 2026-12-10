package com.meteocompare.app.domain.model

import java.time.Instant
import kotlin.math.max

/** Shared elapsed-hour horizon for grouping, charts and summaries. */
internal const val SCENARIO_HOUR_COUNT = 12

/**
 * Résumé d'un groupe de modèles qui racontent un scénario météo proche sur
 * les prochaines heures. Ce n'est volontairement PAS une probabilité : les
 * modèles ne sont pas statistiquement indépendants.
 */
data class WeatherScenario(
    val kind: WeatherScenarioKind,
    val timing: WeatherScenarioTiming = WeatherScenarioTiming.NONE,
    val modelCount: Int,
    val totalModelCount: Int,
    val temperatureMinC: Double? = null,
    val temperatureMaxC: Double? = null,
    val precipitationMinMm: Double? = null,
    val precipitationMaxMm: Double? = null,
    val cloudCoverMinPercent: Int? = null,
    val cloudCoverMaxPercent: Int? = null,
    val gustMinKmh: Double? = null,
    val gustMaxKmh: Double? = null,
    /** Soutien après équilibrage des lignées ; ce n'est pas une probabilité météo. */
    val voteSharePercent: Int? = null,
    val familyCount: Int = 0,
    val totalFamilyCount: Int = 0,
    /** Nombre de groupes cohérents supplémentaires non affichés. */
    val hiddenVariantCount: Int = 0,
    /** Nombre de modèles appartenant aux variantes cohérentes non affichées. */
    val hiddenModelCount: Int = 0,
    /** Same absolute hourly grid used by the home mini forecast. */
    val startInstant: Instant? = null,
    val members: List<ScenarioMember> = emptyList(),
    val dominantSkyKind: WeatherScenarioKind? = null
) {
    /** Union of wet slots, never an uninterrupted envelope over dry gaps. */
    val wetWindows: List<ScenarioWindow>
        get() = scenarioWindows(members.flatMap { it.wetOffsets() })

    /** Primary precipitation episodes plus explicit uncertain measurable/native signals.
     * Unlike wetWindows, this excludes ordinary liquid traces and includes possible events.
     * All windows are unions of member slots, not a promise of continuous precipitation. */
    val eventWindows: List<ScenarioWindow>
        get() = scenarioWindows(members.flatMap { member -> member.hours.distinctBy { it.offset }
            .filter { it.event }.map { it.offset } })

    /** Native fog, including secondary episodes in otherwise dry or rainy scenarios. */
    val fogWindows: List<ScenarioWindow>
        get() = scenarioWindows(members.flatMap { member -> member.hours.distinctBy { it.offset }
            .filter { it.condition == WeatherCondition.FOG }.map { it.offset } })

    /** Trace-only windows are secondary, not a claim of measurable rainfall. */
    val traceWindows: List<ScenarioWindow>
        get() = scenarioWindows(members.flatMap { member -> member.hours.filter {
            it.precipitationMm?.let { amount -> amount > 0.0 && amount <= PrecipitationThresholds.HOURLY_OCCURRENCE_MM } == true
        }.map { it.offset } })

    /** Measurable event windows; weak traces are separate. */
    val measurableWindows: List<ScenarioWindow>
        get() = scenarioWindows(members.flatMap { member -> member.hours.filter {
            it.precipitationMm?.let { amount -> amount > PrecipitationThresholds.HOURLY_OCCURRENCE_MM } == true
        }.map { it.offset } })

    val gustChange: ScenarioGustChange?
        get() {
            if (members.isEmpty()) return null
            val changes = members.map { it.gustChange ?: return null }
            if (changes.any { it.increasing != changes.first().increasing }) return null
            return ScenarioGustChange(changes.first().increasing, changes.minOf { it.earliestOffset }, changes.maxOf { it.latestOffset })
        }
}

/** End offset is exclusive; offsets are elapsed hours, not civil clock hours. */
data class ScenarioWindow(val startOffset: Int, val endOffset: Int)

data class ScenarioHour(
    val offset: Int,
    val temperatureC: Double? = null,
    val precipitationMm: Double? = null,
    val cloudPercent: Int? = null,
    val gustKmh: Double? = null,
    /** null means unknown, not dry. */
    val wet: Boolean? = null,
    /** Same-model classified condition at this slot, not the group title. */
    val condition: WeatherCondition? = null,
    /** Explicitly possible event, distinct from missing data or a confirmed wet vote. */
    val possibleEvent: Boolean = false
) {
    internal val event: Boolean
        get() = possibleEvent || (wet == true && (precipitationMm == null ||
            ForecastPhysicalLimits.precipitation(precipitationMm)?.let { it > PrecipitationThresholds.HOURLY_OCCURRENCE_MM } == true ||
            condition.isScenarioHazard()))
}

data class ScenarioGustChange(val increasing: Boolean, val earliestOffset: Int, val latestOffset: Int)

data class ScenarioMember(val model: WeatherModel, val hours: List<ScenarioHour>) {
    val wetWindows: List<ScenarioWindow>
        get() = scenarioWindows(wetOffsets())

    /** Conservative sustained change relative to the median of the first three slots.
     * Require complete data and at least three consecutive remaining slots beyond
     * max(15 km/h, 25% of baseline); never infer a trend from a single gust. */
    val gustChange: ScenarioGustChange?
        get() {
            if (hours.map { it.offset } != (0 until SCENARIO_HOUR_COUNT).toList()) return null
            val gusts = hours.map { ForecastPhysicalLimits.gust(it.gustKmh) ?: return null }
            val baseline = gusts.take(3).sorted()[1]
            val threshold = max(15.0, baseline * 0.25)
            for (offset in 3..(SCENARIO_HOUR_COUNT - 3)) {
                val tail = gusts.drop(offset)
                if (tail.all { it - baseline >= threshold }) return ScenarioGustChange(true, offset, offset)
                if (tail.all { baseline - it >= threshold }) return ScenarioGustChange(false, offset, offset)
            }
            return null
        }
}

/** Align with the first-row policy used in the scenario popup and hourly sampling. */
private fun ScenarioMember.wetOffsets(): List<Int> =
    hours.distinctBy { it.offset }.filter { it.wet == true }.map { it.offset }

private fun scenarioWindows(offsets: List<Int>): List<ScenarioWindow> = buildList<ScenarioWindow> {
    for (offset in offsets.filter { it in 0 until SCENARIO_HOUR_COUNT }.distinct().sorted()) {
        val previous = lastOrNull()
        if (previous != null && previous.endOffset == offset) {
            set(lastIndex, previous.copy(endOffset = offset + 1))
        } else {
            add(ScenarioWindow(offset, offset + 1))
        }
    }
}

internal fun WeatherCondition?.isScenarioHazard(): Boolean = when (this) {
    WeatherCondition.SNOW, WeatherCondition.SNOW_SHOWERS, WeatherCondition.FREEZING_RAIN,
    WeatherCondition.THUNDERSTORM -> true
    else -> false
}

enum class WeatherScenarioKind {
    CLEAR,
    VARIABLE_SKY,
    VEILED,
    OVERCAST,
    DRY_UNSPECIFIED,
    SHOWERS,
    RAIN,
    SNOW,
    FREEZING_RAIN,
    THUNDERSTORM,
    PRECIPITATION_UNCERTAIN,
    OTHER,
    FOG,
    UNDETERMINED
}

enum class WeatherScenarioTiming {
    NONE,
    EARLY,
    MIDDLE,
    LATE,
    THROUGHOUT
}
