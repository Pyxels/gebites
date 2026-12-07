package de.gebites.app.sync

import kotlin.test.Test
import kotlin.test.assertEquals

class SyncPollingTest {
    @Test
    fun aMinuteWhileSyncsGoThrough() {
        assertEquals(60_000, SyncPolling.delayMs(0))
    }

    @Test
    fun doublesPerFailureUpToFiveMinutes() {
        assertEquals(120_000, SyncPolling.delayMs(1))
        assertEquals(240_000, SyncPolling.delayMs(2))
        assertEquals(300_000, SyncPolling.delayMs(3))
        assertEquals(300_000, SyncPolling.delayMs(1_000))
    }

    @Test
    fun onlyNoAnswerAndServerErrorsBackOff() {
        val network = SyncStatus.Failed(SyncFailure.Network, 0)
        val server = SyncStatus.Failed(SyncFailure.Server, 0)
        assertEquals(1, SyncPolling.failuresAfter(0, network, okMoved = false))
        assertEquals(3, SyncPolling.failuresAfter(2, server, okMoved = false))
        // Waiting does not help a refusal or a bug: the minute stays
        assertEquals(0, SyncPolling.failuresAfter(2, SyncStatus.Failed(SyncFailure.Refused, 0), okMoved = false))
        assertEquals(0, SyncPolling.failuresAfter(2, SyncStatus.Failed(SyncFailure.Unexpected, 0), okMoved = false))
        // The sync went through, only an upload failed: no back-off
        assertEquals(0, SyncPolling.failuresAfter(2, server, okMoved = true))
        assertEquals(0, SyncPolling.failuresAfter(2, SyncStatus.Idle, okMoved = false))
    }
}
