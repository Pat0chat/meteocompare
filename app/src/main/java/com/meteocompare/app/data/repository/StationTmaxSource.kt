package com.meteocompare.app.data.repository

import android.util.Log
import com.meteocompare.app.core.util.runSuspendCatching
import com.meteocompare.app.data.remote.MetarArchiveApi
import com.meteocompare.app.domain.usecase.MetarDailyMaxTemperature
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Daily Tmax observed at a METAR station (Iowa Environmental Mesonet archive). */
@Singleton
class StationTmaxSource @Inject constructor(
    private val api: MetarArchiveApi,
    private val clock: Clock
) {
    private val spacing = Mutex()
    private var lastCallMs = Long.MIN_VALUE / 2

    /**
     * Tmax per local civil day over [start]..[end]. Null when the archive
     * could not be read (outage, rate limit): the caller must not take that
     * for a station without reports.
     */
    suspend fun dailyTmax(icao: String, start: LocalDate, end: LocalDate, zone: ZoneId): Map<LocalDate, Double>? {
        // The UTC window is one day wider on each side to cover the whole local day in any timezone.
        val from = start.minusDays(1)
        val until = end.plusDays(2)
        return runSuspendCatching {
            val csv = spacing.withLock {
                // IEM refuses back-to-back requests.
                val wait = lastCallMs + MIN_SPACING_MS - clock.millis()
                if (wait > 0) delay(wait)
                try {
                    api.hourly(
                        station = icao,
                        startYear = from.year,
                        startMonth = from.monthValue,
                        startDay = from.dayOfMonth,
                        endYear = until.year,
                        endMonth = until.monthValue,
                        endDay = until.dayOfMonth
                    ).use { it.string() }
                } finally {
                    lastCallMs = clock.millis()
                }
            }
            MetarDailyMaxTemperature.parse(csv, zone) ?: error("Not a METAR CSV response")
        }.getOrElse { error ->
            Log.w(LOG_TAG, "METAR history unavailable for $icao", error)
            null
        }
    }

    private companion object {
        const val LOG_TAG = "MeteoCompare/Bias"
        const val MIN_SPACING_MS = 2_000L
    }
}
