package com.meteocompare.app.ui.citydetail

import com.meteocompare.app.core.charts.canonicalChartRange
import com.meteocompare.app.core.charts.metricPlotValue
import com.meteocompare.app.core.units.WeatherUnit
import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.core.units.LocalWeatherUnits

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meteocompare.app.R
import com.meteocompare.app.domain.model.DayNormals
import com.meteocompare.app.domain.model.HourlyConfidenceBand
import com.meteocompare.app.ui.theme.confidenceColor
import com.meteocompare.app.ui.theme.precipitationMetricAccent
import com.meteocompare.app.ui.theme.temperatureMetricAccent
import com.meteocompare.app.ui.theme.windMetricAccent
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle as JavaTextStyle
import kotlin.math.ceil
import kotlin.math.floor

// ─── Constantes de layout du chart ─────────────────────────────────────────
private val ChartCanvasPadding = 8.dp
private val ChartLeftAxisPad = 40.dp
private val ChartRightAxisPad = 8.dp
private val ChartContentStart = ChartCanvasPadding + ChartLeftAxisPad
private val ChartContentEnd = ChartCanvasPadding + ChartRightAxisPad
/**
 * Hauteur du canevas de dessin. Bumpée à 300 dp (vs 260 précédemment) pour
 * donner plus d'amplitude verticale à la bande — utile pour distinguer les
 * traits pointillés "repère historique 10 ans" (max + min en T°) qui sont proches à
 * l'échelle du chart et qui pouvaient se confondre visuellement.
 */
private val ChartCanvasHeight = 300.dp

// ─── Bornes du zoom ────────────────────────────────────────────────────────
private const val MIN_VIEW_SPAN = 0.02f
private const val MAX_VIEW_SPAN = 1.0f

/**
 * Graphique de bande de convergence horaire — supporte 4 métriques (température,
 * précipitation, vent, nébulosité) et un overlay optionnel de repères historiques 10 ans.
 *
 * Interactions :
 *   - Pinch à 2 doigts : zoom horizontal (le 1 doigt reste passthrough pour
 *     laisser la LazyColumn scroller).
 *   - Double-tap : reset zoom.
 *
 * Overlay des repères historiques :
 *   - Température : 2 traits pointillés (min et max 10 ans) qui varient jour
 *     par jour — rendus comme step-function le long de l'axe X.
 *   - Précipitations : 1 trait pointillé (précipitation moyenne journalière).
 *   - Vent : 1 trait pointillé (vent moyen journalier).
 *   Les repères historiques manquantes (nullables sur [DayNormals]) sont simplement skipées.
 */
