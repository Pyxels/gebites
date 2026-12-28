package de.gebites.app.world

import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.SyncDto
import de.gebites.core.api.SyncPartDto
import de.gebites.core.api.SyncRequest
import de.gebites.core.sync.SyncParts
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private val unused =
    Proxy.newProxyInstance(GebitesApi::class.java.classLoader, arrayOf(GebitesApi::class.java)) { _, m, _ ->
        throw AssertionError("not asked for: ${m.name}")
    } as GebitesApi

/** Answers with the world of its log. */
private class ViewApi(
    claims: List<ClaimDto>,
) : GebitesApi by unused {
    var claims = claims
        set(value) {
            field = value
            server = TestServer(replayed(value))
        }
    var server = TestServer(replayed(claims))
        private set

    /** Changes the map without a claim, as when a player joins. */
    var players: List<PlayerDto> = emptyList()

    /** A map no phone can make land of. */
    var badMap = false

    /** The parts sent whole, over all calls. */
    val full = ArrayList<String>()
    var fail: ApiError? = null

    override fun sync(request: SyncRequest): SyncDto {
        fail?.let { throw it }
        val parts =
            server.parts(request.lost) +
                SyncParts.ofMap(server.map.copy(players = players)) +
                if (badMap) SyncParts.ofLands(server.map.lands.map { it.copy(owners = emptyList()) }) else emptyMap()
        return SyncParts.answer(parts, request).also { answer ->
            full += answer.parts.filter { it.value != SyncPartDto(it.value.tag) }.keys
        }
    }
}

