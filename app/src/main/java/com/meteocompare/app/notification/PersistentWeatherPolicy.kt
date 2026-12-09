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
    fun presentationOptions() = copy(enabled = false, cityIds = emptySet())
}

/** Small, process-local memo; no second disk forecast cache or unbounded retention. */
internal class PersistentWeatherMemo<V>(private val capacity: Int) {
    private val entries = LinkedHashMap<String, V>(capacity, 0.75f, true)

    @Synchronized fun get(key: String): V? = entries[key]

    @Synchronized fun put(key: String, value: V) {
        entries[key] = value
        while (entries.size > capacity) entries.remove(entries.keys.first())
    }

    @Synchronized fun remove(key: String) { entries.remove(key) }

    @Synchronized fun retain(keys: Set<String>) { entries.keys.retainAll(keys) }
}
