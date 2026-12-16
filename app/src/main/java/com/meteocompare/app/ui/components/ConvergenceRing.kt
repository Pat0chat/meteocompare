package com.meteocompare.app.ui.components

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.meteocompare.app.R
import com.meteocompare.app.core.units.LocalWeatherUnits
import com.meteocompare.app.core.units.WeatherUnit
import com.meteocompare.app.ui.theme.confidenceColor

internal val CompactWeatherVisualSize = 64.dp

/** Default production rendering. Only the benchmark fixture supplies an override. */
internal enum class HomeDiagnosticConvergence { NORMAL, HIDDEN, NO_ARC, FIXED_WIDTH, LEGACY_ARC }
internal val LocalHomeDiagnosticConvergence = staticCompositionLocalOf { HomeDiagnosticConvergence.NORMAL }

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
    val diameter = if (compact) CompactWeatherVisualSize else 92.dp
    val strokeWidth = if (compact) 5.dp else 8.dp
    BoxWithConstraints(modifier.size(diameter).testTag("convergence_ring"), contentAlignment = Alignment.Center) {
        when (LocalHomeDiagnosticConvergence.current) {
            HomeDiagnosticConvergence.NO_ARC -> Unit
            HomeDiagnosticConvergence.LEGACY_ARC, HomeDiagnosticConvergence.FIXED_WIDTH -> {
                // Diagnostic control only: reproduce the original hardware-backed Compose drawing.
                Canvas(Modifier.fillMaxSize().padding(if (compact) 4.dp else 7.dp)) {
                    val stroke = Stroke(strokeWidth.toPx(), cap = StrokeCap.Round)
                    drawArc(track, -90f, 360f, false, style = stroke)
                    if (score != null && score > 0) {
                        drawArc(tone, -90f, score * 3.6f, false, style = stroke)
                    }
                }
            }
            else -> {
                // Rasterize once on a software Canvas, rather than issuing arc commands to
                // the hardware renderer during every draw. Reuse until density, score or theme changes.
                val density = LocalDensity.current
                // Match the allocated physical pixels, even if a narrow parent constrains the ring.
                val sizePx = minOf(constraints.maxWidth, constraints.maxHeight).coerceAtLeast(1)
                val nominalSizePx = with(density) { diameter.toPx() }
                val scale = sizePx / nominalSizePx
                val insetPx = with(density) { (if (compact) 4.dp else 7.dp).toPx() } * scale
                val strokePx = with(density) { strokeWidth.toPx() } * scale
                val trackArgb = track.toArgb()
                val toneArgb = tone.toArgb()
                val image = remember(sizePx, insetPx, strokePx, trackArgb, toneArgb, score) {
                    renderConvergenceBitmap(sizePx, insetPx, strokePx, trackArgb, toneArgb, score)
                        .asImageBitmap()
                }
                Image(
                    bitmap = image, contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Inside,
                    filterQuality = FilterQuality.Low
                )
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

/** Render at twice the destination resolution, then reduce on the CPU with filtering.
 * The uploaded bitmap has exactly the allocated pixel dimensions; no GPU arcs or
 * upscaling are required. The percentage is still an independent Compose Text. */
internal fun renderConvergenceBitmap(
    sizePx: Int,
    insetPx: Float,
    strokePx: Float,
    trackArgb: Int,
    toneArgb: Int,
    percent: Int?
): Bitmap {
    val supersampling = 2
    val renderSize = sizePx * supersampling
    val bitmap = Bitmap.createBitmap(renderSize, renderSize, Bitmap.Config.ARGB_8888)
    try {
        val canvas = android.graphics.Canvas(bitmap)
        canvas.scale(supersampling.toFloat(), supersampling.toFloat())
        val bounds = RectF(insetPx, insetPx, sizePx - insetPx, sizePx - insetPx)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokePx
            strokeCap = Paint.Cap.ROUND
            color = trackArgb
        }
        canvas.drawOval(bounds, paint)
        val score = percent?.coerceIn(0, 100)
        if (score != null && score > 0) {
            paint.color = toneArgb
            if (score == 100) canvas.drawOval(bounds, paint)
            else canvas.drawArc(bounds, -90f, score * 3.6f, false, paint)
        }
        return Bitmap.createScaledBitmap(bitmap, sizePx, sizePx, true)
    } finally {
        // This temporary software bitmap was never published to Compose.
        bitmap.recycle()
    }
}

/** The label is laid out below the ring, without a shape clipping either element.
 * Only the detail summary supplies an action; Home retains its card navigation. */
@Composable
internal fun CompactConvergenceIndicator(
    percent: Int,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val diagnostic = LocalHomeDiagnosticConvergence.current
    if (diagnostic == HomeDiagnosticConvergence.HIDDEN) return
    val interaction = if (onClick != null) {
        val description = stringResource(R.string.a11y_open_confidence_explanation, percent)
        Modifier
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
    } else Modifier
    val label = stringResource(R.string.home_agreement_label)
    val labelStyle = MaterialTheme.typography.labelSmall.copy(textAlign = TextAlign.Center)
    val density = LocalDensity.current
    val maxWidth = 104.dp * density.fontScale.coerceIn(1f, 1.25f)
    val indicatorWidth = if (diagnostic == HomeDiagnosticConvergence.FIXED_WIDTH) {
        maxWidth
    } else {
        val measurer = rememberTextMeasurer()
        // Measure the translated label at the actual font scale, including rounding slack.
        // Cap the column so the weather reading retains space; the label may wrap if needed.
        val labelWidth = with(density) {
            measurer.measure(label, style = labelStyle, softWrap = false, maxLines = 1).size.width.toDp()
        }
        (labelWidth + 8.dp).coerceIn(CompactWeatherVisualSize, maxWidth)
    }
    Column(
        modifier = modifier.then(interaction).width(indicatorWidth),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ConvergenceRing(percent, compact = true)
        Text(
            text = label,
            style = labelStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            softWrap = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp)
                .testTag("convergence_label")
        )
    }
}