/** The world as the server told it last, kept on the phone. */
class WorldStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val mine = claimOf(1)
    private val bobs = claimOf(2, squareLoop(50.2), playerId = "p2")
    private val api = ViewApi(listOf(mine, bobs))
    private val store by lazy { WorldStore(tmp.root, "1") }

    private fun part(name: String) = File(tmp.root, "world").listFiles()!!.single { it.name.startsWith("$name.") }

    @Test
    fun nothingIsKnownBeforeTheFirstPull() {
        store.load()
        assertFalse(store.state.value.known)
        assertNull(store.scores.value)
        store.pull(api, withLost = true)
        val world = store.state.value
        assertTrue(world.known)
        assertEquals(2L, world.lastSeq)
        assertTrue(world.lands.areaM2("p1") > 30_000)
        assertTrue(world.lands.areaM2("p2") > 30_000)
        assertEquals(api.server.scores, store.scores.value)
    }

    @Test
    fun whatDidNotChangeCostsNoBodyAndKeepsItsObjects() {
        store.pull(api, withLost = true)
        val held = store.state.value
        api.full.clear()
        store.pull(api, withLost = true)
        assertEquals(emptyList(), api.full)
        // The same object: nothing on screen is worked out again
        assertSame(held, store.state.value)
        api.claims += claimOf(3, squareLoop(50.3))
        store.pull(api, withLost = false)
        // Only my land, not Bob's
        assertEquals(1, api.full.count { it.startsWith("land-") })
        assertNotSame(held, store.state.value)
        assertEquals(3L, store.state.value.lastSeq)
        // The land lost was not asked for: the last answer stays
        assertSame(held.lost, store.state.value.lost)
    }

    @Test
    fun theNextStartShowsTheLastWorldWithoutTheServer() {
        store.pull(api, withLost = true)
        val before = store.state.value
        val next = WorldStore(tmp.root, "1").also { it.load() }
        val after = next.state.value
        assertTrue(after.known)
        assertEquals(before.claims, after.claims)
        assertEquals(before.effects, after.effects)
        assertEquals(before.lands.areaM2("p1"), after.lands.areaM2("p1"))
        assertEquals(store.scores.value, next.scores.value)
        // And asks with the tags it kept
        api.full.clear()
        next.pull(api, withLost = true)
        assertEquals(emptyList(), api.full)
        assertSame(after, next.state.value)
    }

    @Test
    fun anotherVersionOfTheAppShowsTheLastWorldButAsksForItAnew() {
        store.pull(api, withLost = true)
        val next = WorldStore(tmp.root, "2").also { it.load() }
        assertTrue(next.state.value.known)
        api.full.clear()
        next.pull(api, withLost = true)
        assertEquals(api.server.parts(true).keys, api.full.toSet())
    }

    @Test
    fun anErrorOnTheWayChangesNothingHereNorInTheFiles() {
        store.pull(api, withLost = true)
        val held = store.state.value
        val files = File(tmp.root, "world").listFiles()!!.associate { it.name to it.readText() }
        api.claims += claimOf(3, squareLoop(50.3))
        for (e in listOf(ApiError.Network(IOException("gone")), ApiError.Http(401, "unauthorized"))) {
            api.fail = e
            assertFailsWith<ApiError> { store.pull(api, withLost = true) }
            assertSame(held, store.state.value)
            assertEquals(files, File(tmp.root, "world").listFiles()!!.associate { it.name to it.readText() })
        }
        // What is not held cannot be the same
        val lying =
            object : GebitesApi by unused {
                override fun sync(request: SyncRequest) = SyncDto(request.have.mapValues { SyncPartDto("x") })
            }
        assertFailsWith<ApiError> { store.pull(lying, withLost = true) }
        val named =
            object : GebitesApi by unused {
                override fun sync(request: SyncRequest) =
                    SyncDto(
                        mapOf("../x" to SyncPartDto("x")),
                    )
            }
        assertFailsWith<ApiError> { store.pull(named, withLost = true) }
        assertSame(held, store.state.value)
    }

    @Test
    fun aLongLogIsSentOnceAndThenOnlyItsEnd() {
        api.claims = (1L..150L).map { claimOf(it, squareLoop(50.0 + it / 100.0)) }
        store.pull(api, withLost = false)
        assertEquals(setOf("claims-0", "claims-1", "claims-2"), api.full.filter { it.startsWith("claims-") }.toSet())
        api.full.clear()
        api.claims += claimOf(151, squareLoop(52.0), playerId = "p2")
        store.pull(api, withLost = false)
        assertEquals(listOf("claims-2"), api.full.filter { it.startsWith("claims-") })
        assertEquals(
            (1L..151L).toList(),
            store.state.value.claims
                .map { it.seq },
        )
    }

    @Test
    fun aWorldKeepsNoEarlierOneAlive() {
        store.pull(api, withLost = true)
        val facts = store.state.value.facts
        repeat(3) {
            api.players += PlayerDto("p${it + 5}", "New", it)
            store.pull(api, withLost = true)
            assertSame(facts, store.state.value.facts)
        }
        assertFalse(facts is ServerWorld)
    }

    @Test
    fun anAnswerNoWorldComesOfIsNotKept() {
        store.pull(api, withLost = true)
        val held = store.state.value
        api.badMap = true
        assertFailsWith<RuntimeException> { store.pull(api, withLost = true) }
        assertSame(held, store.state.value)
        assertTrue(
            WorldStore(tmp.root, "1")
                .also { it.load() }
                .state.value.known,
        )
        // Asked for again, not taken as held
        api.badMap = false
        store.pull(api, withLost = true)
        assertTrue(store.state.value.known)
        // Kept by a version that could read it: this one starts without it
        val land = File(tmp.root, "world").listFiles()!!.first { it.name.startsWith("land-") }
        land.writeText(land.readText().replace(Regex("\"owners\":\\[[^]]*]"), "\"owners\":[]"))
        val next = WorldStore(tmp.root, "1").also { it.load() }
        assertFalse(next.state.value.known)
        next.pull(api, withLost = true)
        assertTrue(next.state.value.known)
    }

    @Test
    fun theOldClaimLogGoesOnceTheServerToldTheWorld() {
        val old =
            listOf("claims.json", "links.json", "world.snapshot", "claims.json.corrupt-1").map { File(tmp.root, it) }
        old.forEach { it.writeText("{}") }
        val kept = listOf("sync.json", "runs.json").map { File(tmp.root, it).apply { writeText("{}") } }
        api.fail = ApiError.Network(IOException("offline"))
        assertFailsWith<ApiError> { store.pull(api, withLost = false) }
        assertTrue(old.all { it.exists() })
        api.fail = null
        store.pull(api, withLost = false)
        assertTrue(old.none { it.exists() })
        assertTrue(kept.all { it.exists() })
    }

    @Test
    fun aFileThatCannotBeReadIsAskedForAgain() {
        store.pull(api, withLost = true)
        part("claims-0").writeText("{\"version\":")
        val next = WorldStore(tmp.root, "1").also { it.load() }
        // Never a map without its claims
        assertFalse(next.state.value.known)
        api.full.clear()
        next.pull(api, withLost = true)
        assertEquals(listOf("claims-0"), api.full)
        assertTrue(next.state.value.known)
        assertEquals(2, next.state.value.claims.size)
    }

    @Test
    fun whatCannotBeWrittenOnceIsWrittenWithTheNextSync() {
        store.pull(api, withLost = true)
        api.claims += claimOf(3, squareLoop(50.3))
        // The index is written last: without it the files of the sync before still make up a world
        val index = File(tmp.root, "world/index.tmp").apply { mkdir() }
        store.pull(api, withLost = true)
        assertEquals(3L, store.state.value.lastSeq)

        fun restarted() = WorldStore(tmp.root, "1").also { it.load() }.state.value
        assertEquals(2L, restarted().lastSeq)
        index.delete()
        store.pull(api, withLost = true)
        assertEquals(3L, restarted().lastSeq)
        // And a part that could not be
        val parts = api.server.parts(true).map { (name, part) -> "$name.${part.tag}.json" }
        api.claims += claimOf(4, squareLoop(50.4))
        val new = api.server.parts(true).map { (name, part) -> "$name.${part.tag}.json" } - parts.toSet()
        val blocked = new.map { File(tmp.root, "world/$it.tmp").apply { mkdir() } }
        store.pull(api, withLost = true)
        assertEquals(3L, restarted().lastSeq)
        blocked.forEach { it.delete() }
        store.pull(api, withLost = true)
        assertEquals(4L, restarted().lastSeq)
        // Nothing of the earlier ones is left
        assertEquals(api.server.parts(true).size + 1, File(tmp.root, "world").listFiles()!!.size)
    }

    @Test
    fun filesDoNotPileUpWhileSavingFails() {
        store.pull(api, withLost = true)
        // Not empty, so it stays in the way
        File(tmp.root, "world/index.tmp/x").apply { parentFile!!.mkdir() }.writeText("")
        for (seq in 3L..12L) {
            api.claims += claimOf(seq, squareLoop(50.0 + seq / 10.0))
            store.pull(api, withLost = true)
        }
        // At most those of the index and of the last sync
        assertTrue(File(tmp.root, "world").listFiles()!!.size <= 2 * api.server.parts(true).size + 2)
        assertEquals(
            2L,
            WorldStore(tmp.root, "1")
                .also { it.load() }
                .state.value.lastSeq,
        )
    }

    @Test
    fun aFileThatCannotBeWrittenStillShowsTheWorld() {
        File(tmp.root, "world").writeText("in the way")
        store.pull(api, withLost = true)
        assertTrue(store.state.value.known)
    }

    @Test
    fun aResetForgetsAll() {
        store.pull(api, withLost = true)
        store.reset()
        assertFalse(store.state.value.known)
        assertNull(store.scores.value)
        assertFalse(
            WorldStore(tmp.root, "1")
                .also { it.load() }
                .state.value.known,
        )
        api.full.clear()
        store.pull(api, withLost = true)
        assertEquals(api.server.parts(true).keys, api.full.toSet())
    }
}
