package de.gebites.app.feedback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MarkupTest {
    @Test
    fun fitLetterboxes() {
        val fit = Fit.of(200, 100, 400f, 400f)!!
        assertEquals(2f, fit.scale)
        assertEquals(0f, fit.left)
        assertEquals(100f, fit.top)
        assertEquals(MarkPoint(50f, 25f), fit.toImage(100f, 150f))
        assertEquals(100f to 150f, fit.toView(MarkPoint(50f, 25f)))
        assertEquals(markWidth(200, 100) * 2f, fit.viewWidth)
        assertNull(Fit.of(0, 100, 400f, 400f))
        assertNull(Fit.of(200, 100, 0f, 400f))
    }

    @Test
    fun toImageStaysOnThePicture() {
        val fit = Fit.of(200, 100, 400f, 400f)!!
        assertEquals(MarkPoint(0f, 0f), fit.toImage(-50f, 0f))
        assertEquals(MarkPoint(200f, 100f), fit.toImage(1_000f, 1_000f))
    }

    @Test
    fun extendSkipsPointsTooClose() {
        val first = extend(emptyList(), MarkPoint(0f, 0f), 8f)
        assertEquals(listOf(MarkPoint(0f, 0f)), first)
        assertEquals(first, extend(first, MarkPoint(1f, 1f), 8f))
        assertEquals(first + MarkPoint(2f, 0f), extend(first, MarkPoint(2f, 0f), 8f))
    }

    @Test
    fun marksDrawUndoClear() {
        val a = Stroke(listOf(MarkPoint(1f, 1f)))
        val b = Stroke(listOf(MarkPoint(2f, 2f)))
        val empty = Marks()
        assertFalse(empty.canUndo)
        assertFalse(empty.canClear)
        assertEquals(empty, empty.draw(Stroke(emptyList())))
        val two = empty.draw(a).draw(b)
        assertEquals(listOf(a, b), two.strokes)
        assertEquals(listOf(a), two.undo().strokes)
        val cleared = two.clear()
        assertTrue(cleared.strokes.isEmpty())
        assertTrue(cleared.canUndo)
        assertEquals(listOf(a, b), cleared.undo().strokes)
        assertEquals(empty.strokes, two.undo().undo().strokes)
        assertFalse(two.undo().undo().canUndo)
    }
}
