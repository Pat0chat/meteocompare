package com.meteocompare.app.core.network

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NetworkAvailabilityTest {
    @Test fun temporaryLossAndValidationChangesDoNotEmitReconnect() = runTest {
        val raw = MutableStateFlow(NetworkAvailability.VALIDATED)
        val states = mutableListOf<Boolean>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { raw.stabilizedOnline().collect { states.add(it) } }
        runCurrent()
        raw.value = NetworkAvailability.UNAVAILABLE
        runCurrent()
        advanceTimeBy(1_500)
        raw.value = NetworkAvailability.UNKNOWN
        runCurrent()
        raw.value = NetworkAvailability.UNVALIDATED
        runCurrent()
        raw.value = NetworkAvailability.VALIDATED
        runCurrent()
        advanceTimeBy(5_000)
        assertEquals(listOf(true), states)
    }

    @Test fun sustainedLossEmitsOnceAndRecoveryIsImmediate() = runTest {
        val raw = MutableStateFlow(NetworkAvailability.VALIDATED)
        val states = mutableListOf<Boolean>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { raw.stabilizedOnline().collect { states.add(it) } }
        runCurrent()
        raw.value = NetworkAvailability.UNAVAILABLE
        runCurrent()
        advanceTimeBy(OFFLINE_GRACE_MS - 1)
        assertEquals(listOf(true), states)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(true, false), states)
        raw.value = NetworkAvailability.UNKNOWN
        runCurrent()
        assertEquals(listOf(true, false), states)
        raw.value = NetworkAvailability.UNVALIDATED
        runCurrent()
        assertEquals(listOf(true, false, true), states)
        raw.value = NetworkAvailability.VALIDATED
        runCurrent()
        assertEquals(listOf(true, false, true), states)
    }

    @Test fun initialOfflineAlsoUsesGracePeriod() = runTest {
        val raw = MutableStateFlow(NetworkAvailability.UNAVAILABLE)
        val states = mutableListOf<Boolean>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { raw.stabilizedOnline().collect { states.add(it) } }
        runCurrent()
        assertTrue(states.isEmpty())
        advanceTimeBy(OFFLINE_GRACE_MS)
        runCurrent()
        assertEquals(listOf(false), states)
    }

    @Test fun lateLossAndCapabilitiesFromPreviousNetworkAreIgnored() {
        val tracker = DefaultNetworkTracker<String>()
        assertEquals(NetworkAvailability.VALIDATED, tracker.snapshot("wifi", NetworkAvailability.VALIDATED))
        assertEquals(NetworkAvailability.UNKNOWN, tracker.available("mobile"))
        assertNull(tracker.lost("wifi"))
        assertNull(tracker.capabilities("wifi", NetworkAvailability.UNAVAILABLE))
        assertEquals(NetworkAvailability.UNVALIDATED, tracker.capabilities("mobile", NetworkAvailability.UNVALIDATED))
        assertNull(tracker.available("mobile"))
        assertEquals(NetworkAvailability.UNAVAILABLE, tracker.lost("mobile"))
        assertNull(tracker.lost("mobile"))
    }
}