@Composable
fun HourlyConfidenceChart(
    bands: List<HourlyConfidenceBand>,
    timezone: String?,
    modifier: Modifier = Modifier,
    metric: ConfidenceMetric = ConfidenceMetric.TEMPERATURE,
    normals: Map<Int, DayNormals>? = null,
    units: WeatherUnits = LocalWeatherUnits.current
) {
    // Filtering and sorting can touch 168+ hourly points. Zoom and drag
    // recompositions must only redraw, not rebuild the series each frame.
    val displayBands = remember(bands, metric) {
        bands.filter { band ->
            metricPlotValue(band.minValue) != null && metricPlotValue(band.maxValue) != null &&
                metricPlotValue(band.meanValue) != null && band.maxValue >= band.minValue
        }.sortedBy { it.timestamp }
    }

    if (displayBands.size < 2) {
        Box(modifier = modifier.height(ChartCanvasHeight), contentAlignment = Alignment.Center) {
            Text(
                stringResource(R.string.chart_not_enough_data),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    val zone = remember(timezone) { resolveCityZone(timezone) }
    val onSurface = MaterialTheme.colorScheme.onSurfaceVariant
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val meanLineColor = metric.accentColor()
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = onSurface, fontSize = 10.sp)

    val confidenceHighColor = confidenceColor(80)
    val confidenceMediumColor = confidenceColor(50)
    val confidenceLowColor = confidenceColor(0)
    val isDarkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val bandFillAlpha = if (isDarkTheme) 0.40f else 0.28f
    val timelineStripAlpha = if (isDarkTheme) 0.85f else 0.7f

    // Palette dédiée aux traits pointillés "repère historique 10 ans" — sémantique
    // par métrique. Le vent reprend exactement l'accent de l'onglet Vent. Les
    // couleurs sont sélectionnées par [normalsPalette] pour rester lisibles
    // sur les deux thèmes (variantes brighter en dark mode).
    val normalsPalette = normalsPalette(isDarkTheme)

    // Bornes calculées
    val firstTs = displayBands.first().timestamp
    val lastTs = displayBands.last().timestamp
    val totalSeconds = Duration.between(firstTs, lastTs).seconds.coerceAtLeast(1L)

    // ─── Bornes Y — intègrent les repères historiques quand présentes ────────────────
    // Mémorisées avec `remember(displayBands, metric, normals, zone)` : le calcul
    // itère toutes les bandes (~168 items) + tous les jours-de-l'année
    // couverts, chaque recomposition (theme swap, zoom, resize) refaisait
    // ~500 additions inutilement. La clé de dépendance capture précisément
    // les inputs qui changent la valeur, rien de plus.
    val (yMin, yMax) = remember(displayBands, metric, normals, zone) {
        if (metric == ConfidenceMetric.CLOUD) return@remember 0.0 to 100.0
        // Pour la précipitation, le min est toujours 0 — on force la borne
        // basse à 0 pour que la bande touche le sol (visuellement plus
        // naturel : pas de pluie = ligne à 0). Idem pour le vent (jamais
        // négatif).
        val forceZeroMin = metric == ConfidenceMetric.PRECIPITATION ||
            metric == ConfidenceMetric.WIND

        val allValues = ArrayList<Double>(displayBands.size * 2 + 16)
        displayBands.forEach {
            allValues += it.meanValue
            allValues += it.minValue
            allValues += it.maxValue
        }
        // Sinon un jour très pluvieux/venteux dans les repères historiques sortirait de
        // la fenêtre visible ; on étend les bornes pour garder les traits
        // pointillés à l'écran.
        if (normals != null) {
            val datesInRange = displayBands
                .map { it.timestamp.atZone(zone).toLocalDate() }
                .distinct()
            datesInRange.forEach { date ->
                normals[DayNormals.key(date.monthValue, date.dayOfMonth)]?.let { n ->
                    // Les repères ERA5 disponibles sont journaliers. Seules
                    // les températures Tmax/Tmin sont comparables sans ambiguïté
                    // au graphe horaire (même unité physique). Un cumul pluie
                    // journalier ou un max de vent journalier ne doit jamais être
                    // superposé à des valeurs horaires.
                    if (metric == ConfidenceMetric.TEMPERATURE) {
                        allValues += n.tempMinNormal
                        allValues += n.tempMaxNormal
                    }
                }
            }
        }
        val bounds = canonicalChartRange(allValues, minimumSpan = 2.0,
            minimumPadding = 1.0, paddingFraction = 0.0,
            zeroFloor = forceZeroMin, includeZero = forceZeroMin)
        floor(bounds.min) to ceil(bounds.max)
    }

    // ─── État de zoom ──────────────────────────────────────────────────────
    var viewStart by rememberSaveable { mutableFloatStateOf(0f) }
    var viewEnd by rememberSaveable { mutableFloatStateOf(1f) }
    val isZoomed = (viewEnd - viewStart) < 0.999f

    // Description sémantique
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    // This full spoken summary is independent of the zoom viewport. Cache it
    // until data, locale, units or metric change; zoom updates just the prefix.
    val a11yBase = remember(resources, locale, displayBands, units, metric) {
        com.meteocompare.app.ui.accessibility.A11yFormatter
            .hourlyChartDescription(resources, displayBands, units = units, metricUnit = when (metric) {
                ConfidenceMetric.TEMPERATURE -> WeatherUnit.TEMPERATURE
                ConfidenceMetric.PRECIPITATION -> WeatherUnit.PRECIPITATION
                ConfidenceMetric.WIND -> WeatherUnit.WIND_SPEED
                ConfidenceMetric.CLOUD -> WeatherUnit.PERCENT
            })
    }
    val a11yZoomedPrefix = stringResource(R.string.chart_zoom_a11y_zoomed)
    val a11yDescription = if (isZoomed) "$a11yZoomedPrefix. $a11yBase" else a11yBase

    Column(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                contentDescription = a11yDescription
            }
            .padding(bottom = 12.dp)
    ) {
        // Header explicatif
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
        ) {
            Text(
                text = stringResource(
                    if (metric == ConfidenceMetric.PRECIPITATION) {
                        R.string.chart_confidence_band_precip_desc
                    } else {
                        R.string.chart_confidence_band_desc
                    }
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!isZoomed) {
                Text(
                    text = stringResource(R.string.chart_zoom_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                )
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(ChartCanvasHeight)
                .padding(ChartCanvasPadding)
                .pointerInput(displayBands, totalSeconds) {
                    val leftPadPx = ChartLeftAxisPad.toPx()
                    val rightPadPx = ChartRightAxisPad.toPx()
                    val chartLeftPx = leftPadPx
                    val chartWPx = (size.width - leftPadPx - rightPadPx)
                        .coerceAtLeast(1f)

                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break
                            if (pressed.size < 2) continue

                            val curCentroid = pressed
                                .fold(Offset.Zero) { acc, c -> acc + c.position } /
                                pressed.size.toFloat()
                            val prevCentroid = pressed
                                .fold(Offset.Zero) { acc, c -> acc + c.previousPosition } /
                                pressed.size.toFloat()
                            val pan = curCentroid - prevCentroid

                            val curSpread = pressed
                                .map { (it.position - curCentroid).getDistance() }
                                .average().toFloat().coerceAtLeast(1f)
                            val prevSpread = pressed
                                .map { (it.previousPosition - prevCentroid).getDistance() }
                                .average().toFloat().coerceAtLeast(1f)
                            val zoomFactor = curSpread / prevSpread

                            val curSpan = viewEnd - viewStart
                            val newSpan = (curSpan / zoomFactor)
                                .coerceIn(MIN_VIEW_SPAN, MAX_VIEW_SPAN)

                            val centroidXInChart = curCentroid.x - chartLeftPx
                            val centroidFracInView = (centroidXInChart / chartWPx)
                                .coerceIn(0f, 1f)
                            val worldCentroid = viewStart + centroidFracInView * curSpan
                            var newStart = worldCentroid - centroidFracInView * newSpan

                            val panFrac = -pan.x / chartWPx * newSpan
                            newStart += panFrac

                            newStart = newStart.coerceIn(0f, 1f - newSpan)

                            viewStart = newStart
                            viewEnd = newStart + newSpan

                            pressed.forEach { it.consume() }
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            viewStart = 0f
                            viewEnd = 1f
                        }
                    )
                }
        ) {
            val leftPad = ChartLeftAxisPad.toPx()
            val rightPad = ChartRightAxisPad.toPx()
            val topPad = 8.dp.toPx()
            val bottomPad = 28.dp.toPx()
            val chartLeft = leftPad
            val chartTop = topPad
            val chartRight = size.width - rightPad
            val chartBottom = size.height - bottomPad
            val chartW = chartRight - chartLeft
            val chartH = chartBottom - chartTop

            val visibleStartSec = viewStart * totalSeconds
            val visibleEndSec = viewEnd * totalSeconds
            val visibleSpanSec = (visibleEndSec - visibleStartSec).coerceAtLeast(1f)

            fun xFor(ts: Instant): Float {
                val tsSec = Duration.between(firstTs, ts).seconds.toFloat()
                val fracInView = (tsSec - visibleStartSec) / visibleSpanSec
                return chartLeft + fracInView * chartW
            }

            fun yFor(value: Double): Float {
                return chartBottom - ((value - yMin) / (yMax - yMin)).toFloat() * chartH
            }

            // ─── Grille Y + labels valeurs ────────────────────────────────
            val yTicks = 4
            for (i in 0..yTicks) {
                val y = chartBottom - (i.toFloat() / yTicks) * chartH
                drawLine(
                    color = gridColor,
                    start = Offset(chartLeft, y),
                    end = Offset(chartRight, y),
                    strokeWidth = 1f
                )
                val axisValue = yMin + (yMax - yMin) * i / yTicks
                // Format spécifique par métrique — précip en 1 décimale sous 1 mm,
                // vent et température en entier (précision non signifiante en dessous).
                val unit = when (metric) {
                    ConfidenceMetric.TEMPERATURE -> WeatherUnit.TEMPERATURE_COMPACT
                    ConfidenceMetric.PRECIPITATION -> WeatherUnit.PRECIPITATION
                    ConfidenceMetric.WIND -> WeatherUnit.WIND_SPEED
                    ConfidenceMetric.CLOUD -> WeatherUnit.PERCENT
                }
                val label = units.axisValue(axisValue, unit, (yMax - yMin) / yTicks) + units.suffix(unit)
                val measured = textMeasurer.measure(label, labelStyle)
                drawText(
                    textLayoutResult = measured,
                    topLeft = Offset(
                        x = chartLeft - measured.size.width - 4.dp.toPx(),
                        y = y - measured.size.height / 2f
                    )
                )
            }

            // ─── Repères verticaux + labels aux changements de jour ──────
            var currentDate: LocalDate? = null
            displayBands.forEach { band ->
                val localDate = band.timestamp.atZone(zone).toLocalDate()
                if (localDate != currentDate) {
                    val x = xFor(band.timestamp)
                    if (currentDate != null && x in chartLeft..chartRight) {
                        drawLine(
                            color = gridColor.copy(alpha = 0.6f),
                            start = Offset(x, chartTop),
                            end = Offset(x, chartBottom),
                            strokeWidth = 1f
                        )
                    }
                    val label = localDate.dayOfWeek
                        .getDisplayName(JavaTextStyle.SHORT, locale)
                        .replace(".", "")
                    val measured = textMeasurer.measure(label, labelStyle)
                    val labelX = x + 4.dp.toPx()
                    if (labelX in chartLeft..(chartRight - measured.size.width)) {
                        drawText(
                            textLayoutResult = measured,
                            topLeft = Offset(
                                x = labelX,
                                y = chartBottom + 6.dp.toPx()
                            )
                        )
                    }
                    currentDate = localDate
                }
            }

            // ─── Bande SEGMENTÉE colorée par convergence locale ────────────
            displayBands.zipWithNext().forEach { (a, b) ->
                if (metric == ConfidenceMetric.CLOUD && Duration.between(a.timestamp, b.timestamp).seconds != 3600L) return@forEach
                val xa = xFor(a.timestamp)
                val xb = xFor(b.timestamp)
                val maxYa = yFor(a.maxValue)
                val maxYb = yFor(b.maxValue)
                val minYa = yFor(a.minValue)
                val minYb = yFor(b.minValue)

                val avgPercent = (a.percent + b.percent) / 2
                val segmentColor = when {
                    avgPercent >= 80 -> confidenceHighColor
                    avgPercent >= 50 -> confidenceMediumColor
                    else -> confidenceLowColor
                }.copy(alpha = bandFillAlpha)

                val segmentPath = Path().apply {
                    moveTo(xa, maxYa)
                    lineTo(xb, maxYb)
                    lineTo(xb, minYb)
                    lineTo(xa, minYa)
                    close()
                }
                drawPath(path = segmentPath, color = segmentColor)
            }

            // ─── Traits pointillés "repère historique 10 ans" ──────────────────────
            // Rendus AVANT la ligne moyenne pour que celle-ci reste au-dessus
            // (l'œil identifie mean = "notre estimation la plus probable" ;
            // les repères historiques sont un contexte historique).
            if (normals != null && metric == ConfidenceMetric.TEMPERATURE) {
                drawNormalsOverlay(
                    bands = displayBands,
                    metric = metric,
                    normals = normals,
                    zone = zone,
                    xFor = ::xFor,
                    yFor = ::yFor,
                    chartLeft = chartLeft,
                    chartRight = chartRight,
                    palette = normalsPalette
                )
            }

            // ─── Ligne centrale du moteur sélectionné ──────────────────────────────────
            val meanPath = Path().apply {
                displayBands.forEachIndexed { i, b ->
                    val x = xFor(b.timestamp)
                    val y = yFor(b.meanValue)
                    if (i == 0 || (metric == ConfidenceMetric.CLOUD &&
                            Duration.between(displayBands[i - 1].timestamp, b.timestamp).seconds != 3600L)) {
                        moveTo(x, y)
                    } else lineTo(x, y)
                }
            }
            drawPath(
                path = meanPath,
                color = meanLineColor,
                style = Stroke(width = 2.dp.toPx())
            )
            // A valid isolated cloud reading must remain visible without bridging a gap.
            if (metric == ConfidenceMetric.CLOUD) {
                displayBands.forEachIndexed { index, band ->
                    val previous = displayBands.getOrNull(index - 1)
                    val next = displayBands.getOrNull(index + 1)
                    if ((previous == null || Duration.between(previous.timestamp, band.timestamp).seconds != 3600L) &&
                        (next == null || Duration.between(band.timestamp, next.timestamp).seconds != 3600L)) {
                        val x = xFor(band.timestamp)
                        drawLine(meanLineColor.copy(alpha = bandFillAlpha),
                            Offset(x, yFor(band.minValue)), Offset(x, yFor(band.maxValue)), 2.dp.toPx())
                        drawCircle(meanLineColor, 2.dp.toPx(), Offset(x, yFor(band.meanValue)))
                    }
                }
            }
        }

        // Légende compacte des normales — n'apparaît que si le graphe
        // trace effectivement quelque chose (pour ne pas mentir à
        // l'utilisateur en promettant une donnée absente du cache).
        val hasNormals = normals != null && hasNormalsForMetric(displayBands, metric, normals, zone)
        if (hasNormals) {
            NormalsLegend(metric = metric, palette = normalsPalette)
        }

        ConfidenceTimeline(bands = displayBands, stripAlpha = timelineStripAlpha)
    }
}

/**
 * Overlay des repères historiques 10 ans en step-function le long de l'axe X.
 *
 * Les repères historiques sont journalières mais l'axe est horaire → chaque jour rendu
 * comme un segment horizontal (constant sur les 24 h) qui saute à la valeur
 * suivante à minuit local. C'est visuellement plus honnête qu'une
 * interpolation linéaire entre jours, qui ferait croire à une variation
 * intra-journalière alors que c'est purement du day-of-year.
 *
 * ─── Codage couleur sémantique ─────────────────────────────────────────
 *  - TEMPERATURE : ROUGE pour la max journalière (référence "chaud"), BLEU
 *    pour la min journalière (référence "froid"). Convention grand public
 *    ("bleu = froid, rouge = chaud") — pas besoin de légende pour deviner.
 *  - PRECIPITATION : bleu météo plus franc, identique à l’onglet Pluie.
 *  - WIND : même accent tertiaire que l’onglet Vent, afin que le trait de
 *    vent moyen et le contrôle utilisent exactement le même langage visuel.
 *
 * Les couleurs sont piochées dans [NormalsPalette], calibrée pour rester
 * lisible en dark ET light theme (variantes brighter en dark). Les dashes
 * varient aussi (long pour max, court pour min en T°) — redondance
 * visuelle bienvenue pour daltoniens rouge-vert.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawNormalsOverlay(
    bands: List<HourlyConfidenceBand>,
    metric: ConfidenceMetric,
    normals: Map<Int, DayNormals>,
    zone: ZoneId,
    xFor: (Instant) -> Float,
    yFor: (Double) -> Float,
    chartLeft: Float,
    chartRight: Float,
    palette: NormalsPalette
) {
    val strokeWidth = 1.5.dp.toPx()
    val dashLong = PathEffect.dashPathEffect(
        floatArrayOf(8.dp.toPx(), 4.dp.toPx()), 0f
    )
    val dashShort = PathEffect.dashPathEffect(
        floatArrayOf(4.dp.toPx(), 4.dp.toPx()), 0f
    )

    // Découpe la série en runs de même date. `bands` est déjà trié par
    // timestamp, on peut donc balayer linéairement.
    var runStart = 0
    for (i in bands.indices) {
        val date = bands[i].timestamp.atZone(zone).toLocalDate()
        val nextDate = bands.getOrNull(i + 1)?.timestamp?.atZone(zone)?.toLocalDate()
        val endOfRun = (nextDate == null || nextDate != date)
        if (endOfRun) {
            val startX = xFor(bands[runStart].timestamp).coerceAtLeast(chartLeft)
            val endX = xFor(bands[i].timestamp).coerceAtMost(chartRight)
            if (endX > startX) {
                val normal = normals[DayNormals.key(date.monthValue, date.dayOfMonth)]
                if (normal != null && metricPlotValue(normal.tempMaxNormal) != null &&
                    metricPlotValue(normal.tempMinNormal) != null) {
                    if (metric == ConfidenceMetric.TEMPERATURE) {
                        val yMax = yFor(normal.tempMaxNormal)
                        drawLine(
                            color = palette.tempMax,
                            start = Offset(startX, yMax),
                            end = Offset(endX, yMax),
                            strokeWidth = strokeWidth,
                            pathEffect = dashLong
                        )
                        val yMin = yFor(normal.tempMinNormal)
                        drawLine(
                            color = palette.tempMin,
                            start = Offset(startX, yMin),
                            end = Offset(endX, yMin),
                            strokeWidth = strokeWidth,
                            pathEffect = dashShort
                        )
                    }
                }
            }
            runStart = i + 1
        }
    }
}

/**
 * Vérifie qu'au moins un jour du chart a une valeur de normale exploitable
 * pour la métrique demandée. Sert à ne pas afficher la légende quand aucune
 * ligne pointillée n'est en fait rendue (cas cache pré-feature).
 */
private fun hasNormalsForMetric(
    bands: List<HourlyConfidenceBand>,
    metric: ConfidenceMetric,
    normals: Map<Int, DayNormals>,
    zone: ZoneId
): Boolean {
    val dates = bands.map { it.timestamp.atZone(zone).toLocalDate() }.distinct()
    return dates.any { date ->
        val n = normals[DayNormals.key(date.monthValue, date.dayOfMonth)] ?: return@any false
        metric == ConfidenceMetric.TEMPERATURE
    }
}

/**
 * Légende compacte des repères historiques 10 ans — un pastille + label par trait rendu.
 * On la rend seulement quand des normales sont effectivement affichées
 * (voir [hasNormalsForMetric]).
 */
/**
 * Palette de couleurs des traits pointillés "repère historique 10 ans" du chart.
 *
 * Assignation sémantique par métrique — voir le docblock de
 * [drawNormalsOverlay] pour la justification :
 *   - `tempMax` = rouge (chaud)
 *   - `tempMin` = bleu (froid)
 *   - `precip`  = bleu (eau)
 *   - `wind`    = accent tertiaire partagé avec l’onglet Vent
 *
 * Fabriquée par [normalsPalette] qui prend en compte le thème (dark/light)
 * pour garder un contraste suffisant sur les deux fonds.
 */
private data class NormalsPalette(
    val tempMax: Color,
    val tempMin: Color,
    val precip: Color,
    val wind: Color
)

/**
 * Palette calibrée par thème.
 *
 *   - Light : teintes 600-800 des palettes Material — assez saturées pour
 *     ressortir sur un fond clair (surface Material light).
 *   - Dark : teintes 300-400 — versions plus claires pour garder le
 *     contraste sur fond sombre. Sinon un rouge 700 sur du gris #121212
 *     deviendrait indistinguable.
 *
 * La pluie utilise volontairement un bleu plus franc que le bleu froid de la
 * température. Les deux restent immédiatement identifiables comme des repères
 * météo, sans se confondre lorsqu'ils apparaissent dans des écrans voisins.
 */
@Composable
private fun normalsPalette(isDarkTheme: Boolean): NormalsPalette {
    val temperatureAccent = temperatureMetricAccent()
    val precipitationAccent = precipitationMetricAccent()
    val windAccent = windMetricAccent()
    val coldAccent = if (isDarkTheme) Color(0xFF64B5F6) else Color(0xFF1976D2)

    return remember(
        isDarkTheme,
        temperatureAccent,
        precipitationAccent,
        windAccent
    ) {
        NormalsPalette(
            tempMax = temperatureAccent,
            tempMin = coldAccent,
            precip = precipitationAccent,
            wind = windAccent
        )
    }
}

/**
 * Légende compacte des repères historiques 10 ans — un tiret coloré + label par trait
 * effectivement rendu :
 *   - TEMPERATURE : deux lignes (max rouge + min bleu)
 *   - PRECIPITATION / WIND : une seule ligne
 *
 * Rendue uniquement quand des normales sont effectivement affichées (voir
 * [hasNormalsForMetric]) — évite de mentir à l'utilisateur en promettant
 * une donnée absente du cache pré-feature.
 */
@Composable
private fun NormalsLegend(
    metric: ConfidenceMetric,
    palette: NormalsPalette
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        when (metric) {
            ConfidenceMetric.TEMPERATURE -> {
                NormalsLegendRow(
                    color = palette.tempMax,
                    label = stringResource(R.string.chart_normals_legend_temp_max)
                )
                NormalsLegendRow(
                    color = palette.tempMin,
                    label = stringResource(R.string.chart_normals_legend_temp_min)
                )
            }
            ConfidenceMetric.PRECIPITATION -> {
                NormalsLegendRow(
                    color = palette.precip,
                    label = stringResource(R.string.chart_normals_legend_precip)
                )
            }
            ConfidenceMetric.WIND -> {
                NormalsLegendRow(
                    color = palette.wind,
                    label = stringResource(R.string.chart_normals_legend_wind)
                )
            }
            ConfidenceMetric.CLOUD -> Unit
        }
    }
}

