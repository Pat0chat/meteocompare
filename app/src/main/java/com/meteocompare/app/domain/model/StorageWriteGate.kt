package com.meteocompare.app.domain.model

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Serializes durable cache mutations, never network requests. Membership changes
 * invalidate outstanding tickets for that city, including delete/re-add. Once the
 * roster is loaded, only active IDs are kept; no unbounded tombstone registry. */
internal class StorageWriteGate {
    private data class State(val known: Boolean = false, val versions: Map<String, Long> = emptyMap())
    internal data class Ticket(val cityId: String, val generation: Long)
    private val lock = Mutex()
    private var nextGeneration = 0L
    @Volatile private var state = State()

    private fun version(cityId: String, value: State = state): Long =
        value.versions[cityId] ?: if (value.known) -1L else 0L
    suspend fun ticket(cityId: String): Ticket = lock.withLock { Ticket(cityId, version(cityId)) }

    suspend fun persist(ticket: Ticket, block: suspend () -> Unit): Boolean = lock.withLock {
        if (ticket.generation < 0 || ticket.generation != version(ticket.cityId)) return@withLock false
        block()
        true
    }

    suspend fun exclusive(block: suspend StorageWriteGate.() -> Unit) = lock.withLock { block() }

    // Called only inside exclusive after a strict successful preferences read.
    fun reconcile(ids: Set<String>) {
        val old = state
        if (old.known && old.versions.keys == ids) return
        state = State(true, ids.associateWith { id ->
            val previous = version(id, old)
            if (previous >= 0) previous else ++nextGeneration
        })
    }

    fun include(cityId: String) {
        val old = state
        if (old.versions[cityId]?.let { it >= 0 } == true) return
        state = old.copy(versions = old.versions + (cityId to ++nextGeneration))
    }

    fun exclude(cityId: String) {
        val old = state
        state = old.copy(versions = if (old.known) old.versions - cityId else old.versions + (cityId to -1L))
    }

    fun isUnused(cityId: String): Boolean = state.versions[cityId]?.let { it < 0 } ?: true
}

internal val storageWrites = StorageWriteGate()
