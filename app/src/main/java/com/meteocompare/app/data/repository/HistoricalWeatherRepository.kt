package com.meteocompare.app.data.repository

import android.content.Context
import android.util.AtomicFile
import com.meteocompare.app.core.util.resolveZoneOrUtc
import com.meteocompare.app.data.local.BiasSampleDao
import com.meteocompare.app.data.local.ForecastEvolutionDao
import com.meteocompare.app.data.remote.ClimateArchiveApi
import com.meteocompare.app.data.remote.dto.ArchiveResponseDto
import com.meteocompare.app.di.IoDispatcher
import com.meteocompare.app.domain.model.*
import com.meteocompare.app.domain.usecase.BootstrapBiasHistoryUseCase
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class HistoricalCache(val through: String, val requestedDays: Int, val fetchedAt: Long, val days: List<HistoricalDay>, val schemaVersion: Int = 1)

/** Explicit daily-history consumer only. No worker, GPS or operational forecast cache access. */
@Singleton
class HistoricalWeatherRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val api: ClimateArchiveApi,
    private val biasDao: BiasSampleDao,
    private val evolutionDao: ForecastEvolutionDao,
    private val bootstrap: BootstrapBiasHistoryUseCase,
    private val networkMonitor: com.meteocompare.app.core.network.NetworkMonitor,
    private val clock: Clock,
    private val json: Json,
    @param:IoDispatcher private val io: CoroutineDispatcher
) {
    private val mutex = Mutex()
    private val lastArchiveRequests = object : LinkedHashMap<String, Long>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > 32
    }
    private val directory get() = File(context.cacheDir, "weather-history-v1")
    private fun file(city: City, verification: Boolean = false): AtomicFile {
        val key = "${city.id}|${city.latitude}|${city.longitude}|${city.timezone}"
        return AtomicFile(File(directory, "${digest(city.id)}-${digest(key)}${if (verification) "-verification" else ""}.json"))
    }
    private fun today(city: City) = clock.instant().atZone(resolveZoneOrUtc(city.timezone)).toLocalDate()
    private fun read(city: City, verification: Boolean = false): HistoricalCache? = runCatching { json.decodeFromString(HistoricalCache.serializer(), file(city, verification).readFully().decodeToString()) }.getOrNull()
    private fun write(city: City, cache: HistoricalCache, verification: Boolean = false) {
        directory.mkdirs()
        val target = file(city, verification)
        val stream = target.startWrite()
        try {
            stream.write(json.encodeToString(HistoricalCache.serializer(), cache).encodeToByteArray())
            target.finishWrite(stream)
        } catch (error: Exception) {
            target.failWrite(stream)
            throw error
        }
        // Bound disposable cache without keeping a trajectory for current location.
        directory.listFiles()?.filter { it.extension == "json" }?.sortedByDescending { it.lastModified() }
            ?.drop(64)?.forEach { it.delete() }
    }

    suspend fun days(city: City, count: Int, allowNetwork: Boolean): List<HistoricalDay> = withContext(io) {
        if (historyLocationExcluded(city.id)) return@withContext emptyList()
        mutex.withLock {
            val dates = historicalDates(today(city), count)
            if (dates.isEmpty()) return@withLock emptyList()
            val cached = read(city)
            val local = cached?.days.orEmpty().filter { it.date in dates.map(LocalDate::toString) }
            val byDate = local.associateBy { it.date }.toMutableMap()
            val references = biasDao.historyReferences(city.id, dates.first().toEpochDay(), dates.last().toEpochDay())
            references.groupBy { LocalDate.ofEpochDay(it.targetDateEpochDay).toString() }.forEach { (date, rows) ->
                val values = rows.associate { it.variable to it.value }
                if (byDate[date]?.source != HistoricalSource.ARCHIVE_REFERENCE) {
                    val ref = HistoricalDay(date, HistoricalSource.CALIBRATION_REFERENCE,
                        tempMax = ForecastPhysicalLimits.temperature(values["TEMPERATURE"]),
                        precipitation = ForecastPhysicalLimits.precipitation(values["PRECIPITATION"]),
                        wind = ForecastPhysicalLimits.wind(values["WIND_SPEED"]))
                    if (byDate[date]?.hasData != true && ref.hasData) byDate[date] = ref
                }
            }
            val now = clock.millis()
            val fresh = cached != null && historicalCacheFresh(cached.through, cached.requestedDays, cached.fetchedAt, now, dates, local)
            if (!allowNetwork || fresh || !networkMonitor.isOnline()) return@withLock byDate.values.sortedBy { it.date }
            val zone = resolveZoneOrUtc(city.timezone).id
            val start = dates.first().toString(); val end = dates.last().toString()
            val archive = safeRequest { api.archive(city.latitude, city.longitude, start, end,
                ClimateArchiveApi.HISTORY_DAILY_VARS, timezone = zone) }?.takeIf { validResponseZone(city, it) }
            val archived = archive?.let { parseHistory(it, dates, HistoricalSource.ARCHIVE_REFERENCE).map { day -> day.copy(fetchedAtEpochMs = now) } }.orEmpty()
            archived.forEach { byDate[it.date] = it }
            // Keep the new reference cache independent of the calibration writer.
            // Browsing history must not change the calibration of future forecasts.
            if (dates.any { byDate[it.toString()]?.source != HistoricalSource.ARCHIVE_REFERENCE }) {
                val recent = safeRequest { api.recentHistory(city.latitude, city.longitude, start, end, timezone = zone) }?.takeIf { validResponseZone(city, it) }
                recent?.let { parseHistory(it, dates, HistoricalSource.RECENT_MODEL_ESTIMATE) }?.forEach { day ->
                    if (byDate[day.date]?.source != HistoricalSource.ARCHIVE_REFERENCE) byDate[day.date] = day.copy(fetchedAtEpochMs = now)
                }
            }
            val result = byDate.values.sortedBy { it.date }
            safeRequest { write(city, HistoricalCache(end, count, now, result)) }
            result
        }
    }

    /** Explicit action only. Reuses the existing fixed-lead ingestion and its DST/coverage guards. */
    suspend fun fetchArchived(city: City, models: List<WeatherModel>, days: Int) = withContext(io) {
        if (!historyLocationExcluded(city.id) && models.isNotEmpty() && networkMonitor.isOnline()) mutex.withLock {
            val count = days.coerceIn(1, 30)
            val key = "${city.id}|${city.latitude}|${city.longitude}|${today(city)}|$count|${models.map { it.apiKey }.sorted()}"
            val now = clock.millis()
            if (lastArchiveRequests[key]?.let { now - it in 0 until 6 * 3_600_000L } != true) {
                val result = bootstrap(city, models, today(city), count)
                if (result.forecastRecords > 0) lastArchiveRequests[key] = now
            }
            // Explicit wider verification window. Reuse local calibration references;
            // request one archive range only if some reference days are missing.
            val end = today(city).minusDays(1)
            val dates = (count - 1 downTo 0).map { end.minusDays(it.toLong()) }
            val saved = read(city, verification = true)
            val local = (saved?.days.orEmpty() + read(city)?.days.orEmpty())
                .filter { it.source == HistoricalSource.ARCHIVE_REFERENCE }.associateBy { it.date }.toMutableMap()
            val calibration = biasDao.historyReferences(city.id, dates.first().toEpochDay(), end.toEpochDay())
                .groupBy { LocalDate.ofEpochDay(it.targetDateEpochDay).toString() }
            val missing = dates.filter { date ->
                val day = local[date.toString()]
                val vars = calibration[date.toString()].orEmpty().associate { it.variable to it.value }
                listOf("TEMPERATURE", "PRECIPITATION", "WIND_SPEED").any { day?.reference(it) == null && vars[it] == null }
            }
            val fresh = saved != null && saved.through == end.toString() && saved.requestedDays >= count &&
                now - saved.fetchedAt in 0 until 6 * 3_600_000L
            if (missing.isNotEmpty() && !fresh) {
                val response = safeRequest { api.archive(city.latitude, city.longitude, missing.first().toString(),
                    missing.last().toString(), ClimateArchiveApi.BIAS_DAILY_VARS,
                    timezone = resolveZoneOrUtc(city.timezone).id) }?.takeIf { validResponseZone(city, it) }
                response?.let { parseHistory(it, dates, HistoricalSource.ARCHIVE_REFERENCE).map { day -> day.copy(fetchedAtEpochMs = now) } }?.forEach { day ->
                    val previous = local[day.date]
                    local[day.date] = previous?.copy(tempMax = day.tempMax ?: previous.tempMax,
                        precipitation = day.precipitation ?: previous.precipitation,
                        wind = day.wind ?: previous.wind, fetchedAtEpochMs = now) ?: day
                }
                safeRequest { write(city, HistoricalCache(end.toString(), count, now,
                    local.values.filter { it.date >= end.minusDays(29).toString() && it.date <= end.toString() }), verification = true) }
            }
        }
        Unit
    }

    suspend fun report(city: City, date: LocalDate, lead: Int, reference: HistoricalDay?): HistoricalDayReport = withContext(io) {
        val current = today(city)
        if (historyLocationExcluded(city.id) || date >= current) return@withContext HistoricalDayReport(date.toString(), null, emptyList(), emptyList(), emptyList(), emptyList(), lead)
        val first = current.minusDays(30).toEpochDay(); val last = current.minusDays(1).toEpochDay()
        val refs = biasDao.historyReferences(city.id, first, last).associateBy { it.targetDateEpochDay to it.variable }
        val zone = resolveZoneOrUtc(city.timezone)
        val archiveDays = (read(city, verification = true)?.days.orEmpty() + read(city)?.days.orEmpty() + listOfNotNull(reference))
            .filter { it.source == HistoricalSource.ARCHIVE_REFERENCE }.groupBy { it.date }
        val pairs = biasDao.historyForecasts(city.id, first, last, lead.coerceIn(1, 7)).mapNotNull { row ->
            val target = LocalDate.ofEpochDay(row.targetDateEpochDay)
            val issued = java.time.Instant.ofEpochMilli(row.issuedAtEpochMs).atZone(zone).toLocalDate()
            val model = WeatherModel.entries.firstOrNull { it.name == row.modelKey } ?: return@mapNotNull null
            if (issued != target.minusDays(row.leadDay.toLong()) || (row.sourceApiKey != null && row.sourceApiKey != model.apiKey)) return@mapNotNull null
            val validate: (Double?) -> Double? = when (row.variable) {
                "TEMPERATURE" -> ForecastPhysicalLimits::temperature
                "PRECIPITATION" -> ForecastPhysicalLimits::precipitation
                "WIND_SPEED" -> ForecastPhysicalLimits::wind
                else -> return@mapNotNull null
            }
            val predicted = validate(row.value) ?: return@mapNotNull null
            val archiveDay = archiveDays[target.toString()].orEmpty().filter { it.reference(row.variable) != null }.maxByOrNull { it.fetchedAtEpochMs ?: 0L }
            val archiveValue = archiveDay?.reference(row.variable)
            val stored = refs[row.targetDateEpochDay to row.variable]
            val ref = validate(archiveValue ?: stored?.value)
            val source = if (ref == null) null else if (archiveValue != null) HistoricalSource.ARCHIVE_REFERENCE else HistoricalSource.CALIBRATION_REFERENCE
            HistoricalPair(model.name, row.variable, target.toString(), row.leadDay, predicted, ref,
                row.issuedAtEpochMs, row.sourceApiKey, source, if (source == HistoricalSource.ARCHIVE_REFERENCE) archiveDay?.fetchedAtEpochMs else stored?.fetchedAtEpochMs?.takeIf { source == HistoricalSource.CALIBRATION_REFERENCE })
        }.groupBy { Triple(it.model, it.variable, it.date) }.values.map { rows -> rows.maxBy { it.issuedAtEpochMs } }
        val snapshots = evolutionDao.verificationSnapshots(city.id, date.toEpochDay(), date.atStartOfDay(zone).toInstant().toEpochMilli())
            .filter { it.value.isFinite() }.map { HistoricalSnapshot(it.modelKey, it.variable, date.toString(), it.snapshotAtEpochMs, it.value, it.sourceApiKey) }
        HistoricalDayReport(date.toString(), reference, pairs.filter { it.date == date.toString() }, snapshots,
            historicalAccuracy(pairs, current, 7, lead), historicalAccuracy(pairs, current, 30, lead), lead, timezone = zone.id, locality = city.name)
    }

    private fun validResponseZone(city: City, response: ArchiveResponseDto): Boolean {
        val expected = resolveZoneOrUtc(city.timezone)
        val actual = com.meteocompare.app.core.util.validZoneOrNull(response.timezone) ?: return false
        return expected.rules == actual.rules
    }

    /** Local export only, no read-through network and no current-location storage. */
    suspend fun cachedExport(city: City): kotlinx.serialization.json.JsonElement? = withContext(io) {
        if (historyLocationExcluded(city.id)) return@withContext null
        val cached = read(city) ?: return@withContext null
        val allowed = historicalDates(today(city), 5).map(LocalDate::toString).toSet()
        val days = cached.days.filter { it.date in allowed }
        if (days.isEmpty()) return@withContext null
        exportJson.encodeToJsonElement(HistoricalCache.serializer(), cached.copy(days = days))
    }

    private suspend fun <T> safeRequest(block: suspend () -> T): T? = try { block() } catch (cancelled: CancellationException) { throw cancelled } catch (error: Exception) {
        android.util.Log.w("MeteoCompare/History", "Historical data unavailable", error)
        null
    }

    companion object {
        // Preserve the export format without allocating a new Json instance per export.
        private val exportJson by lazy { Json { encodeDefaults = true } }

        private fun digest(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray()).joinToString("") { "%02x".format(it) }
        internal fun historyLocationExcluded(cityId: String) = CurrentLocationStore.isCurrentCity(cityId) || cityId == CurrentLocationStore.WIDGET_CITY_ID
        internal fun clearCityCache(context: Context, cityId: String) {
            val prefix = digest(cityId) + "-"
            File(context.cacheDir, "weather-history-v1").listFiles()?.filter { it.name.startsWith(prefix) }?.forEach { it.delete() }
        }
    }
}
