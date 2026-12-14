package de.gebites.app.imports.garmin

import de.gebites.app.net.ApiError
import de.gebites.core.api.GarminErrors
import de.gebites.core.api.GarminPlace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Telling the server whether this phone holds a Garmin key (rule 27). */
class GarminKeyPlaceTest {
    private val server = FakeGarminServer()
    private val store = MapStore()
    private var hasKey = false
    private var signedIn = true
    private var account = "https://a p1 1"
    private var now = 1_000_000L
    private val waits = ArrayList<Long>()

    private fun place() =
        GarminKeyPlace(
            store,
            server = { server.takeIf { signedIn } },
            hasKey = { hasKey },
            account = { account.takeIf { signedIn } },
            clock = { now },
            io = Dispatchers.Unconfined,
            wait = { waits += it },
        )

    @Test
    fun aReportIsMadeOnceAndASyncThenSaysNothing() =
        runBlocking {
            val p = place()
            hasKey = true
            assertEquals(PhoneReport.Reported, p.report(holds = true))
            assertEquals(GarminPlace.PHONE, server.place)
            p.syncBlocking()
            assertEquals(listOf(true), server.reports)
        }

    @Test
    fun aSyncTellsTheServerWhatItDoesNotKnowYet() {
        // An update: the phone held a key before the server asked
        hasKey = true
        place().syncBlocking()
        assertEquals(listOf(true), server.reports)
        // Known now, also after a restart
        place().syncBlocking()
        assertEquals(listOf(true), server.reports)
        // No key and nothing known: the server hears that too, once
        hasKey = false
        store.values.clear()
        place().syncBlocking()
        place().syncBlocking()
        assertEquals(listOf(true, false), server.reports)
    }

    @Test
    fun aFailedReportIsToldAtTheNextSync() =
        runBlocking {
            val p = place()
            hasKey = true
            server.answers.addLast(ApiError.Network(IOException("offline")))
            assertEquals(PhoneReport.Failed, p.report(holds = true))
            p.syncBlocking()
            assertEquals(listOf(true, true), server.reports)
            assertEquals(GarminPlace.PHONE, server.place)
            // Without an account nothing is sent
            signedIn = false
            p.syncBlocking()
            assertEquals(2, server.reports.size)
        }

    @Test
    fun aBusyServerIsAskedAgain() =
        runBlocking {
            val p = place()
            server.answers.addLast(ApiError.Http(409, GarminErrors.BUSY))
            server.answers.addLast(ApiError.Http(409, GarminErrors.BUSY))
            assertEquals(PhoneReport.Reported, p.report(holds = true))
            assertEquals(3, server.reports.size)
            assertEquals(listOf(GarminKeyPlace.BUSY_WAIT_MS, GarminKeyPlace.BUSY_WAIT_MS), waits)
            // Busy every time: failed, for a later sync
            repeat(GarminKeyPlace.BUSY_TRIES) { server.answers.addLast(ApiError.Http(409, GarminErrors.BUSY)) }
            assertEquals(PhoneReport.Failed, p.report(holds = false))
        }

    @Test
    fun aServerWithoutGarminIsAskedAgainADayLater() =
        runBlocking {
            val p = place()
            hasKey = true
            server.answers.addLast(ApiError.Http(404, "not_found"))
            assertEquals(PhoneReport.Reported, p.report(holds = true))
            assertFalse(p.onServer.value)
            // Not again the same day
            now += GarminKeyPlace.NO_GARMIN_AGAIN_MS - 1
            p.syncBlocking()
            assertEquals(1, server.reports.size)
            // A day later: the host may have switched it on
            now += 1
            p.syncBlocking()
            assertEquals(listOf(true, true), server.reports)
            assertEquals(GarminPlace.PHONE, server.place)
        }

    @Test
    fun anotherAccountStartsOver() {
        server.place = GarminPlace.SERVER
        val p = place()
        hasKey = false
        p.syncBlocking()
        assertTrue(p.onServer.value)
        // Joined again (another token, or another server): nothing said before counts
        account = "https://b p1 2"
        server.place = GarminPlace.NONE
        assertFalse(place().onServer.value)
        p.syncBlocking()
        assertEquals(listOf(false, false), server.reports)
        assertFalse(p.onServer.value)
    }

    @Test
    fun theServerHoldingMyKeyRefusesOneOnThePhone() =
        runBlocking {
            server.place = GarminPlace.SERVER
            val p = place()
            assertEquals(PhoneReport.OnServer, p.report(holds = true))
            assertTrue(p.onServer.value)
            // Kept across a restart
            assertTrue(place().onServer.value)
            // Removed in the web app: the settings opening find out
            server.place = GarminPlace.NONE
            p.refresh()
            assertFalse(p.onServer.value)
            server.place = GarminPlace.SERVER
            p.refresh()
            assertTrue(p.onServer.value)
        }

    @Test
    fun aKeyOnBothIsNotReportedAgainUntilOneGoes() {
        // The phone has a key from before, and the server got one meanwhile
        hasKey = true
        server.place = GarminPlace.SERVER
        val p = place()
        p.syncBlocking()
        assertEquals(listOf(true), server.reports)
        assertTrue(p.onServer.value, "both: the phone stops its own checks")
        // Later syncs only ask where the key is
        p.syncBlocking()
        p.syncBlocking()
        assertEquals(1, server.reports.size)
        assertEquals(2, server.stateCalls)
        // The key went from the server: the phone holds the only one and says so
        server.place = GarminPlace.NONE
        p.syncBlocking()
        assertFalse(p.onServer.value)
        assertEquals(listOf(true, true), server.reports)
        assertEquals(GarminPlace.PHONE, server.place)
    }

    @Test
    fun aSyncWaitsWhileAKeyIsSaved() =
        runBlocking {
            val p = place()
            p.whileSaving {
                p.sync()
                assertTrue(server.reports.isEmpty())
            }
            p.sync()
            assertEquals(listOf(false), server.reports)
        }
}
