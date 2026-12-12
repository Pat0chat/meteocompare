package com.meteocompare.app.domain.model

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class HistoricalRequestGateTest {
    @Test fun `waiter rechecks data rather than launching a duplicate request`() = runTest {
        var calls = 0
        var cached = false
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        suspend fun load() = HistoricalRequestGate.archive("gate-city") {
            if (!cached) { calls++; started.complete(Unit); release.await(); cached = true }
        }
        val first = launch { load() }
        started.await()
        val second = launch { load() }
        runCurrent()
        assertEquals(1, calls)
        release.complete(Unit)
        first.join(); second.join()
        assertEquals(1, calls)
    }

    @Test fun `cancellation of owner releases lock and cancellation of waiter does not start work`() = runTest {
        val started = CompletableDeferred<Unit>()
        val never = CompletableDeferred<Unit>()
        var calls = 0
        val owner = launch { HistoricalRequestGate.previous("cancel-city") { calls++; started.complete(Unit); never.await() } }
        started.await()
        val waiter = launch { HistoricalRequestGate.previous("cancel-city") { calls++ } }
        runCurrent()
        waiter.cancelAndJoin()
        assertEquals(1, calls)
        owner.cancelAndJoin()
        val next = async { HistoricalRequestGate.previous("cancel-city") { ++calls } }
        assertEquals(2, next.await())
    }

    @Test fun `archive and previous runs use independent gates`() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val owner = launch { HistoricalRequestGate.archive("parallel-city") { started.complete(Unit); release.await() } }
        started.await()
        val other = async { HistoricalRequestGate.previous("parallel-city") { 42 } }
        assertEquals(42, other.await())
        release.complete(Unit); owner.join()
    }
}
