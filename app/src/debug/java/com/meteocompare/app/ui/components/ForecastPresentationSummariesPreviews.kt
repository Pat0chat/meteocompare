package com.meteocompare.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.meteocompare.app.domain.model.PrecipitationConfidence
import com.meteocompare.app.domain.model.PrecipitationConsensusMeta
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.util.ConditionAgreementDetails
import com.meteocompare.app.domain.util.ConditionDecision
import com.meteocompare.app.domain.util.ConditionOrigin
import com.meteocompare.app.domain.util.ConditionStatus
import com.meteocompare.app.domain.util.PrecipitationEvidence
import com.meteocompare.app.ui.preview.MeteoComponentPreview
import com.meteocompare.app.ui.preview.MeteoPreviewSurface
import com.meteocompare.app.ui.preview.PreviewFixtures

@MeteoComponentPreview
@Composable
private fun ForecastScenarioSummaryPreview() {
    val wet = ConditionDecision(
        condition = WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN,
        status = ConditionStatus.ESTIMATED,
        origin = ConditionOrigin.MODEL_CONSENSUS,
        coverage = 1.0,
        precipitationEvidence = PrecipitationEvidence.WET,
        agreementDetails = ConditionAgreementDetails(
            occurrenceAgreement = 1.0,
            skyAgreement = 1.0,
            phaseAgreement = 0.375,
            nativeSupport = null,
            uncertainShare = 0.0,
            traceShare = 0.0,
            measurableShare = 1.0,
            amountCoverage = 1.0,
            wetShare = 1.0,
            dryShare = 0.0,
            skyCoverage = 1.0,
            occurrenceCorroborated = true,
            parentConditionAgreement = 0.75
        )
    )
    val dry = wet.copy(
        condition = WeatherCondition.CLEAR,
        precipitationEvidence = PrecipitationEvidence.DRY,
        skyCondition = WeatherCondition.CLEAR,
        agreementDetails = wet.agreementDetails?.copy(
            phaseAgreement = null,
            measurableShare = 0.0,
            wetShare = 0.0,
            dryShare = 1.0,
            zeroShare = 1.0,
            parentConditionAgreement = 1.0
        )
    )
    MeteoPreviewSurface {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Wet scenario")
            ForecastScenarioSummary(wet)
            Text("Dry scenario")
            ForecastScenarioSummary(dry)
            Text("Partial coverage")
            ForecastScenarioSummary(wet.copy(status = ConditionStatus.INCOMPLETE, coverage = 0.5))
            Text("No corroborated scenario (no summary)")
            ForecastScenarioSummary(null)
        }
    }
}

@MeteoComponentPreview
@Composable
private fun ForecastDivergenceSummaryPreview() {
    val base = PreviewFixtures.dayConfidence()
    val divergent = base.copy(
        precipitation = PrecipitationConfidence.Rain(
            percent = 100,
            modelCount = 6,
            minMm = 2.5,
            maxMm = 80.8,
            meanMm = 20.5,
            meta = PrecipitationConsensusMeta(
                convergencePercent = 100,
                amountConvergencePercent = 0,
                familyCount = 4
            )
        ),
        windGustMax = base.windGustMax?.copy(percent = 22, convergencePercent = 22),
        dailyWetTypeConvergencePercent = 38
    )
    val single = divergent.copy(
        windGustMax = base.windGustMax,
        dailyWetTypeConvergencePercent = null
    )
    MeteoPreviewSurface {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Multiple divergences — compact")
            ForecastDivergenceSummary(divergent, compact = true)
            Text("Multiple divergences — expanded")
            ForecastDivergenceSummary(divergent)
            Text("Single divergence — compact")
            ForecastDivergenceSummary(single, compact = true)
            Text("No strong divergence (no summary)")
            ForecastDivergenceSummary(base)
        }
    }
}
