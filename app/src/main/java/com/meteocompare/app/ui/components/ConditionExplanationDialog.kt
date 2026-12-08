package com.meteocompare.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.meteocompare.app.R
import com.meteocompare.app.core.locale.LocalClockFormatPreference
import com.meteocompare.app.core.locale.WeatherTimeFormat
import com.meteocompare.app.core.locale.formatConditionTimeWindow
import com.meteocompare.app.domain.util.ConditionTimeWindow
import com.meteocompare.app.domain.util.ConditionWindowKind
import com.meteocompare.app.core.locale.forecastConditionLabelRes
import com.meteocompare.app.core.locale.weatherConditionLabelRes
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.util.ConditionDecision
import com.meteocompare.app.domain.util.ConditionOrigin
import com.meteocompare.app.domain.util.ConditionReason
import com.meteocompare.app.domain.util.ConditionStatus
import com.meteocompare.app.domain.util.visibleConditionAlternatives
import com.meteocompare.app.domain.util.hasWeakAmountWetSignal
import com.meteocompare.app.domain.util.hasWetZeroCentralAmount
import kotlin.math.roundToInt

/** One themed, scrollable explanation shared by Home, chronologies, tables and charts. */
@Composable
internal fun ConditionExplanationDialog(
    condition: WeatherCondition?,
    decision: ConditionDecision?,
    isNight: Boolean,
    onDismiss: () -> Unit
) {
    // The icon already displays "unavailable" when both the condition and its
    // diagnostic are missing. Explain that same state in the dialog instead of
    // contradicting the icon with "status not specified".
    val status = decision?.status ?: if (condition == null) ConditionStatus.UNAVAILABLE else null
    val scheme = MaterialTheme.colorScheme
    ConditionInfoDialog(
        title = stringResource(R.string.condition_detail_title),
        testTag = "condition_explanation_dialog",
        closeButtonTag = "condition_dialog_close",
        onDismiss = onDismiss
    ) {
        ConditionHero(condition, decision, status, isNight)
        decision?.timeWindow?.let { timeWindow ->
            ConditionTimeWindowPanel(timeWindow, decision)
        }
        Text(
            stringResource(status?.let(::statusDescriptionRes)
                ?: R.string.condition_status_not_specified_desc),
            modifier = Modifier.padding(horizontal = 4.dp),
            color = scheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium
        )
        if (condition == null && decision?.precipitationEvidence == com.meteocompare.app.domain.util.PrecipitationEvidence.WET) {
            Text(stringResource(R.string.condition_wet_unknown_type), style = MaterialTheme.typography.bodySmall)
        }
        if (decision?.reasons?.contains(ConditionReason.SKY_INTERPOLATION) == true) {
            Text(stringResource(R.string.condition_variable_sky), style = MaterialTheme.typography.bodyMedium)
        }
        decision?.significantEpisodes.orEmpty().forEach { episode ->
            val zone = decision?.timeWindow?.zone ?: java.time.ZoneOffset.UTC
            val locale = LocalConfiguration.current.locales[0]
            val clock = WeatherTimeFormat.clock(locale, LocalClockFormatPreference.current)
            val time = formatConditionTimeWindow(ConditionTimeWindow(episode.start, episode.endExclusive, zone), locale, clock)
            Text(stringResource(R.string.condition_episode_summary,
                stringResource(weatherConditionLabelRes(episode.condition)), time),
                style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.condition_episode_support,
                (episode.minimumFamilySupport * 100).roundToInt(), episode.minimumSupportingFamilies),
                style = MaterialTheme.typography.bodySmall)
            episode.conditionalWaterEquivalentMm?.let { amount ->
                Text(stringResource(R.string.condition_episode_amount, java.text.NumberFormat.getNumberInstance(locale).apply {
                    maximumFractionDigits = 2
                }.format(amount)), style = MaterialTheme.typography.bodySmall)
            }
        }
        val alternatives = visibleConditionAlternatives(decision)
        if (alternatives.isNotEmpty()) {
            DiagnosticSectionTitle(stringResource(R.string.condition_explanation_alternatives_title))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                alternatives.forEach { alternative ->
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp),
                        color = scheme.surfaceContainerLow
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            WeatherIconDecorative(alternative, size = 38.dp, isNight = isNight)
                            Text(
                                stringResource(weatherConditionLabelRes(alternative)),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 2
                            )
                        }
                    }
                }
            }
        }
        if (decision != null) {
            DiagnosticSectionTitle(stringResource(R.string.condition_explanation_data_title))
            Surface(shape = RoundedCornerShape(16.dp), color = scheme.surfaceContainerLow) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    DetailField(
                        stringResource(R.string.condition_explanation_source_title),
                        stringResource(originLabelRes(decision.origin))
                    )
                    if (decision.origin != ConditionOrigin.NONE) {
                        val resource = if (decision.origin == ConditionOrigin.MODEL_CONSENSUS)
                            R.string.condition_explanation_model_coverage else R.string.condition_explanation_time_coverage
                        DiagnosticProgress(
                            label = stringResource(resource, (decision.coverage * 100).roundToInt()),
                            progress = decision.coverage.toFloat(),
                            tag = "condition_coverage"
                        )
                    }
                    decision.agreementDetails?.let { detail ->
                        if (detail.wetShare != null && detail.dryShare != null && detail.uncertainShare != null) {
                            Text(stringResource(R.string.condition_occurrence_shares,
                                (detail.wetShare * 100).roundToInt(), (detail.dryShare * 100).roundToInt(),
                                (detail.uncertainShare * 100).roundToInt()), style = MaterialTheme.typography.bodySmall)
                        }
                        detail.parentConditionAgreement?.let { value ->
                            DiagnosticProgress(stringResource(R.string.condition_parent_agreement, (value * 100).roundToInt()),
                                value.toFloat(), "condition_parent_agreement")
                        }
                        detail.occurrenceAgreement?.let { value ->
                            DiagnosticProgress(stringResource(R.string.condition_occurrence_agreement, (value * 100).roundToInt()),
                                value.toFloat(), "condition_occurrence_agreement")
                        }
                        if (detail.occurrenceCorroborated) Text(stringResource(R.string.condition_occurrence_corroborated),
                            style = MaterialTheme.typography.bodySmall)
                        detail.hierarchicalSkyAgreement?.let { value ->
                            DiagnosticProgress(stringResource(R.string.condition_hierarchical_sky_agreement, (value * 100).roundToInt()),
                                value.toFloat(), "condition_hierarchical_sky_agreement")
                        }
                        detail.skyAgreement?.let { value ->
                            DiagnosticProgress(stringResource(R.string.condition_sky_agreement,
                                (value * 100).roundToInt(), ((detail.skyCoverage ?: 0.0) * 100).roundToInt()),
                                value.toFloat(), "condition_sky_agreement")
                        }
                        detail.phaseAgreement?.let { value ->
                            DiagnosticProgress(stringResource(R.string.condition_phase_agreement, (value * 100).roundToInt()),
                                value.toFloat(), "condition_phase_agreement")
                        }
                        detail.nativeSupport?.takeUnless { condition?.isGenericPrecipitation == true }?.let { value ->
                            DiagnosticProgress(stringResource(R.string.condition_native_support, (value * 100).roundToInt()),
                                value.toFloat(), "condition_native_support")
                        }
                        if (detail.traceShare != null && detail.measurableShare != null && detail.amountCoverage != null) {
                            Text(stringResource(R.string.condition_amount_shares,
                                (detail.traceShare * 100).roundToInt(), (detail.measurableShare * 100).roundToInt(),
                                (detail.amountCoverage * 100).roundToInt()), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (condition?.isGenericPrecipitation == true) {
                        Text(stringResource(R.string.condition_exact_not_applicable), style = MaterialTheme.typography.bodySmall)
                    } else {
                        decision.agreement?.let { agreement ->
                            DiagnosticProgress(
                                label = stringResource(R.string.condition_explanation_agreement,
                                    (agreement * 100).roundToInt()),
                                progress = agreement.toFloat(),
                                tag = "condition_agreement"
                            )
                        }
                    }
                    if (decision.amountEvidence == com.meteocompare.app.domain.util.PrecipitationAmountEvidence.MIXED) {
                        Text(stringResource(R.string.condition_amount_mixed), style = MaterialTheme.typography.bodySmall)
                    }
                    if (hasWetZeroCentralAmount(decision)) {
                        Text(stringResource(R.string.condition_wet_zero_central),
                            color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                    if (hasWeakAmountWetSignal(decision)) {
                        Text(stringResource(R.string.condition_weak_amount_wet_signal),
                            color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (decision.reasons.isNotEmpty()) {
                DiagnosticSectionTitle(stringResource(R.string.condition_explanation_reasons_title))
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    decision.reasons.sortedBy { it.ordinal }.forEach { reason ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            Box(Modifier.padding(top = 7.dp).size(6.dp)
                                .background(scheme.tertiary, CircleShape))
                            Text(
                                stringResource(reasonLabelRes(reason)),
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
            decision.notablePhenomenon?.takeIf { it != condition }?.let { notable ->
                Surface(shape = RoundedCornerShape(14.dp), color = scheme.tertiaryContainer.copy(alpha = 0.56f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        WeatherIconDecorative(notable, size = 30.dp, isNight = isNight)
                        Text(
                            stringResource(R.string.condition_explanation_notable,
                                stringResource(weatherConditionLabelRes(notable))),
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onTertiaryContainer
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(2.dp))
    }
}

@Composable
private fun ConditionHero(
    condition: WeatherCondition?,
    decision: ConditionDecision?,
    status: ConditionStatus?,
    isNight: Boolean
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier.fillMaxWidth().background(
            Brush.linearGradient(
                listOf(scheme.primaryContainer.copy(alpha = 0.70f), scheme.secondaryContainer.copy(alpha = 0.55f))
            ),
            RoundedCornerShape(20.dp)
        ).padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Surface(shape = RoundedCornerShape(18.dp), color = scheme.surface.copy(alpha = 0.78f)) {
                Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
                    if (condition != null) {
                        WeatherIconDecorative(condition, size = 60.dp, isNight = isNight)
                    } else {
                        Text(
                            status?.let(::statusSymbol) ?: "—",
                            style = MaterialTheme.typography.headlineLarge,
                            color = scheme.onSurfaceVariant
                        )
                    }
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text(
                    stringResource(forecastConditionLabelRes(condition, decision)),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = scheme.onSurface,
                    maxLines = 3
                )
                ForecastScenarioSummary(decision)
                if (status != null) StatusPill(status)
                else Text(
                    stringResource(R.string.condition_status_not_specified),
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun DiagnosticSectionTitle(title: String) {
    Text(
        title,
        modifier = Modifier.padding(start = 4.dp, top = 2.dp),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold
    )
}

@Composable
private fun DetailField(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun DiagnosticProgress(label: String, progress: Float, tag: String) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
        LinearProgressIndicator(
            progress = { progress.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(6.dp).testTag(tag),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
        )
    }
}

/** The same panel is used for model/hourly consensus and daily day/night summaries.
 * The interval is taken from the diagnostic, never inferred from the device clock.
 */
@Composable
private fun ConditionTimeWindowPanel(window: ConditionTimeWindow, decision: ConditionDecision) {
    val locale = LocalConfiguration.current.locales[0]
    val preference = LocalClockFormatPreference.current
    val clock = WeatherTimeFormat.clock(locale, preference)
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("condition_time_window"),
        shape = RoundedCornerShape(16.dp),
        color = scheme.primaryContainer.copy(alpha = 0.42f)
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
                style = MaterialTheme.typography.bodySmall,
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
            Text(
                stringResource(when {
                    decision.status == ConditionStatus.UNAVAILABLE ->
                        R.string.condition_explanation_window_unavailable_note
                    window.kind == ConditionWindowKind.HOURLY_PRECEDING ->
                        R.string.condition_explanation_window_hourly_precip_note
                    window.kind == ConditionWindowKind.HOURLY_MIXED ->
                        R.string.condition_explanation_window_hourly_mixed_note
                    window.kind == ConditionWindowKind.HOURLY ->
                        R.string.condition_explanation_window_hourly_note
                    decision.origin == ConditionOrigin.DAILY_WMO_MAXIMUM ||
                        ConditionReason.DAILY_WMO_IS_MAXIMUM in decision.reasons ->
                        R.string.condition_explanation_window_daily_wmo_note
                    else -> R.string.condition_explanation_window_period_note
                }),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant
            )
        }
    }
}
