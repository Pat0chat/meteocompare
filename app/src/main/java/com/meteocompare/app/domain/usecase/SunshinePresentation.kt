package com.meteocompare.app.domain.usecase

import com.meteocompare.app.domain.model.WeatherCondition

/** Descriptive display thresholds, not a physical correction or a probability of accuracy. */
fun SunshineEstimate.hasCloudSunContrast(hourly: Boolean, cloudPercent: Int?, sky: WeatherCondition? = null): Boolean =
    hourly && hours >= 0.75 && sky != WeatherCondition.VEILED &&
        (sky == WeatherCondition.OVERCAST || (cloudPercent ?: -1) >= 85)

fun SunshineEstimate.hasWideDispersion(hourly: Boolean): Boolean {
    val low = familyMinHours ?: return false
    val high = familyMaxHours ?: return false
    return dispersionFamilyCount >= 2 && high - low >= (if (hourly) 0.5 else 2.0)
}

fun SunshineEstimate.hasWideEvidence(hourly: Boolean): Boolean =
    upperHours - lowerHours >= (if (hourly) 0.5 else 2.0)

fun SunshineEstimate.isUncertain(hourly: Boolean, cloudPercent: Int? = null, sky: WeatherCondition? = null): Boolean =
    hasWideDispersion(hourly) || hasWideEvidence(hourly) || hasCloudSunContrast(hourly, cloudPercent, sky) ||
        familyCoverage < 0.75
