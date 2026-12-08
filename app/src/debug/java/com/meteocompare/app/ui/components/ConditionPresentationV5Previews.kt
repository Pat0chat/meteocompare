package com.meteocompare.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.util.ConditionDecision
import com.meteocompare.app.domain.util.ConditionAgreementDetails
import com.meteocompare.app.domain.util.PrecipitationEvidence
import com.meteocompare.app.domain.util.ConditionOrigin
import com.meteocompare.app.domain.util.ConditionReason
import com.meteocompare.app.domain.util.ConditionStatus
import com.meteocompare.app.domain.util.ConditionTimeWindow
import com.meteocompare.app.domain.util.ConditionWindowKind
import com.meteocompare.app.domain.util.SkySelectionReason
import java.time.Instant
import java.time.ZoneId
import com.meteocompare.app.ui.preview.MeteoComponentPreview
import com.meteocompare.app.ui.preview.MeteoPreviewSurface

@MeteoComponentPreview
@Composable
private fun ConditionStatusRowV5Preview() {
    MeteoPreviewSurface {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            ConditionStatusIcon(
                WeatherCondition.CLEAR,
                ConditionDecision(WeatherCondition.CLEAR, ConditionStatus.RELIABLE, ConditionOrigin.HOURLY_WMO, 1.0),
                size = 40.dp
            )
            ConditionStatusIcon(
                WeatherCondition.RAIN,
                ConditionDecision(WeatherCondition.RAIN, ConditionStatus.ESTIMATED, ConditionOrigin.SAME_MODEL_VARIABLES, 1.0),
                size = 40.dp
            )
            ConditionStatusIcon(
                null,
                ConditionDecision(null, ConditionStatus.AMBIGUOUS, ConditionOrigin.MODEL_CONSENSUS,
                    alternatives = listOf(WeatherCondition.RAIN, WeatherCondition.CLEAR)),
                size = 40.dp
            )
            ConditionStatusIcon(
                WeatherCondition.PARTLY_CLOUDY,
                ConditionDecision(WeatherCondition.PARTLY_CLOUDY, ConditionStatus.INCOMPLETE,
                    ConditionOrigin.HOURLY_DOMINANT, .75),
                size = 40.dp
            )
            ConditionStatusIcon(null, null, size = 40.dp)
        }
    }
}

@MeteoComponentPreview
@Composable
private fun ConditionExplanationV5Preview() {
    MeteoPreviewSurface {
        ConditionExplanationDialog(
            condition = WeatherCondition.PARTLY_CLOUDY,
            decision = ConditionDecision(
                WeatherCondition.PARTLY_CLOUDY,
                ConditionStatus.INCOMPLETE,
                ConditionOrigin.HOURLY_DOMINANT,
                coverage = .75,
                agreement = .65,
                reasons = setOf(ConditionReason.PARTIAL_PERIOD, ConditionReason.IRREVERSIBLE_MAJORITY),
                timeWindow = ConditionTimeWindow(
                    Instant.parse("2026-11-13T16:42:00Z"),
                    Instant.parse("2026-11-14T06:57:00Z"),
                    ZoneId.of("Europe/Paris"), ConditionWindowKind.PERIOD
                )
            ),
            isNight = false,
            onDismiss = {}
        )
    }
}

@MeteoComponentPreview
@Composable
private fun ConditionDialogLayoutV5Preview() {
    MeteoPreviewSurface {
        ConditionInfoDialog("Comprendre les prévisions", "condition_preview", onDismiss = {}) {
            Text("Source et couverture des conditions météorologiques")
        }
    }
}

private fun possibleRainPreviewDecision(probability: Double = 0.46): ConditionDecision {
    val start = Instant.parse("2026-12-08T14:00:00Z")
    return ConditionDecision(
        null, ConditionStatus.AMBIGUOUS, ConditionOrigin.MODEL_CONSENSUS, coverage = 1.0,
        alternatives = listOf(WeatherCondition.OVERCAST, WeatherCondition.RAIN),
        precipitationEvidence = PrecipitationEvidence.UNCERTAIN, skyCondition = WeatherCondition.OVERCAST,
        timeWindow = ConditionTimeWindow(start, start.plusSeconds(3600), ZoneId.of("Asia/Kuala_Lumpur"), ConditionWindowKind.HOURLY),
        precipitationProbabilityRaw = probability,
        centralPrecipitationMm = if (probability >= 0.6) 0.75 else 0.0,
        agreementDetails = ConditionAgreementDetails(null, 1.0, 1.0, null, 0.0, 0.0, 0.5, 1.0, 0.5, 0.5, 1.0, zeroShare = 0.5)
    )
}

@MeteoComponentPreview
@Composable
private fun PublicRainExplanationVisualPreview() {
    MeteoPreviewSurface {
        ConditionExplanationDialog(null, possibleRainPreviewDecision(0.70), isNight = false, onDismiss = {})
    }
}

@MeteoComponentPreview
@Composable
private fun PublicSecondaryConditionSizesPreview() {
    MeteoPreviewSurface {
        Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            for (size in listOf(24.dp, 32.dp, 48.dp, 72.dp)) {
                ConditionStatusIcon(null, possibleRainPreviewDecision(), size = size)
            }
        }
    }
}

/** Compact device and large font: exercise the bounded scrolling region and fixed footer. */
@Preview(name = "Rain explanation — compact, large text", widthDp = 320, heightDp = 640, fontScale = 1.5f, showBackground = true)
@Composable
private fun PublicRainExplanationCompactPreview() {
    MeteoPreviewSurface {
        ConditionExplanationDialog(null, possibleRainPreviewDecision(0.70), isNight = true, onDismiss = {})
    }
}

@MeteoComponentPreview
@Composable
private fun PublicSkyDeparturePreview() {
    MeteoPreviewSurface {
        val d = possibleRainPreviewDecision(0.0).copy(condition = WeatherCondition.MAINLY_CLEAR,
            status = ConditionStatus.ESTIMATED, precipitationEvidence = PrecipitationEvidence.DRY,
            skyCondition = WeatherCondition.CLEAR, centralCloudPercent = 21.9,
            alternatives = listOf(WeatherCondition.CLEAR, WeatherCondition.OVERCAST),
            agreementDetails = ConditionAgreementDetails(1.0, 0.5, null, 0.375, 0.0, 0.0, 0.0, 1.0, 0.0, 1.0, 1.0, zeroShare = 1.0),
            skyVoteShares = mapOf(WeatherCondition.CLEAR to 0.5, WeatherCondition.MAINLY_CLEAR to 0.375, WeatherCondition.OVERCAST to 0.125),
            skySelectionReason = SkySelectionReason.CLOUD_DEPARTURE)
        ConditionExplanationDialog(d.condition, d, false, {})
    }
}
