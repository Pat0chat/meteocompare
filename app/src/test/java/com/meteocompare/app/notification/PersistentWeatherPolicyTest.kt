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

    @Test fun boundedMemoEvictsLeastRecentlyUsedAndClearsOptedOutCities() {
        val memo = PersistentWeatherMemo<Int>(2)
        memo.put("paris", 1)
        memo.put("miami", 2)
        assertEquals(1, memo.get("paris"))
        memo.put("current", 3)
        assertNull(memo.get("miami"))
        assertEquals(3, memo.get("current"))
        memo.retain(setOf("paris"))
        assertNull(memo.get("current"))
        memo.remove("paris")
        assertNull(memo.get("paris"))
    }

    @Test fun presentationOptionsIgnoreSelectionButNotActualSettings() {
        val paris = PersistentWeatherSettings().withCity("paris", true)
        assertEquals(paris.presentationOptions(), paris.withCity("miami", true).presentationOptions())
        assertEquals(paris.presentationOptions(), paris.copy(enabled = false).presentationOptions())
        assertNotEquals(paris.presentationOptions(), paris.copy(hourly = false).presentationOptions())
    }

    @Test fun presentationOptionsDoNotChangeSelection() {
        val selected = PersistentWeatherSettings().withCity("paris", true)
        val updated = selected.copy(temperatureIcon = false, hourly = false, convergence = false)
        assertEquals(selected.activeIds, updated.activeIds)
        assertFalse(updated.temperatureIcon || updated.hourly || updated.convergence)
    }
}
