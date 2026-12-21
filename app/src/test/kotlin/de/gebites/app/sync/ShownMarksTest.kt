package de.gebites.app.sync

import de.gebites.app.account.Identity
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The map's marks land in the account they were shown in, never in the next one. */
class ShownMarksTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val ann = Identity("https://one.example", "ann", "t1", "Ann", 0)
    private val store by lazy { SyncStore(tmp.root) }
    private var me: Identity? = ann
    private val marks by lazy { ShownMarks(store) { me } }

    private fun stamp(seq: Long): (SyncData) -> SyncData = { it.copy(stampSeen = seq) }

    @Test
    fun aMarkOfTheSameAccountIsSaved() {
        marks.write(marks.ask(), stamp(5))
        assertEquals(5L, store.state.value.stampSeen)
        assertEquals(
            5L,
            SyncStore(tmp.root)
                .also { it.load() }
                .state.value.stampSeen,
        )
    }

    @Test
    fun aMarkAskedBeforeAJoinIsDropped() {
        val ask = marks.ask()
        // Joining resets the store first and saves the new player after it
        store.reset()
        marks.write(ask, stamp(5))
        me = ann.copy(playerId = "bob", name = "Bob")
        marks.write(ask, stamp(6))
        assertNull(store.state.value.stampSeen)
        // The new account's own marks are saved
        marks.write(marks.ask(), stamp(7))
        assertEquals(7L, store.state.value.stampSeen)
    }

    @Test
    fun aMarkOfAnotherPlayerOrServerIsDropped() {
        val ask = marks.ask()
        me = ann.copy(playerId = "cleo", name = "Cleo")
        marks.write(ask, stamp(5))
        me = ann.copy(serverUrl = "https://two.example")
        marks.write(ask, stamp(6))
        assertNull(store.state.value.stampSeen)
    }

    @Test
    fun noAccountSavesNoMark() {
        me = null
        val ask = marks.ask()
        me = ann
        marks.write(ask, stamp(5))
        assertNull(store.state.value.stampSeen)
    }
}
