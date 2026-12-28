package de.gebites.app.ui.map

import de.gebites.app.ui.OwnerGroupUi
import de.gebites.app.ui.OwnerUi
import de.gebites.app.ui.argbToHex
import de.gebites.core.PlayerPalette
import de.gebites.core.geo.GeoCodec
import de.gebites.core.territory.BadgePoint
import de.gebites.core.territory.FreshLand
import de.gebites.core.territory.MAX_STAMPS
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.STAMP_STAGGER_MS
import org.maplibre.android.style.expressions.Expression
import org.maplibre.geojson.MultiPolygon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The claim stamp (Look > Motion), timed as on the web (web/src/stamp.test.ts). */
class StampsTest {
    /** A square of about 100 m, [dx] degrees east of the first. */
    private fun land(
        seq: Long,
        dx: Double = 0.0,
    ): FreshLand {
        val (w, s, e, n) = listOf(8.0 + dx, 50.0, 8.0014 + dx, 50.0009)
        val ring = listOf(listOf(w, s), listOf(e, s), listOf(e, n), listOf(w, n), listOf(w, s))
        return FreshLand(seq, OwnerSet.solo("me"), GeoCodec.fromCoords(listOf(listOf(ring))), 10_000.0, 100)
    }

    /** [land] taken from Bob, whose badge was in it. */
    private fun taken(
        seq: Long,
        dx: Double = 0.0,
    ): FreshLand {
        val l = land(seq, dx)
        val bob = OwnerSet.solo("bob")
        val badge = BadgePoint(bob, 8.0007 + dx, 50.00045, 10_000.0)
        return FreshLand(
            seq,
            l.owners,
            l.land,
            l.areaM2,
            100,
            from = bob,
            fromAgingPercent = 50,
            fromBadges = listOf(badge),
        )
    }

    private val bob = OwnerGroupUi("bob", listOf(OwnerUi("bob", "Bob", 1, false)))
    private val me = OwnerGroupUi("me", listOf(OwnerUi("me", "Me", 0, true)))
    private val us = OwnerGroupUi("bob+me", listOf(OwnerUi("me", "Me", 0, true), OwnerUi("bob", "Bob", 1, false)))

    @Test
    fun comesDownFromLargerAndFaintThenItsBorderPulses() {
        assertNull(stampFrame(-1))
        val first = assertNotNull(stampFrame(0))
        assertEquals(STAMP_SCALE, first.scale, 1e-9)
        assertEquals(0.0, first.fill, 1e-9)
        val down = assertNotNull(stampFrame(STAMP_DROP_MS))
        assertEquals(1.0, down.scale, 1e-9)
        assertEquals(0.88, down.fill, 1e-9)
        assertEquals(10.0, down.casing, 1e-9)
        assertTrue(assertNotNull(stampFrame(STAMP_DROP_MS + 80)).casing > 15)
        assertTrue(assertNotNull(stampFrame(STAMP_MS - 1)).fill < 0.01)
        assertNull(stampFrame(STAMP_MS))
    }

    @Test
    fun aBatchTakesItsStagger() {
        assertEquals(0L, stampsMs(0))
        assertEquals(STAMP_MS, stampsMs(1))
        assertEquals(2 * STAMP_STAGGER_MS + STAMP_MS, stampsMs(3))
    }

    @Test
    fun theNewestFewInViewStamp() {
        val n = MAX_STAMPS + 3L
        val lands = (1L..n).map { land(it) } + land(n + 1, dx = 1.0)
        val env = lands.first().land.envelopeInternal
        val shown = stampsInView(lands, env.minX - 0.01, env.minY - 0.01, env.maxX + 0.01, env.maxY + 0.01)
        assertEquals(MAX_STAMPS, shown.size)
        assertEquals((4L..n).toList(), shown.map { it.seq })
    }

    @Test
    fun staggeredOldestFirstScaledAroundTheMiddleInTheHoldersLook() {
        val shapes = listOf(stampShapeOf(land(1), me), stampShapeOf(land(2, 0.01), us, slot = 1))
        assertNull(shapes[0].pattern)
        assertEquals(stripeImage(us), shapes[1].pattern)
        assertEquals(1, stampFeatures(shapes, 10).features()!!.size)
        val both = stampFeatures(shapes, STAMP_STAGGER_MS + 10).features()!!
        assertEquals(2, both.size)
        assertEquals(0.0, stampFeatures(shapes, stampsMs(2)).features()!!.size.toDouble())
        // Larger than the land at first, around its middle
        val first = both[0].geometry() as MultiPolygon
        val west =
            first
                .coordinates()
                .flatten()
                .flatten()
                .minOf { it.longitude() }
        assertTrue(west < shapes[0].west, "$west")
        assertTrue(both[0].hasProperty("o") && both[0].hasProperty("w") && both[0].hasProperty("lo"))
    }

