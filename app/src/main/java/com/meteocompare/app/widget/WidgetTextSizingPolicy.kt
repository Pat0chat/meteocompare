package com.meteocompare.app.widget

/**
 * Never inflate fonts in tiny cells simply because the user chose a large scale.
 * The launcher is allowed to report dimensions different from the screen grid.
 * Normal mode keeps a consistent 100%; Auto grows gradually only with room.
 */
internal fun widgetTextScale(
    widthDp: Float,
    heightDp: Float,
    auto: Boolean,
    requestedPct: Int
): Float {
    val requested = if (auto) when {
        widthDp >= 360f && heightDp >= 180f -> 120
        widthDp >= 240f && heightDp >= 140f -> 112
        widthDp >= 300f && heightDp >= 75f -> 108
        else -> 100
    } else requestedPct.coerceIn(
        85, 140
    )
    val cap = when {
        widthDp < 115f || heightDp < 65f -> 110
        widthDp < 220f || heightDp < 100f -> 118
        widthDp < 320f -> 125
        else -> 140
    }
    return requested.coerceAtMost(cap) / 100f
}

/** Compact weather summaries fit the requested scale to their usable rectangle. */
internal fun compactWidgetTextScale(auto: Boolean, requestedPct: Int): Float =
    if (auto) 1f else requestedPct.coerceIn(85, 140) / 100f

internal data class CompactWeatherSizing(
    val glyphDp: Int,
    val temperatureSp: Float,
    val confidenceSp: Float,
    val citySp: Float,
    val showConfidence: Boolean,
    val showCity: Boolean
)

// Allow for TextView font padding as well as the actual glyph height.
private const val COMPACT_LINE_HEIGHT = 1.4f

internal fun compactLocationFooterHeightDp(textScale: Float, systemFontScale: Float): Float =
    kotlin.math.ceil(9f * textScale * systemFontScale.coerceAtLeast(1f) * COMPACT_LINE_HEIGHT + 4f)

/** Constant-time sizing; returned text sizes are unscaled sp. Glance applies
 * textScale exactly once. Icon size stays bounded at the existing density cap. */
internal fun compactWeatherSizing(
    widthDp: Float,
    heightDp: Float,
    vertical: Boolean,
    textScale: Float,
    systemFontScale: Float,
    temperatureCharacters: Int,
    hasConfidence: Boolean,
    allowCity: Boolean = false
): CompactWeatherSizing {
    val width = widthDp.coerceAtLeast(1f)
    val height = heightDp.coerceAtLeast(1f)
    val effectiveScale = textScale * systemFontScale.coerceAtLeast(1f)
    val showConfidence = hasConfidence && width >= 32f && height >= (if (vertical) 44f else 32f)
    val showCity = !vertical && allowCity && width >= 142f && height >= 52f
    val glyph = if (vertical) minOf(width * 0.64f, height * 0.40f, 44f)
        else minOf(width * 0.32f, height * 0.85f, 50f)
    val glyphDp = glyph.toInt().coerceAtLeast(1)
    val textWidth = if (vertical) width else (width - glyphDp - 4f).coerceAtLeast(1f)
    val textHeight = if (vertical) (height - glyphDp).coerceAtLeast(1f) else height
    val lineWeights = 1f + (if (showConfidence) 0.55f else 0f) + (if (showCity) 0.65f else 0f)
    val availableTextHeight = (textHeight - (if (showCity) 1f else 0f)).coerceAtLeast(1f)
    val heightLimit = availableTextHeight / (COMPACT_LINE_HEIGHT * lineWeights * effectiveScale)
    // Account for signed temperatures and longer unit formats without measuring text.
    val widthLimit = textWidth / (0.75f * temperatureCharacters.coerceAtLeast(3) * effectiveScale)
    val nominal = if (vertical) minOf(width * 0.27f, height * 0.23f, 26f)
        else minOf(width * 0.18f, height * 0.42f, 28f)
    val temperature = minOf(nominal, heightLimit, widthLimit).coerceAtLeast(0.5f)
    return CompactWeatherSizing(glyphDp, temperature, temperature * 0.55f,
        temperature * 0.65f, showConfidence, showCity)
}
