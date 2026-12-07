package com.meteocompare.app.domain.model

/** Same-model evidence of a luminous high-cloud veil. Cloud amount is not opacity.
 * Continuous support avoids a cascade of independent on/off thresholds.
 * The final icon is necessarily categorical; this score is not a probability.
 */
object SolarSkyInterpretation {
    private fun rise(value: Double, low: Double, high: Double) = ((value-low)/(high-low)).coerceIn(0.0,1.0)

    fun veilSupport(totalCloudPercent: Int?, lowCloudPercent: Int?, midCloudPercent: Int?,
        highCloudPercent: Int?, sunshineSeconds: Double?, directNormalIrradianceWm2: Double?): Double {
        val total = totalCloudPercent?.takeIf { it in 0..100 } ?: return 0.0
        val low = lowCloudPercent?.takeIf { it in 0..100 } ?: return 0.0
        val mid = midCloudPercent?.takeIf { it in 0..100 } ?: return 0.0
        val high = highCloudPercent?.takeIf { it in 0..100 } ?: return 0.0
        val duration = sunshineSeconds?.takeIf { it.isFinite() && it in 0.0..3600.0 }
        val dni = directNormalIrradianceWm2?.takeIf { it.isFinite() && it in 0.0..1500.0 }
        val solar = if (duration != null) rise(duration,300.0,1500.0)
            else dni?.let { rise(it,80.0,240.0) } ?: 0.0
        return rise(total.toDouble(),75.0,95.0) * (1-rise(low.toDouble(),15.0,65.0)) *
            (1-rise(mid.toDouble(),20.0,75.0)) * rise(high.toDouble(),55.0,90.0) * solar
    }

    fun isVeiledSky(totalCloudPercent: Int?, lowCloudPercent: Int?, midCloudPercent: Int?,
        highCloudPercent: Int?, sunshineSeconds: Double?, directNormalIrradianceWm2: Double?): Boolean =
        veilSupport(totalCloudPercent, lowCloudPercent, midCloudPercent, highCloudPercent,
            sunshineSeconds, directNormalIrradianceWm2) >= 0.15

    /** Do not hide fog, precipitation, or a clear sky behind an inferred veil. */
    fun refine(condition: WeatherCondition?, veiled: Boolean): WeatherCondition? =
        if ((condition == WeatherCondition.OVERCAST || condition == WeatherCondition.PARTLY_CLOUDY) && veiled)
            WeatherCondition.VEILED else condition
}