    @Test
    fun theFirstLandOrALogThatWentBackOnlySetsTheMark() {
        assertEquals(StampStep.None, stampStep(null, -1))
        assertEquals(StampStep.Mark(7), stampStep(null, 7))
        assertEquals(StampStep.Mark(4), stampStep(7, 4))
        assertEquals(StampStep.None, stampStep(7, -1))
        assertEquals(StampStep.None, stampStep(7, 7))
        assertEquals(StampStep.Stamp(since = 7, upTo = 9), stampStep(7, 9))
    }

    @Test
    fun detailFinerThanThePixelIsLeftOut() {
        // A square with a hundred wiggles of a centimetre along its south side
        val (w, s, e, n) = listOf(8.0, 50.0, 8.0014, 50.0009)
        val south = (0..100).map { listOf(w + (e - w) * it / 100, s - (it % 2) * 1e-7) }
        val ring = south + listOf(listOf(e, n), listOf(w, n), listOf(w, s))
        val wiggly = FreshLand(1, OwnerSet.solo("me"), GeoCodec.fromCoords(listOf(listOf(ring))), 10_000.0, 100)
        val sharp = stampShapeOf(wiggly, me)
        val simple = stampShapeOf(wiggly, me, tolerance = 1e-6)
        assertTrue(sharp.coords[0][0].size > 50)
        assertTrue(simple.coords[0][0].size <= 6, "${simple.coords}")
        assertEquals(sharp.west, simple.west, 1e-12)
    }

    @Test
    fun landChangingHandsFadesFromItsOldLookAndSwapsBadgesHalfway() {
        val waiting = assertNotNull(changeFrame(-1))
        assertEquals(0.88, waiting.fill, 1e-9)
        assertTrue(waiting.oldBadges)
        assertEquals(0.88, assertNotNull(changeFrame(0)).fill, 1e-9)
        assertTrue(assertNotNull(changeFrame(CHANGE_MS / 2 - 1)).oldBadges)
        val half = assertNotNull(changeFrame(CHANGE_MS / 2))
        assertFalse(half.oldBadges)
        // Ease out: most of the way at half time
        assertTrue(half.fill < 0.88 * 0.25, "${half.fill}")
        assertNull(changeFrame(CHANGE_MS))
    }

    @Test
    fun allPartsOfAClaimShareItsSlotAndCountOnce() {
        val n = MAX_STAMPS + 2L
        val lands = (1L..n).flatMap { listOf(land(it), taken(it)) }
        val env = lands.first().land.envelopeInternal
        val shown = stampsInView(lands, env.minX - 0.01, env.minY - 0.01, env.maxX + 0.01, env.maxY + 0.01)
        assertEquals(2 * MAX_STAMPS, shown.size)
        assertEquals(3L, shown.first().seq)
        val slots = stampSlots(shown)
        assertEquals(listOf(0, 0, 1, 1), slots.take(4))
        assertEquals(MAX_STAMPS - 1, slots.last())
    }

    @Test
    fun takenLandFadesInTheFadeSourceAndTheRestStamps() {
        val shapes =
            listOf(
                stampShapeOf(land(1), me, slot = 0),
                stampShapeOf(taken(1, 0.01), me, slot = 0, fromGroup = bob),
                // Old owners not known: it stamps
                stampShapeOf(taken(2, 0.02), me, slot = 1),
            )
        assertNull(shapes[0].from)
        val from = assertNotNull(shapes[1].from)
        assertEquals(1, from.badges.size)
        assertNull(shapes[2].from)
        assertEquals(2, slotCount(shapes))
        // The stamps leave the change out
        assertEquals(2, stampFeatures(shapes, STAMP_STAGGER_MS + 10).features()!!.size)
        val start = fadeFeatures(shapes, 10).features()!!
        assertEquals(listOf("MultiPolygon", "Point"), start.map { it.geometry()!!.type() })
        assertEquals(from.pastel, start[0].getStringProperty("pastel"))
        assertNotEquals(
            argbToHex(
                bob.members
                    .first()
                    .color.pastel,
            ),
            from.pastel,
            "aged land keeps its lighter fill",
        )
        assertEquals(badgeImage(bob), start[1].getStringProperty("icon"))
        assertEquals(1, fadeFeatures(shapes, CHANGE_MS / 2).features()!!.size)
        assertTrue(fadeFeatures(shapes, CHANGE_MS).features()!!.isEmpty())
        assertEquals(setOf(1), oldBadgesShown(shapes, 0))
        assertTrue(oldBadgesShown(shapes, CHANGE_MS / 2).isEmpty())
    }

    @Test
    fun theBadgesWithinTheTakenLandHideUntilHalfway() {
        val shapes = listOf(stampShapeOf(taken(1), me, fromGroup = bob))
        val original = Expression.has("icon")
        assertEquals(original, badgesFilter(original, shapes, emptySet()))
        val narrowed = badgesFilter(original, shapes, setOf(0)).toString()
        assertTrue(narrowed.startsWith("[\"all\""), narrowed)
        assertTrue("within" in narrowed, narrowed)
    }
}
