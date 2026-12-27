package com.meteocompare.app.domain.util

/** Single optional startup favorite. A changing GPS grid cell is not a permanent favorite. */
internal object StartupCitySelection {
    fun valid(storedId: String?, favoriteIds: Collection<String>): String? =
        storedId?.takeIf { it in favoriteIds && !LocationPrivacyGrid.isCellId(it) }

    fun toggle(
        storedId: String?,
        cityId: String,
        enabled: Boolean,
        favoriteIds: Collection<String>
    ): String? = when {
        LocationPrivacyGrid.isCellId(cityId) -> storedId
        enabled -> valid(cityId, favoriteIds) ?: storedId
        else -> afterRemoval(storedId, cityId)
    }

    fun afterRemoval(storedId: String?, cityId: String): String? =
        storedId?.takeUnless { it == cityId }
}
