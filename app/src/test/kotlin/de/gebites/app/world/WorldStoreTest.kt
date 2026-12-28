package de.gebites.app.world

import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.app.net.Tagged
import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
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

/** Answers with the views of its log, each with a tag that follows it. */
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

    var links: List<LinkEventDto> = emptyList()
        set(value) {
            field = value
            server = TestServer(replayed(claims, value))
        }

    /** Part of the map's tag: it changes without a claim, as when land ages. */
    var mapVersion = 0

    /** A map no phone can make land of. */
    var badMap = false

    /** What was asked for, with the tag it was asked with: `"map null"`. */
    val asked = ArrayList<String>()
    val full = ArrayList<String>()

    /** Runs when a view is asked for, by its name. */
    var before: (String) -> Unit = {}

    private fun <T> tagged(
        name: String,
        etag: String?,
        body: () -> T,
    ): Tagged<T>? {
        before(name)
        asked += "$name $etag"
        val tag = "$name-${claims.size}${"+".repeat(links.size)}${if (name == "map") ".$mapVersion" else ""}"
        if (tag == etag) return null
        full += name
        return Tagged(tag, body())
    }

    override fun mapView(etag: String?) =
        tagged("map", etag) {
            server.map.let { m -> if (badMap) m.copy(lands = m.lands.map { it.copy(owners = emptyList()) }) else m }
        }

    override fun factsView(etag: String?) = tagged("facts", etag) { server.facts }

    override fun scoresView(etag: String?) = tagged("scores", etag) { server.scores }

    override fun lostView(etag: String?) = tagged("lost", etag) { server.lost }

    fun forget() {
        asked.clear()
        full.clear()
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

    private fun file(name: String) = File(tmp.root, "world/$name")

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
        api.forget()
        store.pull(api, withLost = true)
        assertEquals(emptyList(), api.full)
        assertEquals(setOf("map map-2.0", "facts facts-2", "scores scores-2", "lost lost-2"), api.asked.toSet())
        // The same object: nothing on screen is worked out again
        assertSame(held, store.state.value)
        api.claims += claimOf(3, squareLoop(50.3))
        store.pull(api, withLost = false)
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
        api.forget()
        next.pull(api, withLost = true)
        assertEquals(emptyList(), api.full)
        assertSame(after, next.state.value)
    }

    @Test
    fun anotherVersionOfTheAppShowsTheLastWorldButAsksForItAnew() {
        store.pull(api, withLost = true)
        val next = WorldStore(tmp.root, "2").also { it.load() }
        assertTrue(next.state.value.known)
        api.forget()
        next.pull(api, withLost = true)
        assertEquals(setOf("map", "facts", "scores", "lost"), api.full.toSet())
    }

    @Test
    fun anErrorOnTheWayChangesNothingHereNorInTheFiles() {
        store.pull(api, withLost = true)
        val held = store.state.value
        val files = File(tmp.root, "world").listFiles()!!.associate { it.name to it.readText() }
        api.claims += claimOf(3, squareLoop(50.3))
        for (part in listOf("facts", "map", "scores")) {
            api.before = { if (it == part) throw ApiError.Network(IOException("gone")) }
            assertFailsWith<ApiError.Network> { store.pull(api, withLost = true) }
            assertSame(held, store.state.value)
            assertEquals(files, File(tmp.root, "world").listFiles()!!.associate { it.name to it.readText() })
        }
    }

    @Test
    fun theRestIsThereWithoutAnAnswerAboutTheLandLost() {
        store.pull(api, withLost = true)
        val held = store.state.value
        api.claims += claimOf(3, squareLoop(50.3))
        api.before = { if (it == "lost") throw ApiError.Network(IOException("slow")) }
        store.pull(api, withLost = true)
        assertEquals(3L, store.state.value.lastSeq)
        assertSame(held.lost, store.state.value.lost)
        // Signed out is signed out, whichever call says so
        api.before = { if (it == "lost") throw ApiError.Http(401, "unauthorized") }
        assertFailsWith<ApiError.Http> { store.pull(api, withLost = true) }
    }

    @Test
    fun aClaimBetweenTheAnswersNeverShowsLandWithoutItsClaimNorAClaimWithoutItsLand() {
        for (part in listOf("facts", "map")) {
            val api = ViewApi(listOf(mine, bobs))
            val store = WorldStore(tmp.newFolder(), "1")
            var once = true
            // Claimed right after the server gave the first answer: whichever is asked for next has it
            api.before = {
                if (it == part && api.asked.isNotEmpty() && once) {
                    once = false
                    api.claims += claimOf(3, squareLoop(50.3), playerId = "p3")
                }
            }
            store.pull(api, withLost = false)
            val world = store.state.value
            assertEquals(world.claims.any { it.seq == 3L }, world.lands.areaM2("p3") > 0, part)
        }
    }

    @Test
    fun aRunDeletedBetweenTheAnswersNeverCountsWithoutItsLand() {
        // The seqs stay as they are: only the link event is new
        api.before = {
            if (it == "map" && api.asked.size == 1) {
                api.links = listOf(LinkEventDto(1, "retract", 2, null, "p2", 5))
            }
        }
        store.pull(api, withLost = false)
        val world = store.state.value
        assertEquals(0.0, world.lands.areaM2("p2"))
        assertFalse(world.counts(world.claimsBySeq.getValue(2)))
    }

    @Test
    fun aWorldKeepsNoEarlierOneAlive() {
        store.pull(api, withLost = true)
        val facts = store.state.value.facts
        repeat(3) {
            api.mapVersion++
            store.pull(api, withLost = true)
            assertSame(facts, store.state.value.facts)
        }
        assertFalse(facts is ServerWorld)
    }

    @Test
    fun anAnswerNoWorldComesOfIsNotKept() {
        store.pull(api, withLost = true)
        val held = store.state.value
        api.mapVersion++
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
        assertNotSame(held, store.state.value)
        // Kept by a version that could read it: this one starts without it
        val text = file("map.json").readText()
        file("map.json").writeText(text.replace(Regex("\"owners\":\\[[^]]*]"), "\"owners\":[]"))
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
        api.before = { throw ApiError.Network(IOException("offline")) }
        assertFailsWith<ApiError> { store.pull(api, withLost = false) }
        assertTrue(old.all { it.exists() })
        api.before = {}
        store.pull(api, withLost = false)
        assertTrue(old.none { it.exists() })
        assertTrue(kept.all { it.exists() })
    }

    @Test
    fun aFileThatCannotBeReadIsAskedForAgain() {
        store.pull(api, withLost = true)
        file("facts.json").writeText("{\"version\":")
        val next = WorldStore(tmp.root, "1").also { it.load() }
        // Never a map without its claims
        assertFalse(next.state.value.known)
        api.forget()
        next.pull(api, withLost = true)
        assertEquals(listOf("facts"), api.full)
        assertTrue(next.state.value.known)
        assertEquals(2, next.state.value.claims.size)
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
        api.forget()
        store.pull(api, withLost = true)
        assertEquals(setOf("map", "facts", "scores", "lost"), api.full.toSet())
    }
}
