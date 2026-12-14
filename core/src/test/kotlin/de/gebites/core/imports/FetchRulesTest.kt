package de.gebites.core.imports

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FetchRulesTest {
    @Test
    fun waits() {
        assertEquals(FetchRules.RATE_LIMIT_WAIT_MS, FetchRules.rateLimitWaitMs(null, 0))
        assertEquals(2 * FetchRules.RATE_LIMIT_WAIT_MS, FetchRules.rateLimitWaitMs(null, 1))
        assertEquals(120_000L, FetchRules.rateLimitWaitMs(120_000, 3))
        assertEquals(FetchRules.MAX_WAIT_MS, FetchRules.rateLimitWaitMs(Long.MAX_VALUE, 0))
        assertEquals(FetchRules.MAX_WAIT_MS, FetchRules.rateLimitWaitMs(null, 40))
        assertEquals(0L, FetchRules.rateLimitWaitMs(-5, 0))
        assertNull(FetchRules.failureWaitMs(FetchRules.FAILURES_BEFORE_WAIT - 1))
        assertEquals(FetchRules.FAILURE_WAIT_MS, FetchRules.failureWaitMs(FetchRules.FAILURES_BEFORE_WAIT))
        assertEquals(2 * FetchRules.FAILURE_WAIT_MS, FetchRules.failureWaitMs(FetchRules.FAILURES_BEFORE_WAIT + 1))
    }

    @Test
    fun backoffDoublesUpToTheLongestWait() {
        assertEquals(1000L, FetchRules.backoff(1000, 0))
        assertEquals(1000L, FetchRules.backoff(1000, -3))
        assertEquals(8000L, FetchRules.backoff(1000, 3))
        assertEquals(FetchRules.MAX_WAIT_MS, FetchRules.backoff(FetchRules.FAILURE_WAIT_MS, 9))
        assertEquals(FetchRules.MAX_WAIT_MS, FetchRules.backoff(1, 64))
    }

    @Test
    fun skippedOutcomesAreTheTwoWithImportAnyway() {
        assertEquals(setOf("skipped_fast", "skipped_duplicate"), FetchOutcomes.SKIPPED)
    }
}
