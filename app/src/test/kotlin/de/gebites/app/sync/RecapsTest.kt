package de.gebites.app.sync

import de.gebites.app.account.Identity
import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.app.net.Tagged
import de.gebites.core.api.AgingStepDto
import de.gebites.core.api.RecapDto
import de.gebites.core.score.Season
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The recaps of final seasons on the phone: from the server, then from their files ([Recaps]). */
class RecapsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val nov = Season(2026, 11)
    private val me = Identity("http://server", "p1", "tok", "Ann", 0)
    private val identity = MutableStateFlow<Identity?>(me)

    /** The recaps the server has, by season key, each with its tag; every request in [asked]. */
    private val served = HashMap<String, Tagged<RecapDto>>()
    private val asked: MutableList<Pair<String, String?>> = Collections.synchronizedList(ArrayList())
    private var offline = false
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    /** What the server waits for before it answers, null at once. */
    @Volatile
    private var answersAfter: CountDownLatch? = null

    private val api =
        object : GebitesApi by unused() {
            override fun recap(
                seasonKey: String,
                etag: String?,
            ): Tagged<RecapDto>? {
                asked += seasonKey to etag
                if (seasonKey == "2026-11") answersAfter?.await(5, TimeUnit.SECONDS)
                if (offline) throw ApiError.Network(IOException("offline"))
                val answer = served[seasonKey] ?: throw ApiError.Http(404, "not_final")
                return answer.takeIf { it.etag != etag }
            }
        }

    /** A new process on the same files. */
    private fun recaps(version: String = "1.0.0") =
        Recaps(tmp.root, identity, { _, _ -> api }, scope, version, Dispatchers.Unconfined)

    private fun Recaps.held(): Map<String, RecapDto> = runBlocking { recaps.first() }

    private fun Recaps.has(season: Season): Boolean = runBlocking { ensure(season) }

    private fun serve(
        tag: String,
        runsClaimed: Int,
    ) {
        served["2026-11"] =
            Tagged(
                tag,
                RecapDto("2026-11", emptyList(), runsClaimed = runsClaimed, nextAging = AgingStepDto(1.0, 75, 1)),
            )
    }

    @Test
    fun aSyncBringsLastMonthOnceItIsFinal() {
        serve("v1", 3)
        val recaps = recaps()
        recaps.pullLast(nov.finalAtMs - 1)
        assertEquals(emptyList(), asked.toList())
        recaps.pullLast(nov.finalAtMs)
        // What ages next is not kept: it would be old tomorrow
        assertEquals(mapOf("2026-11" to RecapDto("2026-11", emptyList(), runsClaimed = 3)), recaps.held())
        // Final: asked for once
        recaps.pullLast(nov.finalAtMs + 1)
        assertTrue(recaps.has(nov))
        assertEquals(listOf<Pair<String, String?>>("2026-11" to null), asked.toList())
    }

    @Test
    fun aKeptRecapShowsOfflineAndIsAskedForAgainWithItsTag() {
        serve("v1", 3)
        assertTrue(recaps().has(nov))
        offline = true
        val offlineStart = recaps()
        assertTrue(offlineStart.has(nov))
        assertEquals(3, offlineStart.held()["2026-11"]?.runsClaimed)
        // Online again: the same one, then what a server update adds
        offline = false
        assertTrue(offlineStart.has(nov))
        serve("v2", 4)
        val updated = recaps()
        assertTrue(updated.has(nov))
        assertEquals(4, updated.held()["2026-11"]?.runsClaimed)
        assertEquals(listOf(null, "v1", "v1", "v1"), asked.map { it.second })
    }

    @Test
    fun withoutTheServerOrAnAccountThereIsNone() {
        offline = true
        val recaps = recaps()
        assertFalse(recaps.has(nov))
        offline = false
        // Not final there
        assertFalse(recaps.has(nov))
        assertEquals(emptyMap(), recaps.held())
        // Each try asks again until there is an answer
        serve("v1", 3)
        assertTrue(recaps.has(nov))
        identity.value = null
        assertFalse(recaps.has(nov))
        assertEquals(emptyMap(), recaps.held())
    }

    @Test
    fun anotherAccountGetsItsOwn() {
        serve("v1", 3)
        val recaps = recaps()
        assertTrue(recaps.has(nov))
        identity.value = me.copy(playerId = "p2", token = "tok2")
        assertNull(recaps.held()["2026-11"])
        serve("v1", 7)
        assertTrue(recaps.has(nov))
        assertEquals(7, recaps.held()["2026-11"]?.runsClaimed)
        // Without the other one's tag, which could answer "not changed"
        assertEquals(listOf<String?>(null, null), asked.map { it.second })
    }

    @Test
    fun aHeldRecapShowsWhileTheServerIsAskedAndNoneWaitsForAnother() {
        serve("v1", 3)
        served["2026-10"] = Tagged("o1", RecapDto("2026-10", emptyList(), runsClaimed = 1))
        assertTrue(recaps().has(nov))
        val silent = CountDownLatch(1)
        answersAfter = silent
        try {
            val recaps = Recaps(tmp.root, identity, { _, _ -> api }, scope, "1.0.0", Dispatchers.IO)
            runBlocking {
                withTimeout(4_000) {
                    assertTrue(recaps.ensure(nov))
                    assertEquals(3, recaps.recaps.first()["2026-11"]?.runsClaimed)
                    assertTrue(recaps.ensure(Season(2026, 10)))
                }
            }
            assertEquals(1, silent.count)
        } finally {
            silent.countDown()
        }
    }

    @Test
    fun whoStopsWaitingDoesNotWaitForTheServer() {
        serve("v1", 3)
        val silent = CountDownLatch(1)
        answersAfter = silent
        try {
            val recaps = Recaps(tmp.root, identity, { _, _ -> api }, scope, "1.0.0", Dispatchers.IO)
            runBlocking {
                withTimeout(4_000) {
                    assertNull(withTimeoutOrNull(50) { recaps.ensure(nov) })
                    // The answer still counts when it comes
                    silent.countDown()
                    assertEquals(3, recaps.recaps.first { it.isNotEmpty() }["2026-11"]?.runsClaimed)
                }
            }
        } finally {
            silent.countDown()
        }
    }

    @Test
    fun anUpdatedAppFetchesWhatTheOldOneDidNotKnow() {
        serve("v1", 3)
        assertTrue(recaps("1.0.0").has(nov))
        assertTrue(recaps("1.1.0").has(nov))
        assertTrue(recaps("1.1.0").has(nov))
        assertEquals(listOf(null, null, "v1"), asked.map { it.second })
    }

    @Test
    fun aLateAnswerForTheAccountBeforeIsNotKept() {
        serve("v1", 3)
        val silent = CountDownLatch(1)
        answersAfter = silent
        try {
            val recaps = recaps()
            val late = thread { recaps.pullLast(nov.finalAtMs) }
            while (asked.isEmpty()) Thread.sleep(1)
            identity.value = me.copy(playerId = "p2", token = "tok2")
            silent.countDown()
            late.join()
            assertFalse(File(tmp.root, "recaps/2026-11.json").exists())
        } finally {
            silent.countDown()
        }
    }

    @Test
    fun aBrokenFileIsFetchedAnew() {
        serve("v1", 3)
        assertTrue(recaps().has(nov))
        File(tmp.root, "recaps/2026-11.json").writeText("{")
        val recaps = recaps()
        assertTrue(recaps.has(nov))
        assertEquals(3, recaps.held()["2026-11"]?.runsClaimed)
        assertEquals(listOf<String?>(null, null), asked.map { it.second })
    }

    private companion object {
        /** The rest of the API, which these tests never call. */
        fun unused(): GebitesApi =
            Proxy.newProxyInstance(GebitesApi::class.java.classLoader, arrayOf(GebitesApi::class.java)) { _, m, _ ->
                error("unexpected ${m.name}")
            } as GebitesApi
    }
}
