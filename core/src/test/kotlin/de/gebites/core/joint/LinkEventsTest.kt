package de.gebites.core.joint

import de.gebites.core.api.LinkEventDto
import kotlin.test.Test
import kotlin.test.assertEquals

class LinkEventsTest {
    private fun void(
        seq: Long,
        claim: Long,
    ) = LinkEventDto(seq, LinkEvents.VOID, claim, null, "p", seq * 10)

    private fun join(
        seq: Long,
        claim: Long,
        with: Long,
    ) = LinkEventDto(seq, LinkEvents.JOIN, claim, with, "p", seq * 10)

    @Test
    fun lastEventPerClaimWins() {
        val events = listOf(join(3, 5, 1), void(1, 5), void(2, 7), join(4, 7, 2), void(5, 7))
        assertEquals(mapOf(5L to 1L, 7L to null), LinkEvents.overrides(events))
        assertEquals(mapOf(5L to 30L), LinkEvents.joinedAt(events))
    }

    @Test
    fun unknownKindsAreIgnored() {
        val odd = LinkEventDto(1, "merge", 5, 1, "p", 0)
        assertEquals(emptyMap(), LinkEvents.overrides(listOf(odd)))
        assertEquals(emptyMap(), LinkEvents.joinedAt(listOf(odd)))
    }
}
