package com.meteocompare.app.data.storage

import com.meteocompare.app.domain.model.StorageWriteGate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class StorageWriteGateTest {
    @Test fun deletingAndReaddingRejectsTheOldRequestButNotAnotherCity() = runTest {
        val gate = StorageWriteGate()
        gate.exclusive { reconcile(setOf("Paris", "Lyon")) }
        val old = gate.ticket("Paris")
        val other = gate.ticket("Lyon")
        gate.exclusive { exclude("Paris") }
        assertFalse(gate.persist(old) { error("deleted city must not write") })
        val deleted = gate.ticket("Paris")
        gate.exclusive { include("Paris") }
        assertFalse(gate.persist(old) { error("old generation must not write") })
        assertFalse(gate.persist(deleted) { error("request while removed must not write") })
        assertTrue(gate.persist(other) {})
        assertTrue(gate.persist(gate.ticket("Paris")) {})
    }

    @Test fun strictRosterRejectsOrphansWithoutDiscardingActiveStartupTickets() = runTest {
        val gate = StorageWriteGate()
        val keep = gate.ticket("keep")
        val orphan = gate.ticket("orphan")
        gate.exclusive { reconcile(setOf("keep")) }
        assertTrue(gate.persist(keep) {})
        assertFalse(gate.persist(orphan) { error("orphan must not write") })
        gate.exclusive { exclude("keep") }
        gate.exclusive { reconcile(setOf("keep")) }
        assertFalse(gate.persist(keep) { error("prior membership must not write") })
    }

    @Test fun deletionSerializesWithWriteAndWaitingCancellationDoesNotPoisonGate() = runTest {
        val gate = StorageWriteGate()
        gate.exclusive { reconcile(setOf("city")) }
        val ticket = gate.ticket("city")
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val writer = async {
            gate.persist(ticket) { entered.complete(Unit); release.await() }
        }
        entered.await()
        val cancelled = launch { gate.persist(ticket) { error("cancelled waiter") } }
        cancelled.cancelAndJoin()
        val deletion = async { gate.exclusive { exclude("city") } }
        assertFalse(deletion.isCompleted)
        release.complete(Unit)
        assertTrue(writer.await())
        deletion.await()
        assertFalse(gate.persist(ticket) { error("late writer") })
    }

    @Test fun explicitRemovalBeforeInitialRosterIsSafe() = runTest {
        val gate = StorageWriteGate()
        val initial = gate.ticket("city")
        gate.exclusive { exclude("city") }
        assertFalse(gate.persist(initial) {})
        gate.exclusive { include("city") }
        assertFalse(gate.persist(initial) {})
        assertTrue(gate.persist(gate.ticket("city")) {})
    }
}
