package com.meteocompare.app.widget

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.MutablePreferences
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.data.repository.CurrentLocationStore

/** Préférences persistées d'une seule instance de widget. */
internal data class WidgetConfiguration(
    val cityId: String? = null,
    val opacityPct: Int = WidgetPreferences.DEFAULT_OPACITY_PCT,
    val forecastMode: ForecastMode = WidgetPreferences.DEFAULT_FORECAST_MODE,
    val backgroundColorArgb: Int? = null,
    val textColorArgb: Int? = null,
    val cornerStyle: WidgetCornerStyle = WidgetCornerStyle.ROUNDED,
    val cornerRadiusDp: Int = WidgetPreferences.DEFAULT_CORNER_RADIUS_DP,
    val contentSpacing: WidgetContentSpacing = WidgetContentSpacing.NORMAL,
    val showCurrentConditions: Boolean = WidgetPreferences.DEFAULT_SHOW_CURRENT_CONDITIONS,
    val textSizePct: Int = WidgetPreferences.DEFAULT_TEXT_SIZE_PCT,
    val autoTextSize: Boolean = WidgetPreferences.DEFAULT_AUTO_TEXT_SIZE,
    val showLocationRefresh: Boolean = WidgetPreferences.DEFAULT_SHOW_LOCATION_REFRESH
) {
    /** N'écrit QUE les options de présentation : les ticks et états de refresh
     * restent exactement tels que WorkManager les a enregistrés. */
    fun writeTo(prefs: MutablePreferences) {
        if (cityId != null) prefs[WidgetPreferences.CityIdKey] = cityId
        else prefs.remove(WidgetPreferences.CityIdKey)
        prefs[WidgetPreferences.OpacityPctKey] = opacityPct.coerceIn(0, 100)
        prefs[WidgetPreferences.ForecastModeKey] = forecastMode.name
        prefs[WidgetPreferences.ShowCurrentConditionsKey] = showCurrentConditions
        prefs[WidgetPreferences.CornerStyleKey] = cornerStyle.name
        prefs[WidgetPreferences.CornerRadiusDpKey] = cornerRadiusDp.coerceIn(0, WidgetPreferences.MAX_CORNER_RADIUS_DP)
        prefs[WidgetPreferences.ContentSpacingKey] = contentSpacing.name
        prefs[WidgetPreferences.TextSizePctKey] = textSizePct.coerceIn(
            WidgetPreferences.MIN_TEXT_SIZE_PCT, WidgetPreferences.MAX_TEXT_SIZE_PCT
        )
        prefs[WidgetPreferences.AutoTextSizeKey] = autoTextSize
        prefs[WidgetPreferences.ShowLocationRefreshKey] = showLocationRefresh
        if (backgroundColorArgb != null) prefs[WidgetPreferences.BackgroundColorKey] = backgroundColorArgb
        else prefs.remove(WidgetPreferences.BackgroundColorKey)
        if (textColorArgb != null) prefs[WidgetPreferences.TextColorKey] = textColorArgb
        else prefs.remove(WidgetPreferences.TextColorKey)
    }

    fun selectableCityId(favorites: List<City>): String? =
        if (cityId == null) favorites.firstOrNull()?.let {
            if (CurrentLocationStore.isCurrentCity(it.id)) CurrentLocationStore.WIDGET_CITY_ID else it.id
        } else if (cityId == CurrentLocationStore.WIDGET_CITY_ID) {
            cityId.takeIf { favorites.any { city -> CurrentLocationStore.isCurrentCity(city.id) } }
        } else favorites.firstOrNull { it.id == cityId }?.id

    companion object {
        fun fromPreferences(prefs: Preferences): WidgetConfiguration = WidgetConfiguration(
            cityId = prefs[WidgetPreferences.CityIdKey],
            opacityPct = (prefs[WidgetPreferences.OpacityPctKey]
                ?: WidgetPreferences.DEFAULT_OPACITY_PCT).coerceIn(0, 100),
            forecastMode = prefs[WidgetPreferences.ForecastModeKey]?.let { stored ->
                runCatching { ForecastMode.valueOf(stored).normalized() }.getOrNull()
            } ?: WidgetPreferences.DEFAULT_FORECAST_MODE,
            backgroundColorArgb = prefs[WidgetPreferences.BackgroundColorKey],
            textColorArgb = prefs[WidgetPreferences.TextColorKey],
            cornerStyle = WidgetCornerStyle.fromStored(prefs[WidgetPreferences.CornerStyleKey]),
            cornerRadiusDp = (prefs[WidgetPreferences.CornerRadiusDpKey]
                ?: WidgetPreferences.DEFAULT_CORNER_RADIUS_DP).coerceIn(0, WidgetPreferences.MAX_CORNER_RADIUS_DP),
            contentSpacing = WidgetContentSpacing.fromStored(prefs[WidgetPreferences.ContentSpacingKey]),
            showCurrentConditions = prefs[WidgetPreferences.ShowCurrentConditionsKey]
                ?: WidgetPreferences.DEFAULT_SHOW_CURRENT_CONDITIONS,
            textSizePct = (prefs[WidgetPreferences.TextSizePctKey]
                ?: WidgetPreferences.DEFAULT_TEXT_SIZE_PCT).coerceIn(
                WidgetPreferences.MIN_TEXT_SIZE_PCT, WidgetPreferences.MAX_TEXT_SIZE_PCT
            ),
            autoTextSize = prefs[WidgetPreferences.AutoTextSizeKey]
                ?: WidgetPreferences.DEFAULT_AUTO_TEXT_SIZE,
            showLocationRefresh = prefs[WidgetPreferences.ShowLocationRefreshKey]
                ?: WidgetPreferences.DEFAULT_SHOW_LOCATION_REFRESH
        )
    }
}
