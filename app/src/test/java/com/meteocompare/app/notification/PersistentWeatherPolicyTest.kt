package com.meteocompare.app.notification

import org.junit.Assert.*
import org.junit.Test

class PersistentWeatherPolicyTest {
    @Test fun defaultsDoNotScheduleAnything() {
        val settings = PersistentWeatherSettings()
        assertFalse(settings.enabled)
        assertTrue(settings.activeIds.isEmpty())
    }

    @Test fun independentCitiesAndMasterPause() {
        val settings = PersistentWeatherSettings().withCity("paris", true).withCity("current", true)
        assertEquals(setOf("paris", "current"), settings.activeIds)
        assertEquals(setOf("current"), settings.withCity("paris", false).activeIds)
        val paused = settings.copy(enabled = false)
        assertTrue(paused.activeIds.isEmpty())
        assertEquals(settings.cityIds, paused.cityIds)
        assertEquals(settings.activeIds, paused.copy(enabled = true).activeIds)
    }

    @Test fun removedFavoriteAndManualDismissalDoNotReactivate() {
        val selected = PersistentWeatherSettings().withCity("paris", true).withCity("miami", true)
        val removed = selected.retainingCities(setOf("miami"))
        assertEquals(setOf("miami"), removed.activeIds)
        assertTrue(removed.withCity("miami", false).activeIds.isEmpty())
        assertEquals(setOf("miami"), removed.retainingCities(setOf("paris", "miami")).activeIds)
    }

    @Test fun presentationOptionsDoNotChangeSelection() {
        val selected = PersistentWeatherSettings().withCity("paris", true)
        val updated = selected.copy(temperatureIcon = false, hourly = false, convergence = false)
        assertEquals(selected.activeIds, updated.activeIds)
        assertFalse(updated.temperatureIcon || updated.hourly || updated.convergence)
    }
}
