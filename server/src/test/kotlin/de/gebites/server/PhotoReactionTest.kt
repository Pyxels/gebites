package de.gebites.server

import de.gebites.core.api.LandmarkPhotoChange
import de.gebites.core.api.LandmarkProposal
import de.gebites.core.api.PhotoReactionDto
import de.gebites.core.api.PhotoReactionsDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.SyncPartDto
import de.gebites.core.api.SyncRequest
import de.gebites.core.geo.LocalProjection
import de.gebites.core.sync.SyncParts
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.util.Base64
import java.util.UUID
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Reactions to landmark photos (rule 47): who may react to what, how they travel, and how they go. */
class PhotoReactionTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-06 12:00 UTC */
    private var now = 1_796_558_400_000L
    private val open = ArrayList<GameService>()
    private val proj = LocalProjection(52.5, 13.4)
    private val path get() = tmp.root.resolve("g.db").path

    private fun service(): GameService = GameService(Store.open(path), "code", { now }).also { open += it }

    private val s = lazy { service() }
    private val ann by lazy { player("Ann", 0) }
    private val bob by lazy { player("Bob", 1) }
    private val cat by lazy { player("Cat", 2) }

    @After
    fun close() {
        open.forEach { it.close() }
    }

    private fun player(
        name: String,
        color: Int,
    ): PlayerRow = assertNotNull(s.value.authenticate(s.value.register(RegisterRequest(name, color, "code")).token))

    private fun assertApi(
        status: Int,
        code: String,
        block: () -> Unit,
    ) {
        val e = assertFailsWith<ApiException> { block() }
        assertEquals(status to code, e.status to e.code)
    }

    /** Ann's and Bob's square with an approved landmark in it, held together. */
    private fun landmark(): String {
        s.value.upload(ann, upload(square()))
        s.value.upload(bob, upload(square()))
        val req = LandmarkProposal(UUID.randomUUID().toString(), "Mill", "windmill", proj.lon(100.0), proj.lat(100.0))
        val l = s.value.proposeLandmark(ann, req)
        s.value.voteLandmark(bob, l.id, true)
        s.value.voteLandmark(cat, l.id, true)
        now += 1_000
        return l.id
    }

    private val picture by lazy {
        val out = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "jpeg", out)
        Base64.getEncoder().encodeToString(out.toByteArray())
    }

    /** [player] sets a new photo; its picture's id. */
    private fun photo(
        landmark: String,
        player: PlayerRow = ann,
    ): String {
        val id = UUID.randomUUID().toString()
        s.value.setLandmarkPhoto(player, landmark, LandmarkPhotoChange(id, picture))
        now += 1_000
        return id
    }

    private fun reactions(
        player: PlayerRow = cat,
        of: GameService = s.value,
    ): Map<String, List<PhotoReactionDto>> =
        assertNotNull(of.reactions(player).body).associate { it.pictureId to it.reactions }

    @Test
    fun oneReactionPerPlayerAndPicture() {
        val p = photo(landmark())
        assertEquals(PhotoReactionsDto(p, listOf(PhotoReactionDto(1, cat.id, "fire"))), s.value.react(cat, p, "fire"))
        // A co-holder reacts too; Cat changes hers and keeps its id and place
        s.value.react(bob, p, "heart")
        assertEquals(
            listOf(PhotoReactionDto(1, cat.id, "wow"), PhotoReactionDto(2, bob.id, "heart")),
            s.value.react(cat, p, "wow").reactions,
        )
        // Taken back: gone for everyone but Ann, whose photo it is; set again it is the same one
        assertEquals(listOf(PhotoReactionDto(2, bob.id, "heart")), s.value.react(cat, p, null).reactions)
        assertEquals(listOf(PhotoReactionDto(2, bob.id, "heart")), reactions(bob)[p])
        assertEquals(PhotoReactionDto(1, cat.id, null), reactions(ann)[p]?.first())
        assertEquals(
            PhotoReactionDto(1, cat.id, "clap"),
            s.value
                .react(cat, p, "clap")
                .reactions
                .first(),
        )
        // As after a restart
        val before = reactions(ann)
        s.value.close()
        assertEquals(before, reactions(ann, service()))
    }

    @Test
    fun onlyThePicturesThereAreAndNeverOnesOwn() {
        val l = landmark()
        val p = photo(l)
        assertApi(403, "own_photo") { s.value.react(ann, p, "fire") }
        assertApi(403, "own_photo") { s.value.react(ann, p, null) }
        assertApi(404, "no_photo") { s.value.react(cat, "nope", "fire") }
        assertApi(404, "no_photo") { s.value.react(cat, l, "fire") }
        for (bad in listOf("", "FIRE", "🔥", "rocket", "x".repeat(500))) {
            assertApi(400, "bad_reaction") { s.value.react(cat, p, bad) }
        }
        assertEquals(emptyMap(), reactions())
        // Taking back what was never set changes nothing
        assertEquals(emptyList(), s.value.react(cat, p, null).reactions)
        assertEquals(emptyMap(), reactions(ann))
    }

    @Test
    fun aPictureKeepsThemReplacedEndedAndUsedAgain() {
        val l = landmark()
        val first = photo(l)
        s.value.react(cat, first, "fire")
        // Replaced by Bob's while Cat still sees the old one: her reaction goes to the one she saw
        val second = photo(l, bob)
        s.value.react(cat, first, "heart")
        assertEquals(listOf(PhotoReactionDto(1, cat.id, "heart")), reactions()[first])
        assertEquals(setOf(first), reactions().keys)
        // Now Ann may react to the photo of the holding they share
        s.value.react(ann, second, "clap")
        // Cat takes the landmark: old photos still take reactions, also from the new holder
        now += 60 * 60_000
        s.value.upload(cat, upload(square(dx = 50.0)))
        s.value.react(cat, second, "wow")
        // Ann takes it back and uses her last photo again: with its reactions, and still hers
        now += 60 * 60_000
        s.value.upload(ann, upload(square()))
        val again = UUID.randomUUID().toString()
        s.value.setLandmarkPhoto(ann, l, LandmarkPhotoChange(again, reuse = first))
        assertEquals(listOf(PhotoReactionDto(1, cat.id, "heart")), reactions()[first])
        assertApi(403, "own_photo") { s.value.react(ann, first, "fire") }
        assertApi(404, "no_photo") { s.value.react(cat, again, "fire") }
        assertEquals(
            2,
            s.value
                .react(bob, first, "fire")
                .reactions.size,
        )
    }

    @Test
    fun removingThePhotoDeletesThem() {
        val l = landmark()
        val p = photo(l)
        s.value.react(cat, p, "fire")
        val tag = s.value.reactions(cat).tag
        s.value.setLandmarkPhoto(ann, l, LandmarkPhotoChange(UUID.randomUUID().toString(), removes = p))
        assertEquals(emptyMap(), reactions())
        assertNotEquals(tag, s.value.reactions(cat).tag)
        // Sent just before the removal arrived
        assertApi(404, "no_photo") { s.value.react(bob, p, "fire") }
        s.value.close()
        assertEquals(emptyMap(), reactions(cat, service()))
    }

    @Test
    fun aRemovedPlayerLosesTheReactionsTheyGave() {
        val l = landmark()
        val anns = photo(l)
        s.value.react(cat, anns, "fire")
        s.value.react(bob, anns, "heart")
        val bobs = photo(l, bob)
        s.value.react(cat, bobs, "wow")
        s.value.react(ann, bobs, "wow")
        s.value.close()
        val out = ByteArrayOutputStream()
        Store.open(path).use { Admin(it, PrintStream(out), { now }).run(listOf("remove", "Cat")) }
        assertTrue("0 landmark photos and 2 reactions deleted" in out.toString(), out.toString())
        val again = service()
        assertEquals(
            mapOf(
                anns to listOf(PhotoReactionDto(2, bob.id, "heart")),
                bobs to listOf(PhotoReactionDto(4, ann.id, "wow")),
            ),
            reactions(ann, again),
        )
        again.close()
        // Bob's photo goes with the reactions of others to it
        Store.open(path).use { Admin(it, PrintStream(out), { now }).run(listOf("remove", "Bob")) }
        assertEquals(emptyMap(), reactions(ann, service()))
    }

    /** The push service listens for changes: without one the notification would wait for its next regular pass. */
    @Test
    fun aReactionIsToldAsAChange() {
        val p = photo(landmark())
        var changes = 0
        s.value.onChange = { changes++ }
        s.value.react(bob, p, "fire")
        assertEquals(1, changes)
        // Nothing new
        s.value.react(bob, p, "fire")
        assertEquals(1, changes)
        s.value.react(bob, p, null)
        assertEquals(2, changes)
    }

    @Test
    fun aReactionTravelsWithoutAClaimAndTheMapStays() {
        val p = photo(landmark())
        val mapTag = s.value.mapView(ann).first
        val tag = s.value.reactions(ann).tag
        val held =
            s.value.sync(ann, SyncRequest()).parts.also {
                assertEquals(emptyList(), it[SyncParts.REACTIONS]?.reactions)
            }
        val request = SyncRequest(held.mapValues { it.value.tag })
        s.value.react(bob, p, "fire")
        val answer = s.value.sync(ann, request)
        // Nothing else is sent again
        assertEquals(
            setOf(SyncParts.REACTIONS),
            answer.parts.filter { it.value != SyncPartDto(it.value.tag) }.keys,
        )
        val merged = assertNotNull(SyncParts.merge(held, request, answer))
        assertEquals(
            listOf(PhotoReactionsDto(p, listOf(PhotoReactionDto(1, bob.id, "fire")))),
            SyncParts.world(merged)?.reactions,
        )
        // The web app: the map as it was, the small answer new, and then known
        assertEquals(mapTag, s.value.mapView(ann).first)
        assertNotEquals(tag, s.value.reactions(ann).tag)
        assertTrue(s.value.reactions(ann, setOf(s.value.reactions(ann).tag)).notModified)
        // The same reaction again changes nothing
        val same = s.value.reactions(ann).tag
        s.value.react(bob, p, "fire")
        assertEquals(same, s.value.reactions(ann).tag)
    }
}
