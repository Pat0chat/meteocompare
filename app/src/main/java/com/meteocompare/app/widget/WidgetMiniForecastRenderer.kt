package com.meteocompare.app.widget

import androidx.core.graphics.createBitmap
import com.meteocompare.app.core.charts.metricPlotValue

import com.meteocompare.app.core.units.WeatherUnits

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.util.ConditionDecision
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Densité visuelle du mini-forecast selon la largeur réelle du widget. */
internal enum class MiniForecastSizeProfile {
    COMPACT_2X2,
    MEDIUM_3X2,
    EXPANDED_4X2
}

/** Résout le profil depuis la largeur exacte fournie par le launcher. */
internal fun miniForecastProfileForWidth(widthDp: Float): MiniForecastSizeProfile = when {
    widthDp < EXTRA_LARGE_MIN_WIDTH_DP -> MiniForecastSizeProfile.COMPACT_2X2
    widthDp < MEDIUM_MAX_WIDTH_DP -> MiniForecastSizeProfile.MEDIUM_3X2
    else -> MiniForecastSizeProfile.EXPANDED_4X2
}

/**
 * Calcule la hauteur réellement utile du bitmap à partir de la hauteur du widget.
 *
 * L'ancien rendu plafonnait la mini-prévision autour de 90–100 dp : sur un widget
 * redimensionné en hauteur, le conteneur grandissait mais pas son contenu. Ici on
 * retire le budget du bandeau courant, des paddings du widget et de l'espacement,
 * puis on laisse la heatmap grandir dans des bornes adaptées à la largeur.
 */
internal fun miniForecastChartHeightDp(
    widgetHeightDp: Float,
    headerHeightDp: Float,
    sectionGapDp: Float,
    profile: MiniForecastSizeProfile,
    rootVerticalPaddingDp: Float = forecastContainerVerticalPaddingDp(widgetHeightDp),
    footerHeightDp: Float = 0f
): Int {
    val widgetPadding = rootVerticalPaddingDp * 2f
    val chartContainerPadding = miniForecastContainerVerticalPaddingDp(profile) * 2f
    // Petite réserve pour absorber les arrondis dp→px de Glance/RemoteViews.
    // Elle est plus forte en 4×2+, là où le rognage a été observé.
    val hostRoundingSafety = when (profile) {
        MiniForecastSizeProfile.COMPACT_2X2 -> 2f
        MiniForecastSizeProfile.MEDIUM_3X2 -> 3f
        MiniForecastSizeProfile.EXPANDED_4X2 -> 6f
    }
    // Aucun crédit n'occupe la zone widget. Seul le raccourci facultatif
    // « Ma position » est à déduire, si présent.
    val available = widgetHeightDp -
        widgetPadding -
        footerHeightDp -
        headerHeightDp -
        sectionGapDp -
        chartContainerPadding -
        hostRoundingSafety

    val maximum = when (profile) {
        MiniForecastSizeProfile.COMPACT_2X2 -> 230f
        MiniForecastSizeProfile.MEDIUM_3X2 -> 265f
        MiniForecastSizeProfile.EXPANDED_4X2 -> 320f
    }

    // Ne jamais réimposer une hauteur minimale supérieure à l'espace réel :
    // c'était précisément ce qui pouvait faire dépasser le bitmap en haut et
    // en bas sur les grilles de launcher les plus compactes.
    return available.coerceIn(1f, maximum).roundToInt()
}

/**
 * Rendu bitmap de la mini-prévision 12 h utilisée dans les widgets Glance.
 *
 * Les douze échéances sont réparties sur deux lignes de six cellules. Chaque
 * cellule est désormais une vraie heatmap en deux zones :
 *
 *   - zone haute colorée selon la température absolue, avec la condition
 *     météo de consensus placée à côté de la valeur ;
 *   - zone basse bleue dont l'opacité combine probabilité et cumul de pluie.
 *
 * Les valeurs restent au premier plan avec une couleur de texte calculée pour
 * conserver le contraste. Le bitmap se redimensionne avec la hauteur du widget,
 * au lieu de rester une petite bande centrée dans un grand conteneur.
 */
