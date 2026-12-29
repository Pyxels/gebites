package de.gebites.core.sync

import de.gebites.core.api.AgingStepDto
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.ClaimFactsDto
import de.gebites.core.api.EffectDto
import de.gebites.core.api.LandDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.LostDto
import de.gebites.core.api.MapViewDto
import de.gebites.core.api.PhotoReactionDto
import de.gebites.core.api.PhotoReactionsDto
import de.gebites.core.api.RunNewsDto
import de.gebites.core.api.ScoresDto
import de.gebites.core.api.StandingsDto
import de.gebites.core.api.SyncDto
import de.gebites.core.api.SyncPartDto
import de.gebites.core.api.SyncRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncPartsTest {
    private fun land(
        seq: Long,
        vararg owners: String,
    ) = LandDto(owners.toList(), listOf(listOf(listOf(listOf(8.0, 50.0)))), 5.0, seq)

    private fun facts(claims: Long) =
        ClaimFactsDto(
            claims = (1..claims).map { ClaimDto(it, "a", "r$it", it, emptyList()) },
            effects = (1..claims).map { EffectDto(it, 1.0, 1.0) },
            // Out of the order of their claims
            links = listOf(LinkEventDto(1, "void", 70, null, "a", 1), LinkEventDto(2, "void", 3, null, "a", 1)),
            groups = mapOf(2L to listOf(2L, 70L), 65L to listOf(65L, 66L)),
            linkedAt = mapOf(70L to 5L),
            rootSharedM2 = mapOf(2L to 1.5),
            groupM2 = mapOf(65L to 2.5),
            news = mapOf(70L to RunNewsDto(rank = 1)),
        )

    private val world =
        SyncedWorld(
            MapViewDto(
                100,
                listOf(land(3, "b"), land(4, "a"), land(9, "a", "b")),
                emptyList(),
                emptyList(),
                emptyList(),
                emptyList(),
                emptyMap(),
            ),
            facts(100),
            ScoresDto(
                5,
                StandingsDto("2026-12", false, emptyList()),
                listOf(StandingsDto("2026-11", true, emptyList())),
                AgingStepDto(2_000.0, 75, 60_000),
                listOf(AgingStepDto(20_000.0, 75, 120_000, fromMs = 60_000), AgingStepDto(30_000.0, 50, 180_000)),
            ),
            LostDto(),
            listOf(PhotoReactionsDto("p", listOf(PhotoReactionDto(1, "b", "fire")))),
        )

    private fun parts(w: SyncedWorld): Map<String, SyncPartDto> =
        SyncParts.ofLands(w.map.lands) + SyncParts.ofClaims(w.facts) + SyncParts.ofScores(w.scores) +
            SyncParts.ofMap(w.map) +
            mapOf(
                SyncParts.MINE to SyncParts.ofMine(w.facts),
                SyncParts.LOST to SyncParts.tagged(SyncPartDto(lost = w.lost)),
                SyncParts.REACTIONS to SyncParts.tagged(SyncPartDto(reactions = w.reactions)),
            )

    @Test
    fun thePartsPutTogetherAreTheWorld() {
        val parts = parts(world)
        assertTrue(parts.keys.all(SyncParts::isName), "${parts.keys}")
        assertEquals(world, SyncParts.world(parts))
        assertNull(SyncParts.world(parts - SyncParts.MAP - SyncParts.PEOPLE))
        assertNull(SyncParts.world(parts - SyncParts.SCORES))
        // None yet is not the same as a server that has none
        assertEquals(emptyList(), SyncParts.world(parts(world.copy(reactions = emptyList())))?.reactions)
        assertEquals(world.copy(reactions = null), SyncParts.world(parts - SyncParts.REACTIONS))
    }

    @Test
    fun onlyWhatChangedIsSentAndWhatIsGoneGoes() {
        val held = parts(world)
        // B's land is all taken, and a claim is new
        val next =
            world.copy(
                map = world.map.copy(lands = listOf(land(9, "a", "b"), land(101, "a"))),
                facts = facts(101),
            )
        val request = SyncRequest(held.mapValues { it.value.tag })
        val answer = SyncParts.answer(parts(next) - SyncParts.LOST, request)
        val sent = answer.parts.filter { it.value != SyncPartDto(it.value.tag) }
        assertEquals(1, sent.count { it.value.lands != null })
        assertEquals(setOf("claims-1"), sent.filter { it.value.lands == null }.keys)
        val merged = checkNotNull(SyncParts.merge(held, request, answer))
        // The land lost was not asked for: it stays
        assertEquals(next, SyncParts.world(merged))
    }

    @Test
    fun anAnswerThatDoesNotFitIsRefused() {
        val request = SyncRequest(mapOf("map" to "x"))
        assertNull(SyncParts.merge(emptyMap(), request, SyncDto(mapOf("map" to SyncPartDto("x")))))
        assertNull(SyncParts.merge(emptyMap(), request, SyncDto(mapOf("../map" to SyncPartDto("y")))))
    }

    @Test
    fun aServerThatCutsItFinerIsUnderstoodToo() {
        val whole =
            world.copy(
                lost = LostDto(listOf(listOf(listOf(listOf(1.0, 2.0))), listOf(listOf(listOf(3.0, 4.0))))),
            )
        val parts = parts(whole)
        val lost =
            checkNotNull(whole.lost).polygons.mapIndexed { i, p ->
                "l-$i" to
                    SyncParts.tagged(SyncPartDto(lost = LostDto(listOf(p))))
            }
        val finer = parts - SyncParts.LOST + lost
        assertEquals(whole, SyncParts.world(finer))
        // Not asked for, both stay
        val request = SyncRequest(finer.mapValues { it.value.tag })
        val merged = SyncParts.merge(finer, request, SyncParts.answer(parts - SyncParts.LOST, request))
        assertEquals(whole, SyncParts.world(checkNotNull(merged)))
    }
}
