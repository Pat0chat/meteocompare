package com.meteocompare.app.data.repository

import android.content.Context
import android.util.AtomicFile
import com.meteocompare.app.core.util.resolveZoneOrUtc
import com.meteocompare.app.data.local.BiasSampleDao
import com.meteocompare.app.data.storage.StorageRetention
import com.meteocompare.app.data.local.ForecastEvolutionDao
import com.meteocompare.app.data.remote.ClimateArchiveApi
import com.meteocompare.app.data.remote.dto.ArchiveResponseDto
import com.meteocompare.app.di.IoDispatcher
import com.meteocompare.app.domain.model.*
import com.meteocompare.app.domain.usecase.BootstrapBiasHistoryUseCase
import com.meteocompare.app.domain.repository.ObservationBiasRecord
import java.time.Instant
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class HistoricalCache(val through: String, val requestedDays: Int, val fetchedAt: Long, val days: List<HistoricalDay>, val schemaVersion: Int = 1)

@Serializable
private data class HistoryStore(
    val days: List<HistoricalDay> = emptyList(),
    val archiveAttempts: Map<String, HistoricalAttempt> = emptyMap(),
    val recentAttempts: Map<String, HistoricalAttempt> = emptyMap(),
    val verificationAttempts: Map<String, HistoricalAttempt> = emptyMap(),
    val displaySchemaVersion: Int = 1
)

