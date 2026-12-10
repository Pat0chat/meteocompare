package com.meteocompare.app.core.locale

import androidx.annotation.StringRes
import com.meteocompare.app.R
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.util.ConditionDecision
import com.meteocompare.app.domain.util.ConditionReason
import com.meteocompare.app.domain.util.ConditionStatus
import com.meteocompare.app.domain.util.ConditionWindowKind
import com.meteocompare.app.domain.util.PrecipitationEvidence
import com.meteocompare.app.domain.util.hasCorroboratedOccurrence
import com.meteocompare.app.domain.util.publicForecastCondition
import com.meteocompare.app.domain.util.PublicForecastQualifier
import com.meteocompare.app.domain.model.DivergentForecastDimension

/**
 * Source unique du libellé localisé associé à une condition météo.
 *
 * Ce mapping est partagé par Compose, l'accessibilité et les widgets Glance.
 * Une condition absente est traitée comme inconnue, ce qui couvre aussi les
 * caches antérieurs à l'ajout de la condition courante.
 */
@StringRes
internal fun weatherConditionLabelRes(condition: WeatherCondition?): Int = when (condition) {
    WeatherCondition.CLEAR -> R.string.weather_clear
    WeatherCondition.MAINLY_CLEAR -> R.string.weather_mainly_clear
    WeatherCondition.PARTLY_CLOUDY -> R.string.weather_partly_cloudy
    WeatherCondition.VEILED -> R.string.weather_veiled
    WeatherCondition.OVERCAST -> R.string.weather_overcast
    WeatherCondition.FOG -> R.string.weather_fog
    WeatherCondition.DRIZZLE -> R.string.weather_drizzle
    WeatherCondition.RAIN -> R.string.weather_rain
    WeatherCondition.FREEZING_RAIN -> R.string.weather_freezing_rain
    WeatherCondition.SNOW -> R.string.weather_snow
    WeatherCondition.RAIN_SHOWERS -> R.string.weather_rain_showers
    WeatherCondition.SNOW_SHOWERS -> R.string.weather_snow_showers
    WeatherCondition.THUNDERSTORM -> R.string.weather_thunderstorm
    WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN -> R.string.weather_rain
    WeatherCondition.FROZEN_PRECIPITATION_UNCERTAIN -> R.string.weather_snow
    WeatherCondition.PRECIPITATION_TYPE_UNCERTAIN -> R.string.weather_precip_type_uncertain
    WeatherCondition.UNKNOWN,
    null -> R.string.weather_unknown
}

/** Main label shared by all surfaces, including missing and ambiguous forecasts. */
@StringRes
internal fun forecastConditionLabelRes(condition: WeatherCondition?, decision: ConditionDecision?): Int {
    val public = publicForecastCondition(condition, decision)
    return when {
        decision?.status == ConditionStatus.UNAVAILABLE -> R.string.condition_forecast_unavailable
        public.qualifier == PublicForecastQualifier.PRECIPITATION_PROBABLE ->
            if (public.condition == WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN) R.string.public_rain_likely else R.string.public_precip_likely
        public.qualifier == PublicForecastQualifier.PRECIPITATION_POSSIBLE -> {
            val possible = if (public.condition?.isSky == true) public.secondaryCondition else public.condition
            when (possible) {
                WeatherCondition.SNOW, WeatherCondition.SNOW_SHOWERS, WeatherCondition.FROZEN_PRECIPITATION_UNCERTAIN ->
                    if (public.condition == WeatherCondition.OVERCAST) R.string.public_cloudy_snow_possible else R.string.public_snow_possible
                WeatherCondition.FREEZING_RAIN -> R.string.public_freezing_possible
                WeatherCondition.THUNDERSTORM -> R.string.public_thunder_possible
                WeatherCondition.RAIN, WeatherCondition.RAIN_SHOWERS, WeatherCondition.DRIZZLE, WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN -> when {
                    public.condition == WeatherCondition.OVERCAST -> R.string.public_cloudy_precip_possible
                    public.condition?.isSky == true && decision?.timeWindow?.kind == ConditionWindowKind.PERIOD && decision.skyVoteShares.size > 1 -> R.string.public_variable_rain_possible
                    else -> R.string.public_rain_possible
                }
                else -> R.string.public_precip_possible
            }
        }
        public.qualifier == PublicForecastQualifier.VARIABLE_SKY -> R.string.condition_variable_sky
        public.qualifier == PublicForecastQualifier.VARIABLE_WITH_PRECIPITATION ->
            if (public.secondaryCondition in setOf(WeatherCondition.RAIN, WeatherCondition.RAIN_SHOWERS, WeatherCondition.DRIZZLE, WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN)) R.string.public_variable_rain else R.string.public_variable_precip
        public.qualifier == PublicForecastQualifier.TRACE_POSSIBLE -> weatherConditionLabelRes(public.condition)
        decision?.reasons?.contains(ConditionReason.SKY_INTERPOLATION) == true -> R.string.condition_variable_sky
        public.condition != null && public.condition != WeatherCondition.UNKNOWN -> weatherConditionLabelRes(public.condition)
        decision?.precipitationEvidence == PrecipitationEvidence.WET -> R.string.weather_precip_type_uncertain
        decision?.status == ConditionStatus.AMBIGUOUS -> R.string.condition_explanation_no_condition
        else -> R.string.condition_forecast_unavailable
    }
}

/** Describes the corroborated occurrence, never the accuracy of the exact subtype. */
@StringRes
internal fun conditionScenarioSummaryRes(decision: ConditionDecision?): Int? {
    val qualifier = publicForecastCondition(decision?.condition, decision).qualifier
    return when {
        decision?.status == ConditionStatus.INCOMPLETE -> R.string.condition_partial_data_short
        qualifier == PublicForecastQualifier.TRACE_POSSIBLE -> R.string.public_trace_possible
        qualifier != PublicForecastQualifier.NORMAL -> null
        hasCorroboratedOccurrence(decision) && decision?.precipitationEvidence == PrecipitationEvidence.WET -> R.string.condition_wet_agreement_short
        hasCorroboratedOccurrence(decision) && decision?.precipitationEvidence == PrecipitationEvidence.DRY -> R.string.condition_dry_agreement_short
        else -> null
    }
}

@StringRes
internal fun divergenceLabelRes(dimension: DivergentForecastDimension): Int =
    when (dimension) {
        DivergentForecastDimension.TEMP_MAX -> R.string.divergence_temp_max
        DivergentForecastDimension.TEMP_MIN -> R.string.divergence_temp_min
        DivergentForecastDimension.PRECIPITATION_OCCURRENCE -> R.string.divergence_precip_occurrence
        DivergentForecastDimension.PRECIPITATION_AMOUNT -> R.string.divergence_precip_amount
        DivergentForecastDimension.WIND -> R.string.divergence_wind
        DivergentForecastDimension.GUSTS -> R.string.divergence_gusts
        DivergentForecastDimension.PRECIPITATION_TYPE -> R.string.divergence_precip_type
    }