/** Une ligne de la légende : petit tiret pointillé de couleur + label. */
@Composable
private fun NormalsLegendRow(color: Color, label: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(
            modifier = Modifier
                .padding(end = 8.dp)
                .width(18.dp)
                .height(2.dp)
        ) {
            drawLine(
                color = color,
                start = Offset(0f, size.height / 2),
                end = Offset(size.width, size.height / 2),
                strokeWidth = 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(
                    floatArrayOf(4.dp.toPx(), 3.dp.toPx()), 0f
                )
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Petite barre sous le graphique qui résume l'évolution de la convergence.
 *
 * On échantillonne 24 points (un par heure de la journée en moyenne pour 7j)
 * et on les colore selon le niveau de convergence.
 */
@Composable
private fun ConfidenceTimeline(bands: List<HourlyConfidenceBand>, stripAlpha: Float) {
    val timeline = remember(bands) {
        if (bands.size <= 24) bands
        else {
            val step = bands.size / 24
            bands.filterIndexed { idx, _ -> idx % step == 0 }.take(24)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = ChartContentStart,
                end = ChartContentEnd,
                top = 4.dp,
                bottom = 4.dp
            ),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        timeline.forEach { band ->
            val color = confidenceColor(band.percent)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(6.dp)
                    .background(color.copy(alpha = stripAlpha))
            )
        }
    }

    val firstPercent = bands.first().percent
    val lastBand = bands.last()
    val lastPercent = lastBand.percent
    val daysAhead = Duration.between(bands.first().timestamp, lastBand.timestamp).toDays()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.chart_confidence_now, firstPercent),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = stringResource(R.string.chart_confidence_ahead, daysAhead, lastPercent),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = confidenceColor(lastPercent)
        )
    }
}
