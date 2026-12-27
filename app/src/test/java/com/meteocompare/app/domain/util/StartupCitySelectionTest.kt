package com.meteocompare.app.domain.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StartupCitySelectionTest {
    private val favorites = listOf("paris", "lyon")

    @Test
    fun only_one_favorite_can_be_selected_and_it_can_be_cleared() {
        val paris = StartupCitySelection.toggle(null, "paris", true, favorites)
        assertEquals("paris", paris)
        assertEquals(paris, StartupCitySelection.toggle(paris, "paris", true, favorites))
        val lyon = StartupCitySelection.toggle(paris, "lyon", true, favorites)
        assertEquals("lyon", lyon)
        assertEquals(lyon, StartupCitySelection.toggle(lyon, "paris", false, favorites))
        assertNull(StartupCitySelection.toggle(lyon, "lyon", false, favorites))
    }

    @Test
    fun removed_or_transient_city_cannot_be_selected() {
        assertNull(StartupCitySelection.valid("removed", favorites))
        assertEquals("paris", StartupCitySelection.toggle("paris", "removed", true, favorites))
        val withCurrent = favorites + "current:42:89"
        assertNull(StartupCitySelection.valid("current:42:89", withCurrent))
        assertEquals("paris", StartupCitySelection.toggle("paris", "current:42:89", true, withCurrent))
    }

    @Test
    fun reordering_preserves_default_and_deleting_it_clears_the_preference() {
        assertEquals("paris", StartupCitySelection.valid("paris", favorites.reversed()))
        assertEquals("paris", StartupCitySelection.afterRemoval("paris", "lyon"))
        val afterDeletion = StartupCitySelection.afterRemoval("paris", "paris")
        assertNull(afterDeletion)
        assertNull(StartupCitySelection.valid(afterDeletion, favorites))
    }
}
