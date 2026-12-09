package com.meteocompare.app.notification

/** Persist only favorite IDs and the stable current-location alias, never a grid cell. */
internal data class PersistentWeatherSettings(
    val enabled: Boolean = false,
    val cityIds: Set<String> = emptySet(),
    val temperatureIcon: Boolean = true,
    val hourly: Boolean = true,
    val convergence: Boolean = true
) {
    val activeIds: Set<String> get() = if (enabled) cityIds else emptySet()
    fun withCity(id: String, selected: Boolean): PersistentWeatherSettings =
        copy(cityIds = if (selected) cityIds + id else cityIds - id,
            enabled = enabled || selected)
    fun retainingCities(ids: Set<String>) = copy(cityIds = cityIds intersect ids)
}
