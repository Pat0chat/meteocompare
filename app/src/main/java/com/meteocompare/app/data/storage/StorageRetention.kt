package com.meteocompare.app.data.storage

import java.time.Instant
import java.time.ZoneOffset

internal object StorageRetention {
    const val DAY_MS = 86_400_000L
    const val FORECAST_DAYS = 7L
    const val CALIBRATION_DAYS = 35L
    const val EVOLUTION_DAYS = 12L
    const val HISTORY_DAYS = 30L
    const val UV_DAYS = 7L
    const val MARINE_DAYS = 7L
    const val VIGILANCE_DAYS = 2L
    const val LOCAL_CACHE_BYTES = 8L * 1024 * 1024
    const val LOCATION_CACHE_COUNT = 128
    const val VIGILANCE_CACHE_COUNT = 256
    const val HISTORY_FILE_COUNT = 64
    const val COMPACT_MIN_BYTES = 10L * 1024 * 1024

    fun cutoff(now: Long, days: Long) = now - days * DAY_MS
    fun biasCutoff(now: Long) = Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).toLocalDate()
        .minusDays(CALIBRATION_DAYS).toEpochDay()

    data class CacheEntry(val key: String, val timestamp: Long?, val bytes: Long, val used: Boolean = true)

    /** Evict invalid/unused/expired first, then oldest to fit both budgets. */
    fun evictions(entries: List<CacheEntry>, now: Long, days: Long, count: Int, bytes: Long): Set<String> {
        val remove = linkedSetOf<String>()
        val valid = entries.filter { entry ->
            val keep = entry.used && entry.timestamp != null && entry.timestamp >= cutoff(now, days)
            if (!keep) remove.add(entry.key)
            keep
        }.sortedWith(compareByDescending<CacheEntry> { it.timestamp }.thenBy { it.key })
        var retainedBytes = 0L
        var retainedCount = 0
        for (entry in valid) {
            if (retainedCount >= count || entry.bytes > bytes - retainedBytes) remove.add(entry.key)
            else { retainedCount++; retainedBytes += entry.bytes }
        }
        return remove
    }

    fun shouldCompact(pageCount: Long, freePages: Long, pageSize: Long, availableBytes: Long): Boolean {
        if (pageCount <= 0 || freePages <= 0 || freePages > pageCount || pageSize <= 0) return false
        val size = pageCount * pageSize
        val free = freePages * pageSize
        return free >= COMPACT_MIN_BYTES && freePages.toDouble() / pageCount >= .30 &&
            availableBytes >= 2 * size + COMPACT_MIN_BYTES
    }
}
