package com.meteocompare.app.ui.citydetail

import androidx.compose.runtime.Composable
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.util.ConditionDecision
import com.meteocompare.app.domain.util.ConditionOrigin
import com.meteocompare.app.domain.util.ConditionStatus
import com.meteocompare.app.domain.util.SignificantPrecipitationEpisode
import java.time.Instant
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.meteocompare.app.ui.preview.MeteoComponentPreview
import com.meteocompare.app.ui.preview.MeteoPreviewSurface

/** Debug-only visual coverage of daytime / nighttime daily conditions. */
@MeteoComponentPreview
@Composable
private fun DayNightConditionIconsPreview() {
    MeteoPreviewSurface {
        DayNightConditionIcons(
            day = WeatherCondition.PARTLY_CLOUDY,
            night = WeatherCondition.CLEAR
        )
    }
}

@MeteoComponentPreview
@Composable
private fun DailySecondaryEpisodePreview() {
    val start = Instant.parse("2026-12-08T18:00:00Z")
    MeteoPreviewSurface {
        Box(Modifier.width(112.dp)) {
            DayNightConditionIcons(
                day = WeatherCondition.PARTLY_CLOUDY,
                night = WeatherCondition.CLEAR,
                fullDayDiagnostic = ConditionDecision(
                    WeatherCondition.PARTLY_CLOUDY, ConditionStatus.ESTIMATED, ConditionOrigin.MODEL_CONSENSUS,
                    coverage = 1.0, significantEpisodes = listOf(
                        SignificantPrecipitationEpisode(WeatherCondition.SNOW, start, start.plusSeconds(7200), 0.75, 3, 2.0, null)
                    )
                )
            )
        }
    }
}
