package com.meteocompare.app.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MetarStationSelectorTest {

    private val orly = MetarStation("LFPO", 48.717, 2.384, 88.0)
    private val bourget = MetarStation("LFPB", 48.969, 2.441, 66.0)
    private val mountain = MetarStation("LFXX", 48.80, 2.30, 600.0)
    private val city = City(id = "1", name = "Paris", country = "France", latitude = 48.857, longitude = 2.352)

    @Test
    fun `candidates are ordered nearest first`() {
        // Central Paris: Le Bourget is ~13 km away, Orly ~19 km.
        assertEquals(listOf(bourget, orly), MetarStationSelector.candidates(48.857, 2.352, 35.0, listOf(orly, bourget)))
        assertEquals(bourget, MetarStationSelector.select(48.857, 2.352, 35.0, listOf(orly, bourget)))
    }

    @Test
    fun `a station too high up is ignored even when it is the nearest`() {
        assertEquals(orly, MetarStationSelector.select(48.80, 2.30, 80.0, listOf(mountain, orly)))
    }

    @Test
    fun `beyond 25 km the city keeps the reanalysis`() {
        // Orléans: ~110 km from Orly.
        assertNull(MetarStationSelector.select(47.90, 1.90, 100.0, listOf(orly, bourget)))
    }

    @Test
    fun `the history is rebuilt only when the reference changes`() {
        val reanalysis = CalibrationPoint.reanalysis(city)
        val atOrly = CalibrationPoint.of(city, orly)

        assertEquals(false, reanalysis.requiresRebuild(null))
        assertEquals(true, atOrly.requiresRebuild(null))
        assertEquals(false, atOrly.requiresRebuild("metar:LFPO"))
        assertEquals(true, atOrly.requiresRebuild("metar:LFPB"))
        assertEquals(true, reanalysis.requiresRebuild("metar:LFPO"))
    }

    @Test
    fun `the station site keeps the city's identity and moves only its coordinates`() {
        val site = CalibrationPoint.of(city, orly).site(city)

        assertEquals(city.copy(latitude = orly.latitude, longitude = orly.longitude), site)
        assertEquals(city, CalibrationPoint.reanalysis(city).site(city))
    }
}
