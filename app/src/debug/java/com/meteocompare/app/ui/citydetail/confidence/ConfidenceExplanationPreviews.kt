package com.meteocompare.app.ui.citydetail.confidence

import androidx.compose.runtime.Composable
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.usecase.ConfidenceCalculator
import com.meteocompare.app.domain.usecase.EqualWeighting
import com.meteocompare.app.ui.citydetail.DisplayMode
import com.meteocompare.app.ui.citydetail.buildSimplifiedTimeline
import com.meteocompare.app.ui.citydetail.buildCloudLayersTimeline
import com.meteocompare.app.core.util.resolveZoneOrUtc
import com.meteocompare.app.ui.preview.MeteoPreviewSurface
import com.meteocompare.app.ui.preview.MeteoScreenPreview
import com.meteocompare.app.ui.preview.PreviewFixtures

@MeteoScreenPreview
@Composable
private fun ConfidenceExplanationLoadedPreview() {
    val forecast = PreviewFixtures.forecast()
    val date = PreviewFixtures.today
    val start = date.atStartOfDay(resolveZoneOrUtc(forecast.city.timezone)).toInstant()
    val calculator = ConfidenceCalculator(EqualWeighting())
    val hourly = buildSimplifiedTimeline(forecast, DisplayMode.HOURLY, start, hourlyHorizonHours = 24).associateBy { it.instant }
    val cloud = calculator.hourlyCloudConfidence(forecast).associateBy { it.timestamp }
    val breakdowns = VariableKind.entries.map { kind ->
        VariableBreakdown(kind, forecast.seriesByModel.mapNotNull { (model, series) ->
            val values = when (kind) {
                VariableKind.TEMP_MAX -> series.daily.tempMax
                VariableKind.TEMP_MIN -> series.daily.tempMin
                VariableKind.PRECIPITATION -> series.daily.precipitationSum
                VariableKind.WIND_MAX -> series.daily.windSpeedMax
                VariableKind.GUST_MAX -> series.daily.windGustsMax
            }
            values.firstOrNull()?.let { ModelValue(model, it) }
        })
    }
    MeteoPreviewSurface {
        ConfidenceExplanationContent(
            state = ConfidenceExplanationUiState.Loaded(
                city = PreviewFixtures.city,
                date = PreviewFixtures.today,
                dayConfidence = calculator.dayConfidence(forecast, date),
                variableBreakdowns = breakdowns,
                contributingModels = PreviewFixtures.models,
                daily = buildSimplifiedTimeline(forecast, DisplayMode.DAILY, start, dailyHorizonDays = 1).firstOrNull(),
                hours = List(24) { index ->
                    val instant = start.plusSeconds(index * 3600L)
                    ExplanationHour(instant, hourly[instant], cloud[instant]?.percent)
                },
                wetTypes = forecast.availableModels.associateWith { WeatherCondition.RAIN },
                nativeRainProbabilities = forecast.availableModels.associateWith { 78 },
                cloudLayers = buildCloudLayersTimeline(forecast, start, 24),
                failedModels = forecast.errors.keys.toList()
            ),
            onBack = {}
        )
    }
}

@MeteoScreenPreview
@Composable
private fun ConfidenceExplanationLoadingPreview() {
    MeteoPreviewSurface {
        ConfidenceExplanationContent(
            state = ConfidenceExplanationUiState.Loading,
            onBack = {}
        )
    }
}

@MeteoScreenPreview
@Composable
private fun ConfidenceExplanationErrorPreview() {
    MeteoPreviewSurface {
        ConfidenceExplanationContent(
            state = ConfidenceExplanationUiState.Error("Les données de convergence ne sont pas disponibles."),
            onBack = {}
        )
    }
}
