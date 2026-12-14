package com.meteocompare.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.meteocompare.app.core.units.LocalWeatherUnits
import com.meteocompare.app.core.units.WeatherUnit
import com.meteocompare.app.ui.theme.confidenceColor

/** Same score and colour scale on Home, today's summary and the explanation page.
 * Missing data is distinct from a real zero score. Compact mode fits summary rows. */
@Composable
internal fun ConvergenceRing(
    percent: Int?,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val score = percent?.coerceIn(0, 100)
    val track = MaterialTheme.colorScheme.surfaceVariant
    val tone = score?.let { confidenceColor(it) } ?: track
    val diameter = if (compact) 64.dp else 92.dp
    val strokeWidth = if (compact) 5.dp else 8.dp
    Box(modifier.size(diameter).testTag("convergence_ring"), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(if (compact) 4.dp else 7.dp)) {
            val stroke = Stroke(strokeWidth.toPx(), cap = StrokeCap.Round)
            drawArc(track, -90f, 360f, false, style = stroke)
            if (score != null && score > 0) {
                drawArc(tone, -90f, score * 3.6f, false, style = stroke)
            }
        }
        Text(
            text = LocalWeatherUnits.current.format(score?.toDouble(), WeatherUnit.PERCENT),
            style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}