/** Historical cache shared with calibration reference reads; never used by operational forecasts. */
@Singleton
class HistoricalWeatherRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val api: ClimateArchiveApi,
    private val biasDao: BiasSampleDao,
    private val evolutionDao: ForecastEvolutionDao,
    private val bootstrap: BootstrapBiasHistoryUseCase,
    private val calibrationPoints: CalibrationPointRepository,
    private val networkMonitor: com.meteocompare.app.core.network.NetworkMonitor,
    private val clock: Clock,
    private val json: Json,
    @param:IoDispatcher private val io: CoroutineDispatcher
) {
    private val directory get() = File(context.cacheDir, "weather-history-v1")
    private fun file(city: City, suffix: String = "-store"): AtomicFile {
        val key = "${city.id}|${city.latitude}|${city.longitude}|${city.timezone}"
        return AtomicFile(File(directory, "${digest(city.id)}-${digest(key)}$suffix.json"))
    }
    private fun today(city: City) = clock.instant().atZone(resolveZoneOrUtc(city.timezone)).toLocalDate()
    private fun read(city: City): HistoryStore = synchronized(cacheLock) {
        val store = runCatching { json.decodeFromString(HistoryStore.serializer(), file(city).readFully().decodeToString()) }.getOrNull()
            ?: run {
                // Read old display and verification files once; remove them only after a successful new write.
                val display = runCatching { json.decodeFromString(HistoricalCache.serializer(), file(city, "").readFully().decodeToString()) }.getOrNull()
                val verification = runCatching { json.decodeFromString(HistoricalCache.serializer(), file(city, "-verification").readFully().decodeToString()) }.getOrNull()
                val oldDays = mergeHistoricalDays(display?.days.orEmpty(), verification?.days.orEmpty())
                HistoryStore(days = oldDays.filter { it.source != HistoricalSource.CALIBRATION_REFERENCE },
                    archiveAttempts = oldDays.filter { it.source == HistoricalSource.ARCHIVE_REFERENCE && it.completeDaily() }
                        .mapNotNull { day -> day.fetchedAtEpochMs?.let { day.date to HistoricalAttempt(it, HISTORY_COMPLETE_TTL) } }.toMap(),
                    recentAttempts = oldDays.filter { it.source == HistoricalSource.RECENT_MODEL_ESTIMATE }
                        .mapNotNull { day -> day.fetchedAtEpochMs?.let { day.date to HistoricalAttempt(it, HISTORY_PARTIAL_TTL) } }.toMap())
            }
        if (store.displaySchemaVersion < 2) store.copy(displaySchemaVersion = 2,
            archiveAttempts = emptyMap(), recentAttempts = emptyMap()) else store
    }
    private fun write(city: City, store: HistoryStore) = synchronized(cacheLock) {
        directory.mkdirs()
        val first = today(city).minusDays(StorageRetention.HISTORY_DAYS).toString()
        val end = today(city).toString()
        fun within(date: String) = date >= first && date < end
        val archiveDates = store.days.filter { it.source == HistoricalSource.ARCHIVE_REFERENCE }.map { it.date }.toSet()
        val bounded = store.copy(days = store.days.filter { within(it.date) &&
            (it.source != HistoricalSource.RECENT_MODEL_ESTIMATE || it.date !in archiveDates) },
            archiveAttempts = store.archiveAttempts.filterKeys(::within),
            recentAttempts = store.recentAttempts.filterKeys(::within),
            verificationAttempts = store.verificationAttempts.filterKeys(::within))
        val target = file(city)
        val stream = target.startWrite()
        try {
            stream.write(json.encodeToString(HistoryStore.serializer(), bounded).encodeToByteArray())
            target.finishWrite(stream)
        } catch (error: Exception) {
            target.failWrite(stream)
            throw error
        }
        file(city, "").delete()
        file(city, "-verification").delete()
        enforceFileBudget(directory, clock.millis())
    }

    private fun calibrationDays(rows: List<com.meteocompare.app.data.local.ObservationSampleEntity>): List<HistoricalDay> =
        rows.groupBy { LocalDate.ofEpochDay(it.targetDateEpochDay).toString() }.mapNotNull { (date, values) ->
            val byVariable = values.associate { it.variable to it.value }
            HistoricalDay(date, HistoricalSource.CALIBRATION_REFERENCE,
                tempMax = ForecastPhysicalLimits.temperature(byVariable["TEMPERATURE"]),
                precipitation = ForecastPhysicalLimits.precipitation(byVariable["PRECIPITATION"]),
                wind = ForecastPhysicalLimits.wind(byVariable["WIND_SPEED"])).takeIf { it.hasData }
        }

    private fun displayDays(store: HistoryStore, dates: List<LocalDate>, calibration: List<HistoricalDay>): List<HistoricalDay> {
        val cached = store.days.groupBy { it.date }
        val refs = calibration.associateBy { it.date }
        return dates.mapNotNull { date ->
            val key = date.toString()
            val rows = cached[key].orEmpty()
            rows.firstOrNull { it.source == HistoricalSource.ARCHIVE_REFERENCE && it.completeDaily() }
                ?: rows.firstOrNull { it.source == HistoricalSource.ARCHIVE_REFERENCE && it.hasData }
                ?: rows.firstOrNull { it.source == HistoricalSource.RECENT_MODEL_ESTIMATE && it.hasData }
                ?: refs[key]
        }
    }

    // Called by the calibration worker while it owns the same archive gate.
    // Browsing never writes to the calibration tables; only the existing worker does.
    internal suspend fun cachedCalibrationReferences(city: City, start: LocalDate, end: LocalDate): List<ObservationBiasRecord> = withContext(io) {
        if (historyLocationExcluded(city.id) || !directory.isDirectory) return@withContext emptyList()
        val archived = read(city).days.filter { it.source == HistoricalSource.ARCHIVE_REFERENCE && it.date >= start.toString() && it.date <= end.toString() }
        if (archived.isEmpty()) return@withContext emptyList()
        val stored = biasDao.historyReferences(city.id, start.toEpochDay(), end.toEpochDay())
            .filter { validateHistoryValue(it.variable, it.value) != null }.map { it.targetDateEpochDay to it.variable }.toSet()
        archived.flatMap { day ->
            val date = LocalDate.parse(day.date)
            val fetchedAt = day.fetchedAtEpochMs?.let(Instant::ofEpochMilli) ?: return@flatMap emptyList()
            BiasVariable.entries.mapNotNull { variable ->
                val value = validateHistoryValue(variable.name, day.reference(variable.name))
                if (value == null || (date.toEpochDay() to variable.name) in stored) null
                else ObservationBiasRecord(city.id, variable, date, value, fetchedAt)
            }
        }
    }

    private suspend fun displayWithCalibration(city: City, store: HistoryStore, dates: List<LocalDate>): List<HistoricalDay> {
        val display = displayDays(store, dates, emptyList())
        val present = display.map { it.date }.toSet()
        val missing = dates.filter { it.toString() !in present }
        if (missing.isEmpty()) return display
        val refs = calibrationDays(biasDao.historyReferences(city.id, missing.first().toEpochDay(), missing.last().toEpochDay()))
        return displayDays(store, dates, refs)
    }

    suspend fun days(city: City, count: Int, allowNetwork: Boolean, boundToday: LocalDate? = null): List<HistoricalDay> = withContext(io) {
        if (historyLocationExcluded(city.id)) return@withContext emptyList()
        val current = today(city)
        val targetToday = boundToday ?: current
        val dates = historicalDates(targetToday, count).filter { it < current }
        if (dates.isEmpty()) return@withContext emptyList()
        // A stale UI (e.g. midnight before the next presentation tick) must not
        // fetch a shifted day window. Cache-only reads retain the exact dates.
        if (!allowNetwork || targetToday != current || !networkMonitor.isOnline())
            return@withContext displayWithCalibration(city, read(city), dates)
        val storageTicket = storageWrites.ticket(city.id)
        HistoricalRequestGate.archive(city.id) {
            var store = read(city)
            if (today(city) != targetToday || !networkMonitor.isOnline()) return@archive displayWithCalibration(city, store, dates)
            val zone = resolveZoneOrUtc(city.timezone).id
            // Cache positive and negative coverage per civil day, not per requested window.
            // Save each completed range before the next request, so cancellation does not discard it.
            for (range in historyRanges(missingHistoryDates(dates, store.archiveAttempts, clock.millis()))) {
                if (today(city) != targetToday) return@archive displayWithCalibration(city, store, dates)
                val now = clock.millis()
                // Include the next midnight for the last day's final precipitation hour.
                // parseHistory still accepts only the requested past dates.
                val response = (safeRequest { api.archive(city.latitude, city.longitude, range.first().toString(),
                    range.last().plusDays(1).toString(), ClimateArchiveApi.HISTORY_DAILY_VARS, timezone = zone,
                    hourly = "precipitation") } ?: safeRequest {
                    api.archive(city.latitude, city.longitude, range.first().toString(), range.last().toString(),
                        ClimateArchiveApi.HISTORY_DAILY_VARS, timezone = zone)
                })?.takeIf { validResponseZone(city, it) }
                val rows = response?.let { parseHistory(it, range, HistoricalSource.ARCHIVE_REFERENCE) }.orEmpty().map { it.copy(fetchedAtEpochMs = now) }
                val byDate = rows.associateBy { it.date }
                store = store.copy(days = mergeHistoricalDays(store.days, rows), archiveAttempts = store.archiveAttempts + range.associate { date ->
                    val key = date.toString()
                    key to HistoricalAttempt(now, when {
                        response == null -> HISTORY_FAILURE_TTL
                        byDate[key]?.completeDaily() == true -> HISTORY_COMPLETE_TTL
                        else -> HISTORY_PARTIAL_TTL
                    })
                })
                coroutineContext.ensureActive()
                safeRequest { storageWrites.persist(storageTicket) { write(city, store) } }
            }
            val archived = store.days.filter { it.source == HistoricalSource.ARCHIVE_REFERENCE }.map { it.date }.toSet()
            val missing = missingHistoryDates(dates.filter { it.toString() !in archived }, store.recentAttempts, clock.millis())
            for (range in historyRanges(missing)) {
                if (today(city) != targetToday) return@archive displayWithCalibration(city, store, dates)
                val now = clock.millis()
                val response = (safeRequest { api.recentHistory(city.latitude, city.longitude, range.first().toString(),
                    range.last().plusDays(1).toString(), timezone = zone, hourly = "precipitation") } ?: safeRequest {
                    api.recentHistory(city.latitude, city.longitude, range.first().toString(), range.last().toString(),
                        daily = ClimateArchiveApi.HISTORY_DAILY_VARS, timezone = zone)
                })?.takeIf { validResponseZone(city, it) }
                val rows = response?.let { parseHistory(it, range, HistoricalSource.RECENT_MODEL_ESTIMATE) }.orEmpty().map { it.copy(fetchedAtEpochMs = now) }
                store = store.copy(days = mergeHistoricalDays(store.days, rows), recentAttempts = store.recentAttempts + range.associate {
                    it.toString() to HistoricalAttempt(now, if (response == null) HISTORY_FAILURE_TTL else HISTORY_PARTIAL_TTL)
                })
                coroutineContext.ensureActive()
                safeRequest { storageWrites.persist(storageTicket) { write(city, store) } }
            }
            displayWithCalibration(city, store, dates)
        }
    }

    /** Explicit action only. Check durable Previous Runs coverage under the worker's gate. */
    suspend fun fetchArchived(city: City, models: List<WeatherModel>, days: Int) = withContext(io) {
        if (historyLocationExcluded(city.id) || models.isEmpty() || !networkMonitor.isOnline()) return@withContext
        val storageTicket = storageWrites.ticket(city.id)
        val current = today(city)
        val count = days.coerceIn(1, 30)
        val dates = (count downTo 1).map { current.minusDays(it.toLong()) }
        // Same place as the calibration worker: a station-based history never gets city-point forecasts.
        val forecastCells = bootstrap.fillMissing(calibrationPoints.stored(city).site(city), models, current, dates) {
            val zone = resolveZoneOrUtc(city.timezone)
            biasDao.historyForecastsAllLeads(city.id, dates.first().toEpochDay(), dates.last().toEpochDay())
                .mapNotNull { row ->
                    val model = WeatherModel.entries.firstOrNull { it.name == row.modelKey } ?: return@mapNotNull null
                    val variable = BiasVariable.entries.firstOrNull { it.name == row.variable } ?: return@mapNotNull null
                    val date = LocalDate.ofEpochDay(row.targetDateEpochDay)
                    val issued = java.time.Instant.ofEpochMilli(row.issuedAtEpochMs).atZone(zone).toLocalDate()
                    if (row.leadDay !in 1..7 || issued != date.minusDays(row.leadDay.toLong()) || (row.sourceApiKey != null && !model.matchesApiKey(row.sourceApiKey)) ||
                        validateHistoryValue(row.variable, row.value) == null) return@mapNotNull null
                    HistoricalForecastCell(model, date, variable, row.leadDay)
                }.toSet()
        }
        if (forecastCells.isEmpty()) return@withContext
        val variablesByDate = forecastCells.groupBy { it.date }.mapValues { (_, rows) -> rows.map { it.variable }.toSet() }
        HistoricalRequestGate.archive(city.id) {
            if (!networkMonitor.isOnline()) return@archive
            var store = read(city)
            val references = calibrationDays(biasDao.historyReferences(city.id, dates.first().toEpochDay(), dates.last().toEpochDay())).associateBy { it.date }
            val archive = store.days.filter { it.source == HistoricalSource.ARCHIVE_REFERENCE }.associateBy { it.date }
            val missing = dates.filter { date ->
                val key = date.toString()
                val row = archive[key]
                val ref = references[key]
                variablesByDate[date].orEmpty().any { row?.reference(it.name) == null && ref?.reference(it.name) == null } &&
                    store.archiveAttempts[key]?.fresh(clock.millis()) != true && store.verificationAttempts[key]?.fresh(clock.millis()) != true
            }
            for (range in historyRanges(missing)) {
                val now = clock.millis()
                val response = safeRequest { api.archive(city.latitude, city.longitude, range.first().toString(), range.last().toString(),
                    ClimateArchiveApi.BIAS_DAILY_VARS, timezone = resolveZoneOrUtc(city.timezone).id) }?.takeIf { validResponseZone(city, it) }
                val rows = response?.let { parseHistory(it, range, HistoricalSource.ARCHIVE_REFERENCE) }.orEmpty().map { it.copy(fetchedAtEpochMs = now) }
                store = store.copy(days = mergeHistoricalDays(store.days, rows), verificationAttempts = store.verificationAttempts + range.associate {
                    it.toString() to HistoricalAttempt(now, if (response == null) HISTORY_FAILURE_TTL else HISTORY_PARTIAL_TTL)
                })
                coroutineContext.ensureActive()
                safeRequest { storageWrites.persist(storageTicket) { write(city, store) } }
            }
        }
    }

    private fun validateHistoryValue(variable: String, value: Double?): Double? = when (variable) {
        "TEMPERATURE" -> ForecastPhysicalLimits.temperature(value)
        "PRECIPITATION" -> ForecastPhysicalLimits.precipitation(value)
        "WIND_SPEED" -> ForecastPhysicalLimits.wind(value)
        else -> null
    }

    internal data class ReferenceValue(val value: Double, val source: HistoricalSource, val fetchedAt: Long?)
    internal data class ReportContext(val city: City, val date: LocalDate, val current: LocalDate,
        val reference: HistoricalDay?, val references: Map<Pair<Long, String>, ReferenceValue>,
        val snapshots: List<HistoricalSnapshot>, val zone: java.time.ZoneId, val station: String? = null)

    /** Local common input for the lifetime of a popup; lead changes do not reload snapshots or references. */
    internal suspend fun prepareReport(city: City, date: LocalDate, reference: HistoricalDay?): ReportContext = withContext(io) {
        val current = today(city)
        val zone = resolveZoneOrUtc(city.timezone)
        if (historyLocationExcluded(city.id) || date >= current) return@withContext ReportContext(city, date, current, null, emptyMap(), emptyList(), zone)
        val first = current.minusDays(30).toEpochDay(); val last = current.minusDays(1).toEpochDay()
        val refs = mutableMapOf<Pair<Long, String>, ReferenceValue>()
        val station = calibrationPoints.stored(city).station
        for (row in biasDao.historyReferences(city.id, first, last)) {
            val source = if (station != null && row.variable == BiasVariable.TEMPERATURE.name) HistoricalSource.STATION_OBSERVATION
                else HistoricalSource.CALIBRATION_REFERENCE
            validateHistoryValue(row.variable, row.value)?.let { refs[row.targetDateEpochDay to row.variable] = ReferenceValue(it, source, row.fetchedAtEpochMs) }
        }
        // Match the existing precedence: historical archive over calibration, never a provisional estimate.
        // With a station, forecasts and references are both read at the station: the city-point archive must not replace them.
        if (station == null) for (day in mergeHistoricalDays(read(city).days, listOfNotNull(reference)).filter { it.source == HistoricalSource.ARCHIVE_REFERENCE }) {
            val target = LocalDate.parse(day.date).toEpochDay()
            if (target !in first..last) continue
            for (variable in BiasVariable.entries) {
                val value = validateHistoryValue(variable.name, day.reference(variable.name)) ?: continue
                refs[target to variable.name] = ReferenceValue(value, day.source, day.fetchedAtEpochMs)
            }
        }
        val snapshots = evolutionDao.verificationSnapshots(city.id, date.toEpochDay(), date.atStartOfDay(zone).toInstant().toEpochMilli())
            .filter { it.value.isFinite() }.map { HistoricalSnapshot(it.modelKey, it.variable, date.toString(), it.snapshotAtEpochMs, it.value, it.sourceApiKey) }
        ReportContext(city, date, current, reference, refs, snapshots, zone, station?.icao)
    }

    internal suspend fun report(context: ReportContext, lead: Int): HistoricalDayReport = withContext(io) {
        val (city, date, current, reference, refs, snapshots, zone) = context
        if (historyLocationExcluded(city.id) || date >= current) return@withContext HistoricalDayReport(date.toString(), null, emptyList(), emptyList(), emptyList(), emptyList(), lead)
        val first = current.minusDays(30).toEpochDay(); val last = current.minusDays(1).toEpochDay()
        val pairs = linkedMapOf<Triple<String, String, String>, HistoricalPair>()
        for (row in biasDao.historyForecasts(city.id, first, last, lead.coerceIn(1, 7))) {
            val target = LocalDate.ofEpochDay(row.targetDateEpochDay)
            val issued = Instant.ofEpochMilli(row.issuedAtEpochMs).atZone(zone).toLocalDate()
            val model = WeatherModel.entries.firstOrNull { it.name == row.modelKey } ?: continue
            if (issued != target.minusDays(row.leadDay.toLong()) || (row.sourceApiKey != null && !model.matchesApiKey(row.sourceApiKey))) continue
            val predicted = validateHistoryValue(row.variable, row.value) ?: continue
            val key = Triple(model.name, row.variable, target.toString())
            if (pairs[key]?.let { it.issuedAtEpochMs >= row.issuedAtEpochMs } == true) continue
            val ref = refs[row.targetDateEpochDay to row.variable]
            pairs[key] = HistoricalPair(model.name, row.variable, target.toString(), row.leadDay, predicted, ref?.value,
                row.issuedAtEpochMs, row.sourceApiKey, ref?.source, ref?.fetchedAt)
        }
        val rows = pairs.values.toList()
        val (week, month) = historicalAccuracies(rows, current, lead, unique = true)
        HistoricalDayReport(date.toString(), reference, rows.filter { it.date == date.toString() }, snapshots,
            week, month, lead, timezone = zone.id, locality = city.name, referenceStation = context.station)
    }

    private fun validResponseZone(city: City, response: ArchiveResponseDto): Boolean {
        val expected = resolveZoneOrUtc(city.timezone)
        val actual = com.meteocompare.app.core.util.validZoneOrNull(response.timezone) ?: return false
        return expected.rules == actual.rules
    }

    /** Local export only, no read-through network and no current-location storage. */
    suspend fun cachedExport(city: City): kotlinx.serialization.json.JsonElement? = withContext(io) {
        if (historyLocationExcluded(city.id)) return@withContext null
        val store = read(city)
        val dates = historicalDates(today(city), 5)
        val days = displayDays(store, dates, emptyList())
        val cached = HistoricalCache(dates.last().toString(), dates.size, days.maxOfOrNull { it.fetchedAtEpochMs ?: 0L } ?: 0L, days)
        if (days.isEmpty()) return@withContext null
        exportJson.encodeToJsonElement(HistoricalCache.serializer(), cached)
    }

    private suspend fun <T> safeRequest(block: suspend () -> T): T? = try { block() } catch (cancelled: CancellationException) { throw cancelled } catch (error: Exception) {
        android.util.Log.w("MeteoCompare/History", "Historical data unavailable", error)
        null
    }

    companion object {
        // Preserve the export format without allocating a new Json instance per export.
        private val cacheLock = Any()
        private val exportJson by lazy { Json { encodeDefaults = true } }

        private fun digest(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray()).joinToString("") { "%02x".format(it) }
        internal fun historyLocationExcluded(cityId: String) = CurrentLocationStore.isCurrentCity(cityId) || cityId == CurrentLocationStore.WIDGET_CITY_ID
        private val cacheFilePattern = Regex("[0-9a-f]{64}-[0-9a-f]{64}(-store|-verification)?\\.json")
        private fun cacheBases(directory: File): List<File> = directory.listFiles().orEmpty()
            .map { File(directory, it.name.removeSuffix(".bak").removeSuffix(".new")) }
            .filter { it.name.matches(cacheFilePattern) }
            .distinct()

        private fun enforceFileBudget(directory: File, now: Long) {
            val entries = cacheBases(directory).map { base ->
                val variants = listOf(base, File(base.path + ".bak"), File(base.path + ".new")).filter(File::isFile)
                StorageRetention.CacheEntry(base.name, variants.maxOfOrNull { it.lastModified() }, variants.sumOf { it.length() })
            }
            StorageRetention.evictions(entries, now, StorageRetention.HISTORY_DAYS + 1,
                StorageRetention.HISTORY_FILE_COUNT, StorageRetention.LOCAL_CACHE_BYTES)
                .forEach { AtomicFile(File(directory, it)).delete() }
        }

        /** Prune dates even when the user has not reopened history. No network and no TTL refresh. */
        internal fun pruneCacheFiles(context: Context, json: Json, cities: List<City>, now: Long) = synchronized(cacheLock) {
            val directory = File(context.cacheDir, "weather-history-v1")
            val active = cities.filterNot { historyLocationExcluded(it.id) }.associateBy { digest(it.id) }
            for (base in cacheBases(directory)) {
                val city = active[base.name.substringBefore('-')]
                val atomic = AtomicFile(base)
                if (city == null) { atomic.delete(); continue }
                val today = Instant.ofEpochMilli(now).atZone(resolveZoneOrUtc(city.timezone)).toLocalDate()
                val first = today.minusDays(StorageRetention.HISTORY_DAYS).toString()
                // A timezone not yet resolved by geocoding can differ from the forecast timezone.
                // Keep one civil-day margin in that case, as writes enforce the exact local window.
                val lower = if (city.timezone == null) today.minusDays(StorageRetention.HISTORY_DAYS + 1).toString() else first
                val upper = if (city.timezone == null) today.plusDays(1).toString() else today.toString()
                fun within(date: String) = date >= lower && date < upper
                val raw = try {
                    atomic.readFully().decodeToString()
                } catch (missing: java.io.FileNotFoundException) {
                    // A sidecar may be all that remains after an interrupted first write.
                    // Do not discard an existing cache on a transient read error.
                    if (base.exists() || File(base.path + ".bak").exists()) throw missing
                    atomic.delete()
                    continue
                }
                val trimmed = if (base.name.endsWith("-store.json")) {
                    val old = runCatching { json.decodeFromString(HistoryStore.serializer(), raw) }.getOrNull()
                    if (old == null) { atomic.delete(); continue }
                    val new = old.copy(days = old.days.filter { within(it.date) },
                        archiveAttempts = old.archiveAttempts.filterKeys(::within),
                        recentAttempts = old.recentAttempts.filterKeys(::within),
                        verificationAttempts = old.verificationAttempts.filterKeys(::within))
                    if (new.copy(displaySchemaVersion = 1) == HistoryStore()) { atomic.delete(); continue }
                    if (new == old) continue
                    json.encodeToString(HistoryStore.serializer(), new)
                } else {
                    val old = runCatching { json.decodeFromString(HistoricalCache.serializer(), raw) }.getOrNull()
                    if (old == null) { atomic.delete(); continue }
                    val new = old.copy(days = old.days.filter { within(it.date) })
                    if (new.days.isEmpty()) { atomic.delete(); continue }
                    if (new == old) continue
                    json.encodeToString(HistoricalCache.serializer(), new)
                }
                val stream = atomic.startWrite()
                try {
                    stream.write(trimmed.encodeToByteArray())
                    atomic.finishWrite(stream)
                } catch (error: Exception) {
                    atomic.failWrite(stream)
                    throw error
                }
            }
            enforceFileBudget(directory, now)
        }

        internal fun clearCityCache(context: Context, cityId: String) {
            synchronized(cacheLock) {
                val prefix = digest(cityId) + "-"
                cacheBases(File(context.cacheDir, "weather-history-v1")).filter { it.name.startsWith(prefix) }.forEach { AtomicFile(it).delete() }
            }
        }
    }
}
