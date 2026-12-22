package de.gebites.core.loop

import de.gebites.core.geo.Areas
import kotlin.test.Test
import kotlin.test.assertEquals

class LoopCountTest {
    /** Once around a 60 m block below the way at [x] (0.36 ha). */
    private fun block(x: Double) = listOf(x to 0.0, x to -60.0, x + 60.0 to -60.0, x + 60.0 to 0.0, x to 0.0)

    private val square = listOf(400.0 to 0.0, 400.0 to 400.0, 0.0 to 400.0, 0.0 to 0.0)

    @Test
    fun smallLoopsBesideABigOneDoNotCount() {
        val points = trackM(listOf(0.0 to 0.0) + block(150.0) + square)
        val loops = LoopDetector.detect(points)
        assertEquals(2, loops.size)
        assertEquals(1, LoopCount.of(loops))
        // They claim their land all the same, and the added areas make up the whole
        assertEquals(163_600.0, Areas.m2(LoopDetector.claimGeometry(loops)), 1_500.0)
        assertEquals(Areas.m2(LoopDetector.claimGeometry(loops)), loops.sumOf { it.addedM2 }, 1.0)
        assertEquals(1, LoopCount.recount(2, points, emptyList()))
    }

    @Test
    fun aRunWithOnlySmallLoopsHasOne() {
        val loops = LoopDetector.detect(trackM(listOf(0.0 to 0.0) + block(150.0) + block(400.0) + (600.0 to 0.0)))
        assertEquals(2, loops.size)
        assertEquals(1, LoopCount.of(loops))
        assertEquals(0, LoopCount.of(emptyList()))
    }

    @Test
    fun bigLoopsAllCount() {
        val left = listOf(0.0 to 0.0, 0.0 to 200.0, -200.0 to 200.0, -200.0 to 0.0, 0.0 to 0.0)
        val right = listOf(200.0 to 0.0, 200.0 to -200.0, 0.0 to -200.0, 0.0 to 0.0)
        val loops = LoopDetector.detect(trackM(left + right))
        assertEquals(2, LoopCount.of(loops))
    }

    @Test
    fun aRecountNeverChangesWhetherARunHadLoops() {
        val line = track(0.0 to 0.0, 500.0 to 0.0)
        assertEquals(1, LoopCount.recount(3, line, emptyList()))
        val loop = trackM(listOf(0.0 to 0.0) + square)
        assertEquals(0, LoopCount.recount(0, loop, emptyList()))
        assertEquals(1, LoopCount.recount(1, loop, emptyList()))
    }

    @Test
    fun aLineBackAddsOnlyWhatRaisesTheCount() {
        // A small loop on the way, then a big one that only the line back closes: one loop in all
        val open = listOf(400.0 to 0.0, 400.0 to 400.0, 0.0 to 400.0, 0.0 to 100.0)
        val beside = LoopClosing.of(trackM(listOf(0.0 to 0.0) + block(150.0) + open))
        assertEquals(1, LoopCount.of(beside.loops))
        assertEquals(1, beside.closingLoops.size)
        assertEquals(0, beside.closingLoopCount)
        val alone = LoopClosing.of(trackM(listOf(0.0 to 0.0) + open))
        assertEquals(0, LoopCount.of(alone.loops))
        assertEquals(1, alone.closingLoopCount)
    }
}
