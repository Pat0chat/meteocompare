package com.meteocompare.app.data.storage

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class StorageRetentionTest {
    private val now = Instant.parse("2026-12-12T12:00:00Z").toEpochMilli()
    private val day = StorageRetention.DAY_MS

    @Test fun retentionBoundariesAreInclusive() {
        val entries = listOf(
            StorageRetention.CacheEntry("boundary", now - 7 * day, 100),
            StorageRetention.CacheEntry("old", now - 7 * day - 1, 100),
            StorageRetention.CacheEntry("unused", now, 100, used = false),
            StorageRetention.CacheEntry("invalid", null, 100),
            StorageRetention.CacheEntry("fresh", now, 100)
        )
        assertEquals(setOf("old", "unused", "invalid"), StorageRetention.evictions(entries, now, 7, 10, 1000))
        assertEquals(35L, (now / day) - StorageRetention.biasCutoff(now))
    }

    @Test fun bothBudgetsApplyAndOversizeDoesNotDisplaceSmallerItems() {
        val entries = listOf(
            StorageRetention.CacheEntry("oversize", now, 1001),
            StorageRetention.CacheEntry("recent", now - 1, 400),
            StorageRetention.CacheEntry("middle", now - 2, 400),
            StorageRetention.CacheEntry("old", now - 3, 300)
        )
        assertEquals(setOf("oversize", "old"), StorageRetention.evictions(entries, now, 7, 5, 1000))
        assertEquals(setOf("oversize", "middle", "old"), StorageRetention.evictions(entries, now, 7, 1, 1000))
    }

    @Test fun compactionRequiresEnoughFreePagesAndScratchSpace() {
        val page = 4096L
        assertFalse(StorageRetention.shouldCompact(100, 90, page, Long.MAX_VALUE))
        assertFalse(StorageRetention.shouldCompact(20_000, 5999, page, Long.MAX_VALUE))
        assertFalse(StorageRetention.shouldCompact(20_000, 6000, page, 1024))
        assertTrue(StorageRetention.shouldCompact(20_000, 6000, page, Long.MAX_VALUE))
        assertFalse(StorageRetention.shouldCompact(0, 0, page, Long.MAX_VALUE))
        assertFalse(StorageRetention.shouldCompact(20, 21, page, Long.MAX_VALUE))
    }

    @Test fun tenYearsOfCacheChurnRemainBounded() {
        val entries = linkedMapOf<String, StorageRetention.CacheEntry>()
        repeat(3653) { index ->
            val timestamp = now + index * day
            repeat(3) { variant ->
                val key = "city-$index-$variant"
                entries[key] = StorageRetention.CacheEntry(key, timestamp, 1000)
            }
            StorageRetention.evictions(entries.values.toList(), timestamp, 7, 12, 10_000).forEach { entries.remove(it) }
            assertTrue(entries.size <= 10)
            assertTrue(entries.values.all { timestamp - checkNotNull(it.timestamp) <= 7 * day })
        }
    }
}
