@file:kotlinx.serialization.UseSerializers(com.meteocompare.app.core.util.ArchiveInstantSerializer::class, com.meteocompare.app.core.util.ArchiveDateSerializer::class, com.meteocompare.app.core.util.ArchiveZoneSerializer::class)

package com.meteocompare.app.domain.util

import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.model.PrecipitationThresholds
import com.meteocompare.app.domain.usecase.ForecastConsensus
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Corroboration, not event probability. Amount is liquid-equivalent, conditional on supporting models. */
@kotlinx.serialization.Serializable
data class SignificantPrecipitationEpisode(
    val condition: WeatherCondition,
    val start: Instant,
    val endExclusive: Instant,
    val minimumFamilySupport: Double,
    val minimumSupportingFamilies: Int,
    val conditionalWaterEquivalentMm: Double?,
    val maximumCapeJkg: Double?
)

/** An episode is a continuous run of hourly slots with >= half of expected
 * family weight and >= two independent families. Snow/ice/thunder require a
 * native WMO code and positive quantitative evidence in the same model/slot;
 * CAPE alone never supplies a thunderstorm vote. Rain uses the hourly PoP
 * amount threshold. No filling gaps, severity tie-break or snow-depth conversion. */
internal fun significantPrecipitationEpisodes(forecast: CityForecast, date: LocalDate, zone: ZoneId): List<SignificantPrecipitationEpisode> {
    val start = date.atStartOfDay(zone).toInstant()
    val end = date.plusDays(1).atStartOfDay(zone).toInstant()
    val result = mutableListOf<SignificantPrecipitationEpisode>()
    val active = mutableMapOf<WeatherCondition, SignificantPrecipitationEpisode>()
    var hour = start
    while (hour < end) {
        val eligible = forecast.conditionModelScope.at(hour)
        val weights = ForecastConsensus.familyBalancedWeights(eligible)
        val expected = eligible.map(ForecastConsensus::groupFor).distinct().size
        data class Vote(val model: WeatherModel, val weight: Double, val amount: Double, val cape: Double?)
        val votes = mutableMapOf<WeatherCondition, MutableList<Vote>>()
        for (model in eligible) {
            val series = forecast.seriesByModel[model]?.hourly ?: continue
            val i = series.exactIndex(hour) ?: continue
            val j = HourlySampling.nextHourIndex(series, i) ?: continue
            val amount = series.precipitation.getOrNull(j)?.takeIf { it.isFinite() && it > 0.0 && it <= 1000.0 } ?: continue
            val native = WeatherCondition.fromWmoCode(series.weatherCode.getOrNull(j))
            val category = when (native) {
                WeatherCondition.SNOW, WeatherCondition.SNOW_SHOWERS -> WeatherCondition.SNOW
                WeatherCondition.FREEZING_RAIN -> WeatherCondition.FREEZING_RAIN
                WeatherCondition.THUNDERSTORM -> WeatherCondition.THUNDERSTORM
                WeatherCondition.DRIZZLE, WeatherCondition.RAIN, WeatherCondition.RAIN_SHOWERS ->
                    if (amount > PrecipitationThresholds.HOURLY_OCCURRENCE_MM) WeatherCondition.RAIN else null
                else -> if (amount > PrecipitationThresholds.HOURLY_OCCURRENCE_MM &&
                    series.temperature2m.getOrNull(i)?.let { it.isFinite() && it > 2.0 } == true) WeatherCondition.RAIN else null
            } ?: continue
            val cape = series.cape.getOrNull(i)?.takeIf { it.isFinite() && it >= 0.0 }
            votes.getOrPut(category) { mutableListOf() }.add(Vote(model, weights[model] ?: 0.0, amount, cape))
        }
        val accepted = mutableSetOf<WeatherCondition>()
        for ((category, rows) in votes) {
            val mass = rows.sumOf { it.weight }
            val families = rows.map { ForecastConsensus.groupFor(it.model) }.distinct().size
            val support = if (expected > 0) mass / expected else 0.0
            if (families < 2 || support + 1e-12 < 0.5 || mass <= 0.0) continue
            accepted.add(category)
            val amount = rows.sumOf { it.amount * it.weight } / mass
            val cape = rows.mapNotNull { it.cape }.maxOrNull()
            val previous = active[category]
            val next = if (previous != null) previous.copy(
                endExclusive = hour.plusSeconds(3600), minimumFamilySupport = minOf(previous.minimumFamilySupport, support),
                minimumSupportingFamilies = minOf(previous.minimumSupportingFamilies, families),
                conditionalWaterEquivalentMm = (previous.conditionalWaterEquivalentMm ?: 0.0) + amount,
                maximumCapeJkg = listOfNotNull(previous.maximumCapeJkg, cape).maxOrNull()
            ) else SignificantPrecipitationEpisode(category, hour, hour.plusSeconds(3600), support, families, amount, cape)
            active[category] = next
        }
        for (category in active.keys.toList()) if (category !in accepted) active.remove(category)?.let(result::add)
        hour = hour.plusSeconds(3600)
    }
    result.addAll(active.values)
    return result.sortedWith(compareBy({ it.start }, { it.condition.ordinal }))
}
