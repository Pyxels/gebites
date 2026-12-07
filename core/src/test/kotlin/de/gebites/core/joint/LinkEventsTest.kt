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

    @Test
    fun retractsAreCollectedAndLeaveLinksAlone() {
        val retract = LinkEventDto(3, LinkEvents.RETRACT, 7, null, "p", 30)
        val events = listOf(join(1, 7, 2), void(2, 5), retract)
        assertEquals(setOf(7L), LinkEvents.retracted(events))
        assertEquals(mapOf(7L to 2L, 5L to null), LinkEvents.overrides(events))
        assertEquals(emptySet(), LinkEvents.retracted(listOf(void(1, 7))))
    }

    @Test
    fun voidsKnowTheLinkTheyVoided() {
        // Claim 5 was matched with 1, voided, joined with 2 by consent and voided again; claim 7 was never linked
        val events = listOf(void(1, 5), join(2, 5, 2), void(3, 5), void(4, 7))
        val own = mapOf(5L to 1L)
        assertEquals(
            listOf(
                LinkEvents.Void(1, "p", 5, 1, 10),
                LinkEvents.Void(3, "p", 5, 2, 30),
                LinkEvents.Void(4, "p", 7, null, 40),
            ),
            LinkEvents.voids(events) { own[it] },
        )
    }
}
