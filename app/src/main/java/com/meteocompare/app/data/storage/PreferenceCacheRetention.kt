package com.meteocompare.app.data.storage

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** A conservative UTF-16 size budget; serialized UTF-8 can use up to 3 bytes per code unit. */
internal fun cacheBytes(key: String, value: String): Long = 3L * (key.length + value.length) + 128L

internal fun cacheEvictions(values: Map<String, String>, json: Json, timestampField: String,
                            now: Long, days: Long, limit: Int, maintenance: Boolean,
                            isUsed: (String) -> Boolean = { true }): Set<String> {
    if (!maintenance && values.size <= limit && values.entries.sumOf { cacheBytes(it.key, it.value) } <= StorageRetention.LOCAL_CACHE_BYTES) return emptySet()
    return StorageRetention.evictions(values.map { (key, value) ->
        val timestamp = runCatching { json.parseToJsonElement(value).jsonObject[timestampField]?.jsonPrimitive?.longOrNull }.getOrNull()
        StorageRetention.CacheEntry(key, timestamp, cacheBytes(key, value), isUsed(key))
    }, now, days, limit, StorageRetention.LOCAL_CACHE_BYTES)
}

internal fun MutablePreferences.pruneCache(prefix: String, json: Json, timestampField: String,
    now: Long, days: Long, limit: Int, maintenance: Boolean, isUsed: (String) -> Boolean = { true }) {
    val values = asMap().entries.mapNotNull { (key, value) ->
        if (key.name.startsWith(prefix) && value is String) key.name to value else null
    }.toMap()
    cacheEvictions(values, json, timestampField, now, days, limit, maintenance, isUsed)
        .forEach { remove(stringPreferencesKey(it)) }
}