internal object WidgetMiniForecastRenderer {

    private const val CELL_COUNT = 12
    private const val COLUMNS_PER_ROW = 6
    private const val HEAVY_HOURLY_RAIN_MM = 4.0

    fun render(
        widthPx: Int,
        heightPx: Int,
        temps: List<Double?>,
        precipProbabilities: List<Int?>,
        precipAmountsMm: List<Double?> = emptyList(),
        conditions: List<WeatherCondition?> = emptyList(),
        conditionDiagnostics: List<ConditionDecision> = emptyList(),
        nightFlags: List<Boolean?> = emptyList(),
        precipColorArgb: Int,
        textColorArgb: Int,
        timelineLabels: List<String> = emptyList(),
        profile: MiniForecastSizeProfile = MiniForecastSizeProfile.EXPANDED_4X2,
        units: WeatherUnits = WeatherUnits(),
        textScale: Float = 1f
    ): Bitmap {
        require(widthPx > 0) { "widthPx doit être > 0, reçu $widthPx" }
        require(heightPx > 0) { "heightPx doit être > 0, reçu $heightPx" }

        val metrics = gridMetricsFor(profile)
        val bitmap = createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
        val iconCache = mutableMapOf<Pair<Triple<WeatherCondition?, Boolean, Int>, ConditionDecision?>, Bitmap>()

        val outerPadding = (heightPx * 0.022f).coerceAtLeast(2f)
        val rowGap = (heightPx * 0.042f).coerceAtLeast(3f)
        val usableHeight = heightPx - outerPadding * 2f - rowGap
        val rowHeight = usableHeight / 2f
        val columnWidth = (widthPx - outerPadding * 2f) / COLUMNS_PER_ROW
        val cellGap = (columnWidth * metrics.cellGapFraction).coerceAtLeast(1f)

        val safeTextScale = textScale.coerceIn(0.85f, 1.4f)
        val baseTimeTextSize = min(
            rowHeight * metrics.timeTextFraction * safeTextScale,
            columnWidth * metrics.timeWidthLimitFraction * 1.25f
        ).coerceAtLeast(7f)
        val baseTempTextSize = min(
            rowHeight * metrics.tempTextFraction * safeTextScale,
            columnWidth * metrics.tempWidthLimitFraction * 1.25f
        ).coerceAtLeast(11f)
        val basePrecipTextSize = min(
            rowHeight * metrics.precipTextFraction * safeTextScale,
            columnWidth * metrics.precipWidthLimitFraction * 1.25f
        ).coerceAtLeast(7f)

        val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = baseTimeTextSize
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isSubpixelText = true
        }
        val tempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = baseTempTextSize
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isSubpixelText = true
        }
        val precipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = basePrecipTextSize
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isSubpixelText = true
        }
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(textColorArgb, 0x24)
            strokeWidth = (heightPx * 0.006f).coerceAtLeast(1f)
        }

        // Séparation discrète entre les deux tranches de six heures.
        val dividerY = outerPadding + rowHeight + rowGap / 2f
        canvas.drawLine(outerPadding, dividerY, widthPx - outerPadding, dividerY, dividerPaint)

        val rect = RectF()
        for (index in 0 until CELL_COUNT) {
            val row = index / COLUMNS_PER_ROW
            val column = index % COLUMNS_PER_ROW
            val isUpcomingHour = index == 0
            val rowTop = outerPadding + row * (rowHeight + rowGap)
            val baseLeft = outerPadding + column * columnWidth + cellGap / 2f
            val baseRight = outerPadding + (column + 1) * columnWidth - cellGap / 2f
            val baseBottom = rowTop + rowHeight

            val horizontalExpansion = if (isUpcomingHour) {
                min(
                    columnWidth * metrics.highlightWidthFraction,
                    min(cellGap * 0.46f, outerPadding * 0.55f)
                )
            } else {
                0f
            }
            val verticalExpansion = if (isUpcomingHour) {
                min(
                    rowHeight * metrics.highlightHeightFraction,
                    min(outerPadding * 0.55f, rowGap * 0.32f)
                )
            } else {
                0f
            }

            val left = baseLeft - horizontalExpansion
            val right = baseRight + horizontalExpansion
            val top = rowTop - verticalExpansion
            val bottom = baseBottom + verticalExpansion
            val cellHeight = bottom - top
            val centerX = (left + right) / 2f

            if (isUpcomingHour) {
                timePaint.textSize = baseTimeTextSize * metrics.highlightContentScale
                tempPaint.textSize = baseTempTextSize * metrics.highlightContentScale
                precipPaint.textSize = basePrecipTextSize * metrics.highlightContentScale
            } else {
                timePaint.textSize = baseTimeTextSize
                tempPaint.textSize = baseTempTextSize
                precipPaint.textSize = basePrecipTextSize
            }

            // A lightweight tonal band, not a card inside the widget surface.
            val tempTop = top + cellHeight * 0.045f
            val tempBottom = top + cellHeight * 0.645f
            val temp = metricPlotValue(temps.getOrNull(index))
            val tempColor = temp?.let(::temperatureHeatmapArgb)
                ?: withAlpha(textColorArgb, 0x18)
            rect.set(left, tempTop, right, tempBottom)
            shapePaint.color = withAlpha(tempColor, if (isUpcomingHour) 0x24 else 0x14)
            canvas.drawRect(rect, shapePaint)
            // Slim thermal indicator preserves the original color scale.
            shapePaint.color = withAlpha(tempColor, 0xD8)
            rect.set(left, tempTop, right, tempTop + 2.5f)
            canvas.drawRoundRect(rect, 1.25f, 1.25f, shapePaint)

            val label = timelineLabels.getOrNull(index) ?: "+${index}h"
            timePaint.color = withAlpha(textColorArgb, if (isUpcomingHour) 0xE8 else 0xA8)
            tempPaint.color = withAlpha(textColorArgb, 0xF2)

            val tempZoneHeight = tempBottom - tempTop
            // Le texte AM/PM est plus long qu'une heure 24 h ; adapter la
            // taille par cellule évite qu'il déborde sur la cellule suivante.
            val naturalTimeSize = timePaint.textSize
            val labelWidth = timePaint.measureText(label)
            if (labelWidth > (right - left) * 0.88f && labelWidth > 0f) {
                timePaint.textSize = widgetFittedTextSizePx(
                    naturalTimeSize, labelWidth, (right - left) * 0.88f
                )
            }
            canvas.drawText(
                label,
                centerX,
                tempTop + tempZoneHeight * metrics.timeBaselineFraction,
                timePaint
            )
            timePaint.textSize = naturalTimeSize
            val temperatureText = temp?.let { units.temp(it) } ?: "—"
            tempPaint.textSize = widgetFittedTextSizePx(
                tempPaint.textSize, tempPaint.measureText(temperatureText),
                (right - left) * 0.86f
            )
            val condition = conditions.getOrNull(index)
                ?.takeUnless { it == WeatherCondition.UNKNOWN }
            val diagnosis = conditionDiagnostics.getOrNull(index)
            val hasConditionVisual = condition != null || diagnosis?.alternatives?.isNotEmpty() == true
            val temperatureLine = temperatureContentLayout(
                centerX = centerX,
                cellWidthPx = right - left,
                temperatureZoneHeightPx = tempZoneHeight,
                textWidthPx = tempPaint.measureText(temperatureText),
                hasCondition = hasConditionVisual,
                profile = profile
            )
            val tempFontMetrics = tempPaint.fontMetrics
            val temperatureCenterY =
                tempTop + tempZoneHeight * metrics.temperatureCenterFraction
            val temperatureBaseline = temperatureCenterY -
                (tempFontMetrics.ascent + tempFontMetrics.descent) / 2f

            if (hasConditionVisual && temperatureLine.iconSizePx > 0f) {
                val iconSizePx = temperatureLine.iconSizePx.roundToInt().coerceAtLeast(1)
                val iconBitmap = iconCache.getOrPut(Triple(condition, nightFlags.getOrNull(index) == true, iconSizePx) to diagnosis) {
                    WidgetWeatherIconRenderer.render(condition, iconSizePx,
                        isNight = nightFlags.getOrNull(index) == true, decision = diagnosis)
                }
                canvas.drawBitmap(
                    iconBitmap,
                    temperatureLine.iconLeftPx,
                    temperatureCenterY - iconSizePx / 2f,
                    iconPaint
                )
            }
            canvas.drawText(
                temperatureText,
                temperatureLine.textCenterX,
                temperatureBaseline,
                tempPaint
            )

            // ─── Zone précipitations : bande heatmap pleine largeur ──────
            val precipTop = top + cellHeight * 0.705f
            val precipBottom = top + cellHeight * 0.955f
            val probability = precipProbabilities.getOrNull(index)?.coerceIn(0, 100)
            val amountMm = metricPlotValue(precipAmountsMm.getOrNull(index))?.coerceAtLeast(0.0)
            val precipTileColor = precipitationHeatmapArgb(
                probability = probability,
                precipColorArgb = precipColorArgb,
                textColorArgb = textColorArgb,
                amountMm = amountMm
            )

            // Precipitation appears as an inline value with a small intensity
            // track. No rounded blue rectangle behind every percentage.
            val progress = (probability?.toFloat()?.div(100f)
                ?: (amountMm?.toFloat()?.div(4f) ?: 0f)).coerceIn(0f, 1f)
            rect.set(left, precipBottom - 2.5f, left + (right - left) * progress, precipBottom)
            shapePaint.color = precipTileColor
            canvas.drawRoundRect(rect, 1.25f, 1.25f, shapePaint)
            precipPaint.color = withAlpha(textColorArgb, 0xCF)
            val precipText = com.meteocompare.app.domain.util.displayPrecipitationLabel(probability, diagnosis?.precipitationProbabilityRaw) ?: "—"
            val precipFontMetrics = precipPaint.fontMetrics
            val precipBaseline = (precipTop + precipBottom) / 2f -
                (precipFontMetrics.ascent + precipFontMetrics.descent) / 2f
            precipPaint.textSize = widgetFittedTextSizePx(
                precipPaint.textSize, precipPaint.measureText(precipText),
                (right - left) * 0.86f
            )
            canvas.drawText(precipText, centerX, precipBaseline, precipPaint)

            // Première échéance = maintenant : plus de contour dédié.
            // L'emphase passe uniquement par une carte légèrement agrandie.
        }

        return bitmap
    }

    /**
     * Positionne l'icône et la température comme un groupe centré. Si la
     * cellule est trop étroite, l'icône est supprimée et la valeur reste
     * parfaitement centrée plutôt que d'être comprimée ou rognée.
     */
    internal fun temperatureContentLayout(
        centerX: Float,
        cellWidthPx: Float,
        temperatureZoneHeightPx: Float,
        textWidthPx: Float,
        hasCondition: Boolean,
        profile: MiniForecastSizeProfile
    ): TemperatureContentLayout {
        if (!hasCondition) {
            return TemperatureContentLayout(
                iconLeftPx = centerX,
                iconSizePx = 0f,
                textCenterX = centerX
            )
        }

        val metrics = gridMetricsFor(profile)
        val gapPx = (cellWidthPx * metrics.conditionIconGapFraction).coerceAtLeast(1f)
        val requestedIconSize = min(
            temperatureZoneHeightPx * metrics.conditionIconHeightFraction,
            cellWidthPx * metrics.conditionIconWidthFraction
        )
        val availableIconSize = (cellWidthPx - textWidthPx - gapPx - 4f)
            .coerceAtLeast(0f)
        val iconSizePx = min(requestedIconSize, availableIconSize)
            .takeIf { it >= 7f }
            ?: 0f

        if (iconSizePx == 0f) {
            return TemperatureContentLayout(
                iconLeftPx = centerX,
                iconSizePx = 0f,
                textCenterX = centerX
            )
        }

        val groupWidth = iconSizePx + gapPx + textWidthPx
        val groupLeft = centerX - groupWidth / 2f
        return TemperatureContentLayout(
            iconLeftPx = groupLeft,
            iconSizePx = iconSizePx,
            textCenterX = groupLeft + iconSizePx + gapPx + textWidthPx / 2f
        )
    }

    internal data class TemperatureContentLayout(
        val iconLeftPx: Float,
        val iconSizePx: Float,
        val textCenterX: Float
    )

    /** Les 12 valeurs sont lisibles grâce à la grille 2 × 6. */
    internal fun visibleValueIndices(profile: MiniForecastSizeProfile): List<Int> =
        (0 until CELL_COUNT).toList()

    private fun gridMetricsFor(profile: MiniForecastSizeProfile): GridMetrics = when (profile) {
        MiniForecastSizeProfile.COMPACT_2X2 -> GridMetrics(
            timeTextFraction = 0.105f,
            tempTextFraction = 0.195f,
            precipTextFraction = 0.105f,
            cellGapFraction = 0.08f,
            timeWidthLimitFraction = 0.24f,
            tempWidthLimitFraction = 0.38f,
            precipWidthLimitFraction = 0.22f,
            conditionIconHeightFraction = 0.43f,
            conditionIconWidthFraction = 0.33f,
            conditionIconGapFraction = 0.025f,
            timeBaselineFraction = 0.27f,
            temperatureCenterFraction = 0.65f,
            highlightWidthFraction = 0.034f,
            highlightHeightFraction = 0.036f,
            highlightContentScale = 1.04f
        )
        MiniForecastSizeProfile.MEDIUM_3X2 -> GridMetrics(
            timeTextFraction = 0.112f,
            tempTextFraction = 0.205f,
            precipTextFraction = 0.11f,
            cellGapFraction = 0.10f,
            timeWidthLimitFraction = 0.25f,
            tempWidthLimitFraction = 0.39f,
            precipWidthLimitFraction = 0.23f,
            conditionIconHeightFraction = 0.46f,
            conditionIconWidthFraction = 0.35f,
            conditionIconGapFraction = 0.028f,
            timeBaselineFraction = 0.27f,
            temperatureCenterFraction = 0.65f,
            highlightWidthFraction = 0.038f,
            highlightHeightFraction = 0.04f,
            highlightContentScale = 1.05f
        )
        MiniForecastSizeProfile.EXPANDED_4X2 -> GridMetrics(
            timeTextFraction = 0.12f,
            tempTextFraction = 0.215f,
            precipTextFraction = 0.115f,
            cellGapFraction = 0.12f,
            timeWidthLimitFraction = 0.26f,
            tempWidthLimitFraction = 0.40f,
            precipWidthLimitFraction = 0.24f,
            conditionIconHeightFraction = 0.49f,
            conditionIconWidthFraction = 0.37f,
            conditionIconGapFraction = 0.03f,
            timeBaselineFraction = 0.27f,
            temperatureCenterFraction = 0.65f,
            highlightWidthFraction = 0.042f,
            highlightHeightFraction = 0.044f,
            highlightContentScale = 1.06f
        )
    }

    private data class GridMetrics(
        val timeTextFraction: Float,
        val tempTextFraction: Float,
        val precipTextFraction: Float,
        val cellGapFraction: Float,
        val timeWidthLimitFraction: Float,
        val tempWidthLimitFraction: Float,
        val precipWidthLimitFraction: Float,
        val conditionIconHeightFraction: Float,
        val conditionIconWidthFraction: Float,
        val conditionIconGapFraction: Float,
        val timeBaselineFraction: Float,
        val temperatureCenterFraction: Float,
        val highlightWidthFraction: Float,
        val highlightHeightFraction: Float,
        val highlightContentScale: Float
    )

    internal fun upcomingHourHighlightScale(profile: MiniForecastSizeProfile): Float =
        gridMetricsFor(profile).highlightContentScale

    internal fun temperatureTextFraction(profile: MiniForecastSizeProfile): Float =
        gridMetricsFor(profile).tempTextFraction

    internal fun conditionIconHeightFraction(profile: MiniForecastSizeProfile): Float =
        gridMetricsFor(profile).conditionIconHeightFraction

    internal fun timeToTemperatureVerticalGapFraction(
        profile: MiniForecastSizeProfile
    ): Float = gridMetricsFor(profile).temperatureCenterFraction -
        gridMetricsFor(profile).timeBaselineFraction

    /** Rampe de couleurs froid → chaud commune à l'application et au widget. */
    internal fun temperatureHeatmapArgb(temp: Double): Int {
        val stops = arrayOf(
            -10.0 to 0xFF1976D2.toInt(),
            5.0 to 0xFF4FC3F7.toInt(),
            15.0 to 0xFF81C784.toInt(),
            22.0 to 0xFFFFB74D.toInt(),
            30.0 to 0xFFEF5350.toInt(),
            40.0 to 0xFFB71C1C.toInt()
        )
        if (temp <= stops.first().first) return stops.first().second
        if (temp >= stops.last().first) return stops.last().second

        for (i in 0 until stops.size - 1) {
            val (t1, c1) = stops[i]
            val (t2, c2) = stops[i + 1]
            if (temp in t1..t2) {
                val fraction = ((temp - t1) / (t2 - t1)).toFloat()
                return lerpArgb(c1, c2, fraction)
            }
        }
        return stops.last().second
    }

    /** Intensité bleue proportionnelle au risque et au cumul de pluie. */
    internal fun precipitationHeatmapArgb(
        probability: Int?,
        precipColorArgb: Int,
        textColorArgb: Int,
        amountMm: Double? = null
    ): Int {
        if (probability == null && metricPlotValue(amountMm) == null) return withAlpha(textColorArgb, 0x12)
        val probabilityScore = probability?.coerceIn(0, 100)?.div(100f) ?: 0f
        val amountScore = metricPlotValue(amountMm)
            ?.coerceAtLeast(0.0)
            ?.div(HEAVY_HOURLY_RAIN_MM)
            ?.coerceIn(0.0, 1.0)
            ?.let(::sqrt)
            ?.toFloat()
            ?: 0f
        val intensity = max(probabilityScore * 0.75f, amountScore)
        val alpha = 0x30 + ((0xFF - 0x30) * intensity).roundToInt()
        return withAlpha(precipColorArgb, alpha)
    }

    /** Choisit noir ou blanc pour garantir la lisibilité sur la heatmap. */
    internal fun heatmapContentColorArgb(backgroundArgb: Int): Int {
        val r = (backgroundArgb shr 16) and 0xFF
        val g = (backgroundArgb shr 8) and 0xFF
        val b = backgroundArgb and 0xFF
        val luminance = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
        return if (luminance >= 0.62f) 0xFF17202A.toInt() else 0xFFFFFFFF.toInt()
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or ((alpha.coerceIn(0, 255)) shl 24)

    private fun lerpArgb(a: Int, b: Int, f: Float): Int {
        val ar = (a shr 16) and 0xFF
        val ag = (a shr 8) and 0xFF
        val ab = a and 0xFF
        val br = (b shr 16) and 0xFF
        val bg = (b shr 8) and 0xFF
        val bb = b and 0xFF
        val r = (ar + (br - ar) * f).toInt().coerceIn(0, 255)
        val g = (ag + (bg - ag) * f).toInt().coerceIn(0, 255)
        val bl = (ab + (bb - ab) * f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
    }
}
