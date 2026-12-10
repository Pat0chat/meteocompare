package com.meteocompare.app.domain.util

/** Keep the integer label on the same side of the raw 50% decision boundary.
 * Other rounded percentages and all model values are unchanged. */
internal fun isPrecipitationBelowRoundedThreshold(rounded: Int?, raw: Double?): Boolean =
    rounded == 50 && raw != null && raw.isFinite() && raw >= 0.0 && raw < 0.5

internal fun displayPrecipitationPercent(rounded: Int?, raw: Double?): Int? =
    if (isPrecipitationBelowRoundedThreshold(rounded, raw)) 49 else rounded

/** Text is explicit rather than claiming that 49.625% equals 49%. */
internal fun displayPrecipitationLabel(rounded: Int?, raw: Double?): String? =
    if (isPrecipitationBelowRoundedThreshold(rounded, raw)) "<50%" else rounded?.let { "$it%" }

/** A lower central gust from a different sample is not a physically comparable
 * gust estimate. Hide it on consolidated displays, not in raw diagnostics. */
internal fun displayWindGust(wind: Double?, gust: Double?): Double? =
    gust?.takeUnless { wind != null && wind.isFinite() && it.isFinite() && it < wind }
