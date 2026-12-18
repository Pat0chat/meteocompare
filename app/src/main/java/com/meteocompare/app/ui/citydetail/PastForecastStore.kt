package com.meteocompare.app.ui.citydetail

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import com.meteocompare.app.data.repository.HistoricalWeatherRepository
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.storageWrites
import com.meteocompare.app.domain.util.DailyThermalAnomalies
import java.io.File
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Local, private, versioned storage. No repository fetch or WorkManager task. */
internal object PastForecastStore {
    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val filePattern = Regex("[a-f0-9]{64}\\.json")
    @Serializable
    private data class Archive(
        val cityId: String, val latitude: Double, val longitude: Double, val zoneId: String,
        val rows: List<PastForecastSnapshot> = emptyList()
    ) {
        fun matches(city: City, zone: ZoneId) = city.id == cityId && city.latitude == latitude &&
            city.longitude == longitude && zone.id == zoneId
    }

    private fun directory(context: Context) = File(context.noBackupFilesDir, "daily-consensus-v1")
    private fun file(context: Context, cityId: String): File {
        val name = MessageDigest.getInstance("SHA-256").digest(cityId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(directory(context), "$name.json")
    }
    private fun cityZone(city: City): ZoneId? = city.timezone?.let { runCatching { ZoneId.of(it) }.getOrNull() }
    private fun bases(context: Context) = directory(context).listFiles().orEmpty()
        .map { File(it.parentFile, it.name.removeSuffix(".bak").removeSuffix(".new")) }
        .filter { it.name.matches(filePattern) }.distinct()
    private fun read(base: File, strict: Boolean = false): Archive? = try {
        // Bound before parsing, including recovery files. AtomicFile restores the prior complete write.
        val variants = listOf(base, File(base.path + ".bak"))
        if (variants.any { it.length() > PastForecastPolicy.MAX_CITY_BYTES }) {
            if (strict) throw java.io.IOException("Daily consensus archive exceeds its size limit")
            null
        } else json.decodeFromString(Archive.serializer(), AtomicFile(base).readFully().decodeToString())
    } catch (e: java.io.FileNotFoundException) {
        if (base.exists() || File(base.path + ".bak").exists()) throw e
        null
    } catch (e: java.io.IOException) {
        throw e // never replace a potentially valid archive on a transient I/O failure
    } catch (e: Exception) {
        Log.w("MeteoCompare/PastForecast", "Invalid local archive", e)
        if (strict) throw java.io.IOException("Invalid local consensus archive", e)
        null
    }
    private fun write(base: File, archive: Archive, today: LocalDate) {
        var rows = archive.rows
        var bytes = json.encodeToString(Archive.serializer(), archive).encodeToByteArray()
        // Prefer visible past dates and today's frozen snapshot over distant future targets.
        while (bytes.size > PastForecastPolicy.MAX_CITY_BYTES && rows.isNotEmpty()) {
            val evict = rows.lastOrNull { it.point.date!! > today } ?: rows.first()
            rows = rows - evict
            bytes = json.encodeToString(Archive.serializer(), archive.copy(rows = rows)).encodeToByteArray()
        }
        if (rows.isEmpty()) { AtomicFile(base).delete(); return }
        base.parentFile?.mkdirs()
        val atomic = AtomicFile(base)
        val stream = atomic.startWrite()
        try { stream.write(bytes); atomic.finishWrite(stream) }
        catch (e: Exception) { atomic.failWrite(stream); throw e }
    }
    private fun enforceBudget(context: Context) {
        bases(context).sortedByDescending { base ->
            maxOf(base.lastModified(), File(base.path + ".bak").lastModified(), File(base.path + ".new").lastModified())
        }.drop(PastForecastPolicy.MAX_CITIES).forEach { AtomicFile(it).delete() }
    }

    suspend fun record(context: Context, city: City, fetchedAt: Instant?, calculatedAt: Instant,
                       points: List<SimplifiedTimelinePoint>, anomalies: Map<LocalDate, DailyThermalAnomalies>,
                       ranges: Map<LocalDate, DailyThermalRanges>, clock: Clock = Clock.systemUTC()) = withContext(Dispatchers.IO) {
        if (fetchedAt == null || HistoricalWeatherRepository.historyLocationExcluded(city.id)) return@withContext
        val zone = cityZone(city) ?: return@withContext // do not guess an unknown local timezone
        val ticket = storageWrites.ticket(city.id)
        storageWrites.persist(ticket) {
            synchronized(lock) {
                val now = clock.instant()
                val today = now.atZone(zone).toLocalDate()
                // Reject computations spanning a date rollover, stale cached batches and future clocks.
                if (!PastForecastPolicy.captureAllowed(fetchedAt, calculatedAt, now, zone)) return@synchronized
                val base = file(context, city.id)
                val old = read(base)?.takeIf { it.matches(city, zone) }
                val candidates = points.mapNotNull { point ->
                    val date = point.date ?: return@mapNotNull null
                    if (date <= today || date > today.plusDays(PastForecastPolicy.FUTURE_DAYS.toLong())) return@mapNotNull null
                    PastForecastSnapshot(now.toEpochMilli(), fetchedAt.toEpochMilli(), point,
                        anomalies[date], ranges[date]).takeIf { snapshot ->
                        // One invalid floating value must not prevent saving the other dates.
                        runCatching { json.encodeToString(PastForecastSnapshot.serializer(), snapshot) }.isSuccess
                    }
                }
                val rows = PastForecastPolicy.merge(old?.rows.orEmpty(), candidates, now, zone)
                if (rows != old?.rows.orEmpty()) {
                    write(base, Archive(city.id, city.latitude, city.longitude, zone.id, rows), today)
                    enforceBudget(context)
                }
            }
        }
        Unit
    }

    suspend fun days(context: Context, city: City, today: LocalDate, count: Int): List<PastForecastSnapshot> = withContext(Dispatchers.IO) {
        if (HistoricalWeatherRepository.historyLocationExcluded(city.id)) return@withContext emptyList()
        val zone = cityZone(city) ?: return@withContext emptyList()
        synchronized(lock) {
            // No fallback to a different city, timezone, forecast date or historical weather.
            val archive = read(file(context, city.id), strict = true)?.takeIf { it.matches(city, zone) } ?: return@synchronized emptyList()
            val requested = com.meteocompare.app.domain.model.historicalDates(today, count).toSet()
            PastForecastPolicy.trim(archive.rows, today, zone).filter { it.point.date in requested }
        }
    }

    /** Called under StorageWriteGate by the existing maintenance and deletion paths. */
    fun clearCity(context: Context, cityId: String) = synchronized(lock) { AtomicFile(file(context, cityId)).delete() }
    fun prune(context: Context, cities: List<City>, now: Instant) = synchronized(lock) {
        val active = cities.filterNot { HistoricalWeatherRepository.historyLocationExcluded(it.id) }.associateBy { it.id }
        for (base in bases(context)) {
            val archive = read(base)
            val city = archive?.let { active[it.cityId] }
            val zone = archive?.let { runCatching { ZoneId.of(it.zoneId) }.getOrNull() }
            if (archive == null || city == null || zone == null || base != file(context, city.id) ||
                !archive.matches(city, zone) || (cityZone(city)?.let { it != zone } == true)) {
                AtomicFile(base).delete(); continue
            }
            val today = now.atZone(zone).toLocalDate()
            val rows = PastForecastPolicy.trim(archive.rows, today, zone)
            if (rows.isEmpty()) AtomicFile(base).delete()
            else if (rows != archive.rows) write(base, archive.copy(rows = rows), today)
        }
        enforceBudget(context)
    }
}
