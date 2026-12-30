package com.yin.podsdroid

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class HeadsetSelectionTest {
    private val multiple = linkedSetOf("old", "active")

    @Test fun automaticRetryCannotReplaceManualConnection() = runBlocking {
        val selection = HeadsetSelection(this)
        val response = CompletableDeferred<Unit>()
        val attempts = mutableListOf<String>()
        selection.select(multiple, null, true, { error("unexpected direct") }) {
            response.await()
            attempts.add("manual")
        }
        yield()
        assertTrue(selection.shouldReuse(targeted = false, force = false))
        selection.select(multiple, null, false, { error("unexpected direct") }) { attempts.add("auto") }
        response.complete(Unit)
        selection.awaitLinked { true }
        assertEquals(listOf("manual"), attempts)
    }

    @Test fun reboundWaitsForLatestSelectionBeforeCheckingLink() = runBlocking {
        val selection = HeadsetSelection(this)
        var linked = false
        var checks = 0
        selection.select(multiple, null, false, {}) { CompletableDeferred<Unit>().await() }
        val wake = async(start = CoroutineStart.UNDISPATCHED) {
            selection.awaitLinked { checks++; linked }
        }
        assertEquals(0, checks)
        val response = CompletableDeferred<Unit>()
        selection.select(multiple, null, true, {}) {
            response.await()
            linked = true
        }
        yield()
        assertFalse(wake.isCompleted)
        response.complete(Unit)
        assertTrue(wake.await())
        assertEquals(1, checks)
    }

    @Test fun cancelledSelectionCannotWakeForOldDevice() = runBlocking {
        val selection = HeadsetSelection(this)
        selection.select(multiple, null, false, {}) { CompletableDeferred<Unit>().await() }
        val wake = async(start = CoroutineStart.UNDISPATCHED) {
            selection.awaitLinked { error("stale device") }
        }
        selection.cancel()
        assertFalse(wake.await())
    }

    @Test fun explicitArrivalSupersedesPendingLookupImmediately() = runBlocking {
        val selection = HeadsetSelection(this)
        val calls = mutableListOf<String>()
        val response = CompletableDeferred<Unit>()
        selection.select(multiple, null, false, {}) { response.await(); calls.add("stale") }
        yield()
        selection.select(multiple, "active", true, { calls.add(it) }) { error("must not query") }
        assertEquals(listOf("active"), calls)
        response.complete(Unit)
        yield()
        assertEquals(listOf("active"), calls)
    }

    @Test fun singleDeviceStartRetryAndReconnectStaySynchronous() = runBlocking {
        val selection = HeadsetSelection(this)
        val only = setOf("active")
        val attempts = mutableListOf<String>()
        for ((target, force) in listOf(null to false, null to true, "active" to true, null to false)) {
            val before = attempts.size
            selection.select(only, target, force, { attempts.add(it) }) { error("must not wait for A2DP") }
            assertEquals(before + 1, attempts.size)
            assertFalse(selection.shouldReuse(false, false))
        }
        assertTrue(selection.awaitLinked { true })
        assertFalse(selection.awaitLinked { false })
    }

    @Test fun unreadablePairingDoesNotMeanTheUserRemovedAllDevices() {
        assertNull(recheckPaired(multiple, { null }) { null })
        assertEquals(listOf("active"), recheckPaired(multiple, { null }) { if (it == "old") null else true })
    }

    @Test fun pairingQueryFailureRechecksOriginalDevicesAndExcludesUnpaired() {
        val expected = listOf("active")
        assertEquals(expected, recheckPaired(multiple, { throw SecurityException() }) { it == "active" })
        assertEquals(expected, recheckPaired(multiple, { null }) { it == "active" })
        assertEquals(expected, recheckPaired(multiple, { emptySet() }) { it == "active" })
        assertEquals(emptyList<String>(), recheckPaired(multiple, { emptySet() }) { false })
        assertEquals(expected, recheckPaired(multiple, { setOf("active", "new") }) { error("no fallback") })
    }
}
