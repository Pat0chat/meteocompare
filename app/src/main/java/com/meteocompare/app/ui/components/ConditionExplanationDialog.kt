package com.meteocompare.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.meteocompare.app.R
import com.meteocompare.app.core.locale.LocalClockFormatPreference
import com.meteocompare.app.core.locale.WeatherTimeFormat
import com.meteocompare.app.core.locale.formatConditionTimeWindow
import com.meteocompare.app.core.locale.forecastConditionLabelRes
import com.meteocompare.app.core.locale.weatherConditionLabelRes
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.core.units.LocalWeatherUnits
import com.meteocompare.app.core.units.WeatherUnit
import com.meteocompare.app.domain.util.*
import java.text.NumberFormat
import kotlin.math.roundToInt

/** Public explanation: a headline, weather values and a short visual account of the selection.
 * Exact-condition agreement, native support and effective weights stay in the diagnostic export. */
@Composable
internal fun ConditionExplanationDialog(
    condition: WeatherCondition?,
    decision: ConditionDecision?,
    isNight: Boolean,
    onDismiss: () -> Unit
) {
    val public = publicForecastCondition(condition, decision)
    val locale = LocalConfiguration.current.locales[0]
    val clock = WeatherTimeFormat.clock(locale, LocalClockFormatPreference.current)
    val percent = NumberFormat.getPercentInstance(locale)
    val units = LocalWeatherUnits.current
    val scheme = MaterialTheme.colorScheme
    val status = decision?.status ?: if (condition == null) ConditionStatus.UNAVAILABLE else null
    ConditionInfoDialog(
        title = stringResource(R.string.condition_detail_title),
        testTag = "condition_explanation_dialog",
        closeButtonTag = "condition_dialog_close",
        onDismiss = onDismiss
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().testTag("condition_headline_panel"),
            shape = RoundedCornerShape(20.dp),
            color = scheme.surfaceContainerHigh
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // The headline uses the same primary/secondary weather pictograms as the timeline.
                val primary = public.condition
                val secondary = public.secondaryCondition?.takeIf { it != primary }
                if (primary != null) {
                    Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
                        if (secondary == null) WeatherIconDecorative(primary, size = 60.dp, isNight = isNight)
                        else {
                            WeatherIconDecorative(primary, modifier = Modifier.align(Alignment.TopStart),
                                size = 56.dp, isNight = isNight)
                            SecondaryConditionBadge(secondary, size = 38.dp,
                                modifier = Modifier.align(Alignment.BottomEnd), isNight = isNight)
                        }
                    }
                }
                Text(
                    stringResource(forecastConditionLabelRes(condition, decision)),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        decision?.timeWindow?.let { timeWindow -> ConditionTimeWindowPanel(timeWindow) }
        val explanation = when {
            status == ConditionStatus.UNAVAILABLE -> R.string.condition_status_unavailable_desc
            status == ConditionStatus.INCOMPLETE -> R.string.public_partial_explanation
            public.qualifier == PublicForecastQualifier.TRACE_POSSIBLE -> R.string.public_trace_explanation
            public.qualifier == PublicForecastQualifier.PRECIPITATION_PROBABLE -> R.string.condition_calculation_probable_reason
            public.qualifier == PublicForecastQualifier.PRECIPITATION_POSSIBLE -> if (public.condition?.isSky == true) R.string.public_wet_disagreement_explanation else R.string.public_zero_amount_explanation
            public.qualifier == PublicForecastQualifier.VARIABLE_SKY -> R.string.public_variable_sky_explanation
            public.qualifier == PublicForecastQualifier.VARIABLE_WITH_PRECIPITATION -> R.string.public_variable_explanation
            public.condition?.isGenericPrecipitation == true -> R.string.public_type_explanation
            status == ConditionStatus.AMBIGUOUS -> R.string.public_ambiguous_explanation
            hasWetZeroCentralAmount(decision) -> R.string.public_zero_amount_explanation
            ConditionReason.SKY_INTERPOLATION in decision?.reasons.orEmpty() -> R.string.public_sky_explanation
            else -> null
        }
        explanation?.let {
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("condition_public_explanation_panel"),
                shape = RoundedCornerShape(16.dp),
                color = scheme.secondaryContainer,
                contentColor = scheme.onSecondaryContainer
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(Icons.Outlined.Info, contentDescription = null, modifier = Modifier.size(22.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (status != ConditionStatus.UNAVAILABLE) {
                            Text(stringResource(R.string.condition_calculation_reason_title),
                                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        }
                        Text(stringResource(it), modifier = Modifier.testTag("condition_public_explanation"),
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        if (decision != null) {
            val probability = decision.precipitationProbabilityRaw?.takeIf { it.isFinite() && it in 0.0..1.0 }
            val amount = decision.centralPrecipitationMm?.takeIf { it.isFinite() && it >= 0.0 }
            // A missing value is never rendered as zero. At large font sizes or
            // on a narrow phone the tiles stack instead of truncating their labels.
            if (probability != null || amount != null) {
                val probabilityTile = probability?.let {
                    if (com.meteocompare.app.domain.util.isPrecipitationBelowRoundedThreshold((it * 100).roundToInt(), it)) "<${percent.format(0.5)}"
                    else percent.format((it * 100).roundToInt() / 100.0)
                }
                val amountTile = amount?.let {
                    units.format(it, WeatherUnit.PRECIPITATION, digits = 2, locale = locale)
                }
                ConditionWeatherValues(probabilityTile, amountTile)
            }
            if (status != ConditionStatus.UNAVAILABLE && decision.origin != ConditionOrigin.NONE) {
                ConditionCalculationPanel(decision, public, isNight)
            }
            val alternatives = if (status == ConditionStatus.AMBIGUOUS || condition?.isGenericPrecipitation == true || public.condition?.isGenericPrecipitation == true || public.qualifier == PublicForecastQualifier.PRECIPITATION_PROBABLE || public.qualifier == PublicForecastQualifier.PRECIPITATION_POSSIBLE)
                visibleConditionAlternatives(decision)
                    .filter { weatherConditionLabelRes(it) != weatherConditionLabelRes(public.condition) }
                    .distinctBy(::weatherConditionLabelRes).take(2) else emptyList()
            if (alternatives.isNotEmpty()) {
                Text(stringResource(R.string.condition_explanation_alternatives_title),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                    color = scheme.surfaceContainerLow, border = BorderStroke(1.dp, scheme.outlineVariant)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        alternatives.forEachIndexed { index, alternative ->
                            if (index > 0) HorizontalDivider(color = scheme.outlineVariant)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                WeatherIconDecorative(alternative, size = 36.dp, isNight = isNight)
                                Text(stringResource(weatherConditionLabelRes(alternative)),
                                    style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
            if (decision.significantEpisodes.isNotEmpty()) {
                Text(stringResource(R.string.condition_episode_summary), style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold)
                for (episode in decision.significantEpisodes) {
                    val zone = decision.timeWindow?.zone ?: java.time.ZoneOffset.UTC
                    val time = formatConditionTimeWindow(ConditionTimeWindow(episode.start, episode.endExclusive, zone), locale, clock)
                    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                        color = scheme.surfaceContainerLow, border = BorderStroke(1.dp, scheme.outlineVariant)) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SecondaryConditionBadge(episode.condition, size = 40.dp)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(stringResource(weatherConditionLabelRes(episode.condition)),
                                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text(time, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Explain actual evidence without exposing technical confidence scores or inventing votes. */
@Composable
private fun ConditionCalculationPanel(decision: ConditionDecision, public: PublicForecastCondition, isNight: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val source = when (decision.origin) {
        ConditionOrigin.MODEL_CONSENSUS -> if (decision.timeWindow?.kind == ConditionWindowKind.PERIOD)
            R.string.condition_calculation_period_consensus else R.string.condition_calculation_consensus
        ConditionOrigin.HOURLY_WMO -> R.string.condition_calculation_native
        ConditionOrigin.SAME_MODEL_VARIABLES -> R.string.condition_calculation_variables
        ConditionOrigin.HOURLY_DOMINANT -> R.string.condition_calculation_hourly
        ConditionOrigin.DAILY_WMO_MAXIMUM -> R.string.condition_calculation_daily_maximum
        ConditionOrigin.NONE -> return
    }
    Column(modifier = Modifier.fillMaxWidth().testTag("condition_calculation_panel"),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.condition_calculation_title),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Surface(shape = RoundedCornerShape(16.dp), color = scheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(), border = BorderStroke(1.dp, scheme.outlineVariant)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Outlined.Layers, contentDescription = null, tint = scheme.primary,
                        modifier = Modifier.size(28.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(stringResource(R.string.condition_calculation_source_title),
                            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(source), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                // Show the evidence relevant to the public decision, not a second headline.
                if (decision.origin == ConditionOrigin.MODEL_CONSENSUS) {
                    val detail = decision.agreementDetails
                    val showSky = public.condition?.isSky == true &&
                        (public.qualifier in setOf(PublicForecastQualifier.NORMAL, PublicForecastQualifier.VARIABLE_SKY) ||
                            (public.qualifier == PublicForecastQualifier.PRECIPITATION_POSSIBLE && decision.timeWindow?.kind == ConditionWindowKind.PERIOD) ||
                            (public.qualifier == PublicForecastQualifier.TRACE_POSSIBLE && public.condition == decision.condition &&
                                decision.skySelectionReason in setOf(SkySelectionReason.CLOUD_DEPARTURE, SkySelectionReason.CLOUD_INTERPOLATION))) &&
                        decision.skyVoteShares.isNotEmpty()
                    if (showSky) {
                        HorizontalDivider(color = scheme.outlineVariant)
                        ConditionSkyIllustration(decision, public, isNight)
                    } else if (decision.timeWindow?.kind == ConditionWindowKind.HOURLY) {
                        val zero = detail?.zeroShare
                        val trace = detail?.traceShare
                        val measurable = detail?.measurableShare
                        val dry = detail?.dryShare
                        val wet = detail?.wetShare
                        if (zero != null && trace != null && measurable != null &&
                            listOf(zero, trace, measurable).all { it in 0.0..1.0 } && zero + trace + measurable <= 1.0 + 1e-9) {
                            HorizontalDivider(color = scheme.outlineVariant)
                            ConditionAmountIllustration(zero, trace, measurable)
                        } else if (dry != null && wet != null && dry in 0.0..1.0 && wet in 0.0..1.0 && dry + wet <= 1.0 + 1e-9) {
                            HorizontalDivider(color = scheme.outlineVariant)
                            ConditionOccurrenceIllustration(dry, wet)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConditionSkyIllustration(decision: ConditionDecision, public: PublicForecastCondition, isNight: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val format = NumberFormat.getPercentInstance(LocalConfiguration.current.locales[0]).apply { maximumFractionDigits = 1 }
    val actualSelection = public.condition == decision.condition && public.qualifier in setOf(PublicForecastQualifier.NORMAL, PublicForecastQualifier.TRACE_POSSIBLE)
    val reason = if (actualSelection) decision.skySelectionReason else SkySelectionReason.INDEPENDENT_EVIDENCE
    val reasonRes = when (reason) {
        SkySelectionReason.MAJORITY -> R.string.condition_calculation_sky_majority
        SkySelectionReason.CLOUD_DEPARTURE -> R.string.condition_calculation_sky_departure
        SkySelectionReason.CLOUD_INTERPOLATION -> R.string.condition_calculation_sky_interpolation
        SkySelectionReason.CATEGORY_MODE -> R.string.condition_calculation_sky_mode
        SkySelectionReason.INDEPENDENT_EVIDENCE, null -> R.string.condition_calculation_sky_independent
    }
    Column(Modifier.fillMaxWidth().testTag("condition_sky_illustration"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.condition_calculation_sky_votes), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        decision.skyVoteShares.entries.sortedByDescending { it.value }.forEach { (sky, share) ->
            val selected = actualSelection && sky == public.condition
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WeatherIconDecorative(sky, size = 28.dp, isNight = isNight)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(weatherConditionLabelRes(sky)), style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(scheme.surfaceContainerHighest)) {
                        Box(Modifier.fillMaxWidth(share.toFloat().coerceIn(0f, 1f)).fillMaxHeight()
                            .background(if (selected) scheme.primary else scheme.tertiary))
                    }
                }
                Text(format.format(share), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
        }
        if (reason == SkySelectionReason.CLOUD_DEPARTURE || reason == SkySelectionReason.CLOUD_INTERPOLATION) {
            decision.centralCloudPercent?.takeIf { it.isFinite() && it in 0.0..100.0 }?.let { cloud ->
                Text(stringResource(R.string.condition_calculation_cloud_value, format.format(cloud / 100.0)),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
        }
        Text(stringResource(reasonRes), modifier = Modifier.testTag("condition_sky_selection_reason"),
            style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.condition_calculation_sky_note), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
    }
}

@Composable
private fun ConditionOccurrenceIllustration(dry: Double, wet: Double) {
    val scheme = MaterialTheme.colorScheme
    val unresolved = (1.0 - dry - wet).coerceAtLeast(0.0)
    ConditionShareIllustration(listOf(
        Triple(dry, R.string.condition_calculation_dry, scheme.tertiary),
        Triple(wet, R.string.condition_calculation_wet, scheme.primary),
        Triple(unresolved, R.string.condition_calculation_unresolved, scheme.outline)
    ), "condition_occurrence_illustration", R.string.condition_calculation_votes_note)
}

@Composable
private fun ConditionAmountIllustration(zero: Double, trace: Double, measurable: Double) {
    val scheme = MaterialTheme.colorScheme
    ConditionShareIllustration(listOf(
        Triple(zero, R.string.condition_calculation_zero, scheme.tertiary),
        Triple(trace, R.string.condition_calculation_trace, scheme.secondary),
        Triple(measurable, R.string.condition_calculation_measurable, scheme.primary),
        Triple((1.0 - zero - trace - measurable).coerceAtLeast(0.0), R.string.condition_calculation_unresolved, scheme.outline)
    ), "condition_amount_illustration", R.string.condition_calculation_amount_note)
}

@Composable
private fun ConditionShareIllustration(portions: List<Triple<Double, Int, androidx.compose.ui.graphics.Color>>, tag: String, note: Int) {
    val scheme = MaterialTheme.colorScheme
    val format = NumberFormat.getPercentInstance(LocalConfiguration.current.locales[0]).apply { maximumFractionDigits = 1 }
    Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.condition_calculation_votes_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)).background(scheme.surfaceContainerHighest)) {
            portions.forEach { (share, _, color) ->
                if (share > 1e-9) Spacer(Modifier.weight(share.toFloat()).fillMaxHeight().background(color))
            }
        }
        portions.forEachIndexed { index, (share, label, color) ->
            if (index < portions.lastIndex || share > 1e-9) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(color))
                    Text(stringResource(label), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text(format.format(share), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Text(stringResource(note), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
    }
}

@Composable
private fun ConditionWeatherValues(probability: String?, amount: String?) {
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("condition_weather_values")) {
        val sideBySide = probability != null && amount != null && maxWidth >= 280.dp &&
            LocalDensity.current.fontScale <= 1.15f
        if (sideBySide) {
            Row(modifier = Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ConditionWeatherValue(stringResource(R.string.public_precip_probability), checkNotNull(probability),
                    "condition_precip_probability_value", Modifier.weight(1f).fillMaxHeight(), probability = true)
                ConditionWeatherValue(stringResource(R.string.public_precip_amount), checkNotNull(amount),
                    "condition_precip_amount_value", Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                probability?.let {
                    ConditionWeatherValue(stringResource(R.string.public_precip_probability), it,
                        "condition_precip_probability_value", Modifier.fillMaxWidth(), probability = true, stacked = true)
                }
                amount?.let {
                    ConditionWeatherValue(stringResource(R.string.public_precip_amount), it,
                        "condition_precip_amount_value", Modifier.fillMaxWidth(), stacked = true)
                }
            }
        }
    }
}

@Composable
private fun ConditionWeatherValue(
    label: String, value: String, tag: String, modifier: Modifier,
    probability: Boolean = false, stacked: Boolean = false
) {
    val scheme = MaterialTheme.colorScheme
    Surface(modifier = modifier, shape = RoundedCornerShape(16.dp),
        color = scheme.surfaceContainerLow, border = BorderStroke(1.dp, scheme.outlineVariant)) {
        if (stacked) {
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                ConditionValueGlyph(probability)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    ConditionValueText(label, value, tag)
                }
            }
        } else {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                ConditionValueGlyph(probability)
                ConditionValueText(label, value, tag)
            }
        }
    }
}

@Composable
private fun ConditionValueGlyph(probability: Boolean) {
    if (probability) WeatherIconDecorative(WeatherCondition.RAIN, size = 27.dp)
    else Icon(Icons.Outlined.WaterDrop, contentDescription = null,
        modifier = Modifier.size(27.dp), tint = MaterialTheme.colorScheme.primary)
}

@Composable
private fun ConditionValueText(label: String, value: String, tag: String) {
    Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
        modifier = Modifier.testTag(tag))
    Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The same panel is used for model/hourly consensus and daily day/night summaries.
 * The interval is taken from the diagnostic, never inferred from the device clock.
 */
@Composable
private fun ConditionTimeWindowPanel(window: ConditionTimeWindow) {
    val locale = LocalConfiguration.current.locales[0]
    val preference = LocalClockFormatPreference.current
    val clock = WeatherTimeFormat.clock(locale, preference)
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("condition_time_window"),
        shape = RoundedCornerShape(16.dp),
        color = scheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                stringResource(R.string.condition_explanation_window_title),
                style = MaterialTheme.typography.titleSmall,
                color = scheme.onSurfaceVariant
            )
            Text(
                formatConditionTimeWindow(window, locale, clock),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                modifier = Modifier.testTag("condition_time_window_value")
            )
            if (window.kind == ConditionWindowKind.HOURLY_MIXED) {
                val precedingWindow = ConditionTimeWindow(
                    window.start.minusSeconds(3_600L), window.start, window.zone,
                    ConditionWindowKind.HOURLY_PRECEDING
                )
                Text(
                    stringResource(R.string.condition_explanation_window_precipitation_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant
                )
                Text(
                    formatConditionTimeWindow(precedingWindow, locale, clock),
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurface,
                    modifier = Modifier.testTag("condition_time_window_precipitation")
                )
            }
            if (window.kind == ConditionWindowKind.HOURLY_PRECEDING || window.kind == ConditionWindowKind.HOURLY_MIXED) {
                Text(stringResource(if (window.kind == ConditionWindowKind.HOURLY_PRECEDING)
                    R.string.condition_explanation_window_hourly_precip_note else R.string.condition_explanation_window_hourly_mixed_note),
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
    }
}
