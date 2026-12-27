package com.meteocompare.app.domain.usecase

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MetarDailyMaxTemperatureTest {

    private fun resource(name: String): String =
        requireNotNull(javaClass.classLoader?.getResource("metar/$name")) { name }.readText()

    @Test
    fun `the shared fixture gives the same Tmax as the test bench`() {
        val expected = resource("lfpo_hourly_expected.tsv").lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .associate { line ->
                val (day, value) = line.split('\t')
                LocalDate.parse(day) to value.toDouble()
            }

        val actual = MetarDailyMaxTemperature.parse(resource("lfpo_hourly.csv"), ZoneId.of("Europe/Paris"))

        assertEquals(expected, actual)
    }

    @Test
    fun `a response that is not a METAR CSV is not read as a station without reports`() {
        assertNull(
            MetarDailyMaxTemperature.parse(
                "Too many requests from your IP address, slow down.",
                ZoneId.of("Europe/Paris")
            )
        )
        assertEquals(emptyMap<LocalDate, Double>(), MetarDailyMaxTemperature.parse("station,valid,tmpc", ZoneId.of("Europe/Paris")))
    }
}
