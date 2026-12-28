package de.gebites.app.ui.map

import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.app.ui.OwnerGroupUi
import de.gebites.app.ui.OwnerUi
import de.gebites.app.ui.Owners
import de.gebites.core.PlayerPalette
import de.gebites.core.api.PlayerDto
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.LocalProjection
import de.gebites.core.score.Aging
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.World
import de.gebites.core.territory.mapLandsOf
import org.locationtech.jts.geom.Geometry
import org.maplibre.geojson.Feature
import org.maplibre.geojson.LineString
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MapGeoJsonTest {
    private fun group(name: String?) =
        OwnerGroupUi("me+bob", listOf(OwnerUi("me", null, 0, true), OwnerUi("bob", name, 2, false)))

    @Test
    fun imageNamesChangeWithTheLook() {
        // A name arriving after the first draw gets new images, so the map cannot keep the "?" ones
        assertNotEquals(badgeImage(group("?")), badgeImage(group("Bob")))
        assertNotEquals(stripeImage(group("?")), stripeImage(group("Bob")))
        assertEquals(badgeImage(group("Bob")), badgeImage(group("Bob")))
        assertNotEquals(badgeImage(group("Bob")), stripeImage(group("Bob")))
        assertNotEquals(stripeImage(group("Bob")), stripeImage(group("Bob"), 75))
        // The look is the whole name, not the initial drawn: two emoji that share their first UTF-16 unit differ
        assertNotEquals(badgeImage(group("\uD83C\uDFC3")), badgeImage(group("\uD83C\uDFC1")))
    }

    @Test
    fun paddingsLeaveRoomForTheRun() {
        // Fits: unchanged
        assertEquals(96 to 396, fitPadding(96, 396, 2000, 64))
        // Split screen: 96 + 396 of 400 px would leave nothing; scaled to leave 64
        val (top, bottom) = fitPadding(96, 396, 400, 64)
        assertEquals(true, top + bottom <= 336)
        assertEquals(true, top in 60..66 && bottom in 266..272)
        // Smaller than the least room: no padding at all
        assertEquals(0 to 0, fitPadding(96, 396, 50, 64))
        // Not laid out yet: unchanged
        assertEquals(96 to 396, fitPadding(96, 396, 0, 64))
    }

    @Test
    fun theLostOutlineLeavesOutWhatLiesOnABorder() {
        // My 200 m square; Bob's square from (64, 100) takes its north-east part (64..200 x 100..200)
        val mine = claimOf(1)
        val p = LocalProjection(50.1, 8.6)
        val bob = claimOf(2, squareLoop(p.lat(100.0), p.lon(64.0)), playerId = "p2")
        val territory = World.replay(listOf(mine, bob)).territory
        val lost =
            Geo.difference(
                GeoCodec.fromCoords(mine.coordinates),
                territory.byOwner.getValue(OwnerSet.solo("p1")),
            )
        val outline = lostOutline(lost, territory)

        // Its west and south sides are Bob's border: gone. Its north and east sides cross Bob's land: kept
        fun metres(g: Geometry) = g.coordinates.map { p.x(it.x) to p.y(it.y) }
        val all = metres(lost.boundary)
        val kept = metres(outline)
        assertTrue(kept.isNotEmpty())
        assertTrue(all.any { (x, _) -> abs(x - 64) < 3 })
        assertTrue(kept.all { (x, y) -> abs(x - 200) < 3 || abs(y - 200) < 3 }, "kept $kept")
        val length = { g: Geometry ->
            metres(g).zipWithNext().sumOf { (a, b) ->
                hypot(
                    b.first - a.first,
                    b.second - a.second,
                )
            }
        }
        assertEquals(236.0, (0 until outline.numGeometries).sumOf { length(outline.getGeometryN(it)) }, 12.0)
        // As features: one line per kept piece, in my colour
        val features = lostFeatures(outline, PlayerPalette[0]).features().orEmpty()
        assertTrue(features.isNotEmpty())
        assertTrue(features.all { it.geometry() is LineString && it.hasProperty("base") })
        // No other land around: the whole outline
        val alone = World.replay(listOf(bob)).territory
        assertEquals(lost.boundary.length, lostOutline(lost, World.replay(emptyList()).territory).length, 1e-9)
        assertTrue(lostOutline(lost, alone).length < lost.boundary.length)
    }

    @Test
    fun myBadgesComeFirstThenTheLargest() {
        val ann = PlayerDto("p1", "Ann", 0)
        val owners = Owners(listOf(ann, PlayerDto("p2", "Bob", 1), PlayerDto("p3", "Cleo", 2)), ann)
        // Mine at 50.1 (4 ha) and at 50.3, where Cleo takes half (2 ha left); Bob's at 50.2, half taken by Cleo
        val claims =
            listOf(
                claimOf(1),
                claimOf(2, squareLoop(50.2, 8.6), playerId = "p2"),
                claimOf(3, squareLoop(50.2009, 8.6), playerId = "p3"),
                claimOf(4, squareLoop(50.3, 8.6)),
                claimOf(5, squareLoop(50.3009, 8.6), playerId = "p3"),
            )
        val territory = World.replay(claims).territory
        val features = badgeFeatures(territory, owners::resolveGroup, "p1").features().orEmpty()
        val sorted = features.sortedBy { it.getNumberProperty("sort").toDouble() }

        // Badge images are named "badge-<owner key>-<look>"
        fun Feature.owner() = ownerOf(getStringProperty("icon"))

        fun Feature.ha() = (getNumberProperty("area").toDouble() / 10_000).roundToInt()
        // My largest (kept), my other land, then the others by area: Cleo's two 4 ha before Bob's 2 ha
        assertEquals(
            listOf("p1" to 4, "p1" to 2, "p3" to 4, "p3" to 4, "p2" to 2),
            sorted.map { it.owner() to it.ha() },
        )
        // Only my largest land keeps its badge at every zoom
        assertEquals(listOf(true, false, false, false, false), sorted.map { it.hasProperty("keep") })
    }

    @Test
    fun landAndBadgesCarryTheirOwnerSetKey() {
        val ann = PlayerDto("p1", "Ann", 0)
        val owners = Owners(listOf(ann, PlayerDto("p2", "Bob", 1)), ann)
        // Bob ran my loop with me: shared land; and his own loop further north
        val claims =
            listOf(
                claimOf(1),
                claimOf(2, playerId = "p2").copy(jointWith = 1),
                claimOf(3, squareLoop(50.2, 8.6), playerId = "p2"),
            )
        val territory = World.replay(claims).territory
        val land = territoryFeatures(mapLandsOf(territory, 0L), owners::resolveGroup).features().orEmpty()
        assertEquals(setOf("p1+p2", "p2"), land.map { it.getStringProperty("key") }.toSet())
        val badges = badgeFeatures(territory, owners::resolveGroup, "p1").features().orEmpty()
        assertEquals(setOf("p1+p2", "p2"), badges.map { it.getStringProperty("key") }.toSet())
    }

    private fun fill(percent: Int) = agedPastel(PlayerPalette[0], percent)

    private fun ownerOf(icon: String): String = icon.removePrefix("badge-").substringBefore("-")

    @Test
    fun landIsOnePiecePerOwnersAndAgingStep() {
        val ann = PlayerDto("p1", "Ann", 0)
        val owners = Owners(listOf(ann), ann)
        val start = 1_800_000_000_000L
        val step = Aging.STEP_MINUTES * MS_PER_MINUTE
        // Two loops of mine far apart, the second a step later
        val claims =
            listOf(
                claimOf(1, acceptedAtMs = start),
                claimOf(2, squareLoop(50.2, 8.6), acceptedAtMs = start + step),
            )
        val territory = World.replay(claims).territory
        val aged = territoryFeatures(mapLandsOf(territory, start + step), owners::resolveGroup).features().orEmpty()
        assertEquals(listOf(75, 100).map(::fill), aged.map { it.getStringProperty("pastel") })
        assertEquals(listOf(1L, 2L), aged.map { it.getNumberProperty("gained").toLong() })
        // Both at the floor: one piece
        val old = territoryFeatures(mapLandsOf(territory, start + 10 * step), owners::resolveGroup).features().orEmpty()
        assertEquals(listOf(fill(10)), old.map { it.getStringProperty("pastel") })
    }

    @Test
    fun theMemoUnionsAgainOnlyWhenTheLandOrItsStepsChange() {
        val start = 1_800_000_000_000L
        val step = Aging.STEP_MINUTES * MS_PER_MINUTE
        val claims = listOf(claimOf(1, acceptedAtMs = start), claimOf(2, squareLoop(50.2, 8.6), acceptedAtMs = start))
        val territory = World.replay(claims).territory
        val memo = MapLandsMemo()
        val first = memo.of(territory, start + 1)
        assertSame(first, memo.of(territory, start + 2), "no step changed")
        assertNotSame(first, memo.of(territory, start + step + 1), "a step changed")
        val again = memo.of(territory, start + step + 2)
        val other = World.replay(claims).territory
        assertNotSame(again, memo.of(other, start + step + 2), "another territory")
    }
}
