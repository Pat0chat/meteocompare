package com.meteocompare.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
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
import com.meteocompare.app.domain.util.*
import java.text.NumberFormat
import kotlin.math.roundToInt

/** Public explanation: one headline, one plain-language message and relevant weather quantities.
 * Technical vote metrics remain in the diagnostic export, not in the popup. */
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
    val number = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 }
    val status = decision?.status ?: if (condition == null) ConditionStatus.UNAVAILABLE else null
    ConditionInfoDialog(
        title = stringResource(R.string.condition_detail_title),
        testTag = "condition_explanation_dialog",
        closeButtonTag = "condition_dialog_close",
        onDismiss = onDismiss
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            public.condition?.let { WeatherIconDecorative(it, size = 60.dp, isNight = isNight) }
            Text(stringResource(forecastConditionLabelRes(condition, decision)),
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        decision?.timeWindow?.let { timeWindow -> ConditionTimeWindowPanel(timeWindow) }
        val explanation = when {
            status == ConditionStatus.UNAVAILABLE -> R.string.condition_status_unavailable_desc
            status == ConditionStatus.INCOMPLETE -> R.string.public_partial_explanation
            public.qualifier == PublicForecastQualifier.TRACE_POSSIBLE -> R.string.public_trace_explanation
            public.qualifier == PublicForecastQualifier.PRECIPITATION_PROBABLE || public.qualifier == PublicForecastQualifier.PRECIPITATION_POSSIBLE -> R.string.public_wet_disagreement_explanation
            public.qualifier == PublicForecastQualifier.VARIABLE_WITH_PRECIPITATION -> R.string.public_variable_explanation
            condition?.isGenericPrecipitation == true -> R.string.public_type_explanation
            status == ConditionStatus.AMBIGUOUS -> R.string.public_ambiguous_explanation
            hasWetZeroCentralAmount(decision) -> R.string.public_zero_amount_explanation
            ConditionReason.SKY_INTERPOLATION in decision?.reasons.orEmpty() -> R.string.public_sky_explanation
            else -> null
        }
        explanation?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag("condition_public_explanation")) }
        if (decision != null) {
            decision.precipitationProbabilityRaw?.takeIf { it.isFinite() && it in 0.0..1.0 }?.let {
                Text(stringResource(R.string.public_precip_probability, (it * 100).roundToInt()),
                    style = MaterialTheme.typography.bodyMedium)
            }
            decision.centralPrecipitationMm?.takeIf { it.isFinite() && it >= 0.0 }?.let {
                Text(stringResource(R.string.public_precip_amount, number.format(it)), style = MaterialTheme.typography.bodyMedium)
            }
            val alternatives = if (status == ConditionStatus.AMBIGUOUS || condition?.isGenericPrecipitation == true || public.qualifier == PublicForecastQualifier.PRECIPITATION_PROBABLE || public.qualifier == PublicForecastQualifier.PRECIPITATION_POSSIBLE)
                visibleConditionAlternatives(decision).filter { it != public.condition }.take(2) else emptyList()
            if (alternatives.isNotEmpty()) {
                Text(stringResource(R.string.condition_explanation_alternatives_title), style = MaterialTheme.typography.titleSmall)
                for (alternative in alternatives) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WeatherIconDecorative(alternative, size = 28.dp, isNight = isNight)
                        Text(stringResource(weatherConditionLabelRes(alternative)), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            for (episode in decision.significantEpisodes) {
                val zone = decision.timeWindow?.zone ?: java.time.ZoneOffset.UTC
                val time = formatConditionTimeWindow(ConditionTimeWindow(episode.start, episode.endExclusive, zone), locale, clock)
                Text(stringResource(R.string.condition_episode_summary,
                    stringResource(weatherConditionLabelRes(episode.condition)), time), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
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
            if (window.kind == ConditionWindowKind.HOURLY_PRECEDING || window.kind == ConditionWindowKind.HOURLY_MIXED) {
                Text(stringResource(if (window.kind == ConditionWindowKind.HOURLY_PRECEDING)
                    R.string.condition_explanation_window_hourly_precip_note else R.string.condition_explanation_window_hourly_mixed_note),
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
    }
}
