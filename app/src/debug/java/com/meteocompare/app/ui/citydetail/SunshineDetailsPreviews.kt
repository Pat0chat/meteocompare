package com.meteocompare.app.ui.citydetail

import androidx.compose.runtime.Composable
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.usecase.ForecastConsensus
import com.meteocompare.app.domain.usecase.SunshineCloudContext
import com.meteocompare.app.domain.usecase.SunshineEstimate
import com.meteocompare.app.domain.usecase.SunshineSource
import com.meteocompare.app.ui.preview.MeteoPreviewSurface
import com.meteocompare.app.ui.preview.MeteoScreenPreview

/** Actual dialog with deterministic fixture data, available only in debug. */
@MeteoScreenPreview
@Composable
private fun SunshineDetailsPreview() {
    MeteoPreviewSurface {
        SunshineDetailsDialog(
            estimate = SunshineEstimate(
                hours = 0.7,
                sources = setOf(SunshineSource.MODEL_DURATION, SunshineSource.CLOUD_LAYERS),
                lowerHours = 0.25,
                upperHours = 0.95,
                familyCoverage = 0.8,
                familyMinHours = 0.25,
                familyMaxHours = 0.95,
                dispersionFamilyCount = 2,
                familyHours = mapOf(
                    ForecastConsensus.Group.MF_ARPEGE to 0.25,
                    ForecastConsensus.Group.UKMO_GLOBAL to 0.95
                ),
                modelCloudContext = mapOf(
                    WeatherModel.ARPEGE_WORLD to SunshineCloudContext(85, 10, 35, 75)
                )
            ),
            hourly = true,
            cloudPercent = 85,
            sky = WeatherCondition.OVERCAST,
            onDismiss = {}
        )
    }
}
