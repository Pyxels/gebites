package de.gebites.core.territory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OwnerSetTest {
    @Test
    fun sortedAndDistinct() {
        val s = OwnerSet.of("b", "a", "b")
        assertEquals(listOf("a", "b"), s.ids)
        assertEquals("a+b", s.key)
        assertTrue("a" in s)
        assertFalse("c" in s)
        assertFalse(s.isSolo)
        assertEquals(s, OwnerSet.of(listOf("a", "b")))
        assertTrue(OwnerSet.solo("a").isSolo)
    }

    @Test
    fun keyRoundTrips() {
        val s = OwnerSet.of("x", "c", "m")
        assertEquals(s, OwnerSet.parse(s.key))
        assertEquals("p1", OwnerSet.parse("p1").key)
        assertEquals(OwnerSet.solo("p1"), OwnerSet.parse("p1"))
    }

    @Test
    fun orderedByKey() {
        val sorted = listOf(OwnerSet.of("b"), OwnerSet.of("a", "c"), OwnerSet.of("a")).sorted()
        assertEquals(listOf("a", "a+c", "b"), sorted.map { it.key })
    }

    @Test
    fun needsAnOwner() {
        assertFailsWith<IllegalArgumentException> { OwnerSet.of(emptyList()) }
    }
}
