package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.api.FeedbackKind
import de.gebites.core.api.FollowChange
import de.gebites.core.api.LandmarkPhotoChange
import de.gebites.core.api.LandmarkProposal
import de.gebites.core.api.PairRequest
import de.gebites.core.api.PushMessageDto
import de.gebites.core.api.PushOpenDto
import de.gebites.core.api.PushScreens
import de.gebites.core.api.PushSubscriptionDto
import de.gebites.core.api.PushUnsubscribeDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.RunUpload
import de.gebites.core.geo.LocalProjection
import de.gebites.core.imports.FetchOutcomes
import de.gebites.core.imports.Imports
import de.gebites.core.pathLengthM
import de.gebites.core.push.WebPush
import de.gebites.core.score.Season
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.KeyPair
import java.security.interfaces.ECPublicKey
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Web Push: what is pushed when, to whom, once; subscriptions and their end. */
class PushServiceTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-06 12:00 UTC */
    private var now = 1_796_558_400_000L
    private val open = ArrayList<AutoCloseable>()
    private val path get() = tmp.root.resolve("g.db").path

    /** A browser: its keys and auth secret, and the endpoint it subscribed with. */
    private class Browser(
        val endpoint: String,
    ) {
        val keys: KeyPair = WebPush.newKeyPair()
        val auth = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }

        fun subscription() =
            PushSubscriptionDto(
                endpoint,
                WebPush.encode(WebPush.publicBytes(keys.public as ECPublicKey)),
                WebPush.encode(auth),
            )
    }

    private val browsers = HashMap<String, Browser>()

    /** What each endpoint was sent, decrypted; [status] answers. */
    private val sent = ArrayList<Pair<String, PushMessageDto>>()
    private var status: (String) -> Int = { 201 }

    private val sender =
        PushSender { request ->
            val browser = checkNotNull(browsers[request.endpoint])
            assertEquals("aes128gcm", request.headers["Content-Encoding"])
            assertEquals("86400", request.headers["TTL"])
            assertTrue(request.headers.getValue("Authorization").startsWith("vapid t="))
            val plaintext = WebPush.decrypt(request.body, browser.keys, browser.auth).decodeToString()
            sent += request.endpoint to GebitesJson.decodeFromString(PushMessageDto.serializer(), plaintext)
            status(request.endpoint)
        }

    private fun game(): GameService = GameService(Store.open(path), "code", { now }).also { open += it }

    private fun push(
        game: GameService,
        publicUrl: String? = "https://gebites.example",
        feedback: FeedbackStore? = null,
    ): PushService =
        PushService(game, publicUrl, sender, { now }, ZoneOffset.UTC, feedback = feedback).also { open += it }

    /** The server stopped, [name] made a feedback admin or not ([on], as the admin command does), started again. */
    private fun restart(
        running: Pair<GameService, PushService>,
        name: String,
        on: Boolean,
        feedback: FeedbackStore,
    ): Pair<GameService, PushService> {
        running.second.close()
        running.first.close()
        Store.open(path).use { store -> store.setFeedbackAdmin(store.loadPlayers().single { it.name == name }.id, on) }
        val game = game()
        return game to push(game, feedback = feedback)
    }

    @After
    fun close() {
        open.reversed().forEach { it.close() }
    }

    private fun GameService.caller(
        name: String,
        color: Int,
    ): Caller = assertNotNull(authenticateDevice(register(RegisterRequest(name, color, "code")).token))

    private fun PushService.subscribe(
        caller: Caller,
        n: Int = browsers.size,
    ): Browser {
        val browser = Browser("https://fcm.googleapis.com/fcm/send/${caller.player.name}-$n")
        browsers[browser.endpoint] = browser
        subscribe(caller, browser.subscription())
        return browser
    }

    /** The messages sent since the last call, by endpoint. */
    private fun takeSent(): List<Pair<String, PushMessageDto>> = sent.toList().also { sent.clear() }

    private fun messages() = takeSent().map { it.second }

    @Test
    fun theBacklogNeverPushesAndTakenLandAddsUpPerTaker() {
        val game = game()
        val push = push(game)
        val ann = game.caller("Ann", 0)
        val bob = game.caller("Bob", 1)
        game.upload(ann.player, upload(square()))
        now += 60_000
        // Before Ann subscribes: backlog
        game.upload(bob.player, upload(square(100.0)))
        push.subscribe(ann)
        push.runPass()
        assertEquals(emptyList(), messages())
        // After: Bob takes more of hers
        now += 60_000
        game.upload(bob.player, upload(square(-100.0)))
        push.runPass()
        val first = messages().single()
        assertTrue(first.title.startsWith("Bob took ") && first.title.endsWith(" ha from you"), first.title)
        assertEquals("Run a loop around it to take it back", first.body)
        assertEquals("taken-${bob.player.id}", first.tag)
        assertEquals(PushOpenDto(PushScreens.MAP), first.open)
        // Nothing new: nothing again
        push.runPass()
        assertEquals(emptyList(), messages())
        // More: the total of both, same tag
        now += 60_000
        game.upload(ann.player, upload(square()))
        now += 60_000
        game.upload(bob.player, upload(square(-100.0)))
        push.runPass()
        val second = messages().single()
        assertEquals(first.tag, second.tag)
        val ha = { m: PushMessageDto ->
            m.title
                .removePrefix("Bob took ")
                .removeSuffix(" ha from you")
                .toDouble()
        }
        assertTrue(ha(second) > ha(first), "${second.title} after ${first.title}")
    }

    @Test
    fun nothingTakenIsPushedWhileTheMapIsOnScreenAndTheTotalsStartAgain() {
        val game = game()
        val push = push(game)
        val ann = game.caller("Ann", 0)
        val bob = game.caller("Bob", 1)
        game.upload(ann.player, upload(square()))
        push.subscribe(ann)
        now += 60_000
        game.upload(bob.player, upload(square(100.0)))
        push.runPass()
        val before = messages().single()
        // Bob takes more while Ann's map is on screen
        now += 60_000
        game.upload(ann.player, upload(square()))
        now += 60_000
        game.upload(bob.player, upload(square(100.0)))
        push.mapViewed(ann)
        push.runPass()
        assertEquals(emptyList(), messages())
        // Off screen again: only what is new since counts, not the total from before
        now += PushService.ON_SCREEN_MS
        game.upload(ann.player, upload(square()))
        now += 60_000
        game.upload(bob.player, upload(square(100.0)))
        push.runPass()
        assertEquals(before.title, messages().single().title)
    }

    @Test
    fun aFollowedPlayersRunIsPushedOnceWhenItClaimsLandAlsoOnScreen() {
        val game = game()
        val push = push(game)
        val ann = game.caller("Ann", 0)
        val bob = game.caller("Bob", 1)
        val cleo = game.caller("Cleo", 2)
        game.setFollow(ann.player, FollowChange(bob.player.id, true))
        push.subscribe(ann)
        push.subscribe(bob)
        push.runPass()

        // Run so that it ended [agoMs] ago
        fun ended(
            dx: Double,
            agoMs: Long = 0,
        ): RunUpload {
            val points = square(dx)
            val shift = now - agoMs - points.last().tMs
            return upload(points.map { it.copy(tMs = it.tMs + shift) })
        }
        val run = ended(0.0)
        game.upload(bob.player, run)
        // Nobody follows Cleo
        game.upload(cleo.player, ended(2_000.0))
        push.mapViewed(ann)
        push.runPass()
        val told = messages().single()
        assertEquals("Bob ran", told.title)
        assertTrue(told.body.startsWith("Claimed ") && told.body.endsWith(" ha"), told.body)
        assertEquals(PushOpenDto(PushScreens.RUN, runId = run.id), told.open)
        push.runPass()
        assertEquals(emptyList(), messages())
        // An old import is no news
        game.upload(bob.player, ended(4_000.0, agoMs = 2 * 86_400_000L))
        push.runPass()
        assertEquals(emptyList(), messages())
        // No longer followed
        game.setFollow(ann.player, FollowChange(bob.player.id, false))
        game.upload(bob.player, ended(6_000.0))
        push.runPass()
        assertEquals(emptyList(), messages())
    }

    @Test
    fun aNewPlayersFirstRunIsPushedToThoseWhoFollowNewPlayers() {
        val game = game()
        val push = push(game)
        val ann = game.caller("Ann", 0)
        val bob = game.caller("Bob", 1)
        game.followNewPlayers(ann.player, true)
        push.subscribe(ann)
        push.subscribe(bob)
        push.runPass()
        now += 60_000
        val cleo = game.caller("Cleo", 2)
        now += 60_000
        val points = square()
        val shift = now - points.last().tMs
        game.upload(cleo.player, upload(points.map { it.copy(tMs = it.tMs + shift) }))
        push.runPass()
        assertEquals("Cleo ran", messages().single().title)
    }

    @Test
    fun aJoinRequestIsPushedOnceAndOpensMyRun() {
        val game = game()
        val push = push(game)
        val ann = game.caller("Ann", 0)
        val bob = game.caller("Bob", 1)
        val mine = game.upload(ann.player, upload(square()))
        now += 60_000
        val theirs = game.upload(bob.player, upload(square(100.0)))
        push.subscribe(ann)
        push.subscribe(bob)
        push.runPass()
        // Bob's run took from Ann before she subscribed: backlog
        assertEquals(emptyList(), messages())
        val request = game.proposeJoin(bob.player, theirs.claim!!.seq, mine.claim!!.seq)
        push.runPass()
        val (endpoint, message) = takeSent().single()
        assertTrue("Ann" in endpoint)
        assertEquals("Bob says you ran together", message.title)
        assertTrue(message.body.endsWith(" ha overlap"))
        assertEquals("join-${request.id}", message.tag)
        assertEquals(PushOpenDto(PushScreens.RUN, runId = mine.runId), message.open)
        push.runPass()
        assertEquals(emptyList(), messages())
        // Accepted: Bob is told, his run opens
        game.acceptJoin(ann.player, request.id)
        push.runPass()
        val accepted = takeSent().single()
        assertTrue("Bob" in accepted.first)
        assertEquals("Ann accepted", accepted.second.title)
        assertEquals("Shared with Ann", accepted.second.body)
        assertEquals(PushOpenDto(PushScreens.RUN, runId = theirs.runId), accepted.second.open)
        push.runPass()
        assertEquals(emptyList(), messages())
    }

    private val proj = LocalProjection(52.5, 13.4)

    private fun proposal(
        xM: Double,
        name: String,
    ) = LandmarkProposal(UUID.randomUUID().toString(), name, "windmill", proj.lon(xM), proj.lat(100.0))

    @Test
    fun aLandmarkProposalIsPushedOnceWithoutTheBacklog() {
        val game = game()
        val push = push(game)
        val ann = game.caller("Ann", 0)
        val lena = game.caller("Lena", 1)
        game.proposeLandmark(lena.player, proposal(0.0, "Old Mill"))
        push.subscribe(ann)
        push.runPass()
        assertEquals(emptyList(), messages())
        val tower = game.proposeLandmark(lena.player, proposal(2_000.0, "Westertoren"))
        push.runPass()
        val message = messages().single()
        assertEquals("Lena proposed Westertoren", message.title)
        assertEquals("Approve it? Tap to vote.", message.body)
        assertEquals("landmark-${tower.id}", message.tag)
        assertEquals(PushOpenDto(PushScreens.LANDMARKS), message.open)
        push.runPass()
        assertEquals(emptyList(), messages())
        // On screen: not pushed, and not later either
        push.mapViewed(ann)
        game.proposeLandmark(lena.player, proposal(4_000.0, "Bridge"))
        push.runPass()
        now += PushService.ON_SCREEN_MS
        push.runPass()
        assertEquals(emptyList(), messages())
    }

    /** [owner]'s photo of the landmark "Old Mill" on their land, approved by [voters]: the landmark's and its picture's id. */
    private fun photoOf(
        game: GameService,
        owner: Caller,
        vararg voters: Caller,
    ): Pair<String, String> {
        game.upload(owner.player, upload(square()))
        val mill = game.proposeLandmark(owner.player, proposal(100.0, "Old Mill"))
        voters.forEach { game.voteLandmark(it.player, mill.id, true) }
        now += 1_000
        val image = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "jpeg", image)
        val picture = UUID.randomUUID().toString()
        val jpeg = Base64.getEncoder().encodeToString(image.toByteArray())
        game.setLandmarkPhoto(owner.player, mill.id, LandmarkPhotoChange(picture, jpeg))
        return mill.id to picture
    }

    @Test
    fun aReactionToMyPhotoIsPushedOncePerPlayerAlsoOnScreen() {
        val game = game()
        val push = push(game)
        val ann = game.caller("Ann", 0)
        val lena = game.caller("Lena", 1)
        val tom = game.caller("Tom", 2)
        val (mill, picture) = photoOf(game, ann, lena, tom)
        game.react(lena.player, picture, "fire")
        push.subscribe(ann)
        push.subscribe(tom)
        push.runPass()
        // Lena's is from before
        assertEquals(emptyList(), messages())
        push.mapViewed(ann)
        game.react(tom.player, picture, "heart")
        push.runPass()
        val (endpoint, message) = takeSent().single()
        assertTrue("Ann" in endpoint)
        assertEquals("Tom reacted ❤️", message.title)
        assertEquals("To your photo of Old Mill", message.body)
        assertEquals("reaction-2", message.tag)
        assertEquals(PushOpenDto(PushScreens.LANDMARK, landmarkId = mill, pictureId = picture), message.open)
        // Changed, taken back and set again, by both: nothing more, after a restart neither
        for (emoji in listOf("wow", null, "clap")) {
            game.react(tom.player, picture, emoji)
            game.react(lena.player, picture, emoji)
            push.runPass()
        }
        push.close()
        game.close()
        push(game()).runPass()
        assertEquals(emptyList(), messages())
    }

    @Test
    fun theFirstReactionAfterTheUpdateIsPushed() {
        // A state as an older server left it: no word of reactions
        val state = GebitesJson.decodeFromString(PushState.serializer(), """{"lastSeq":0,"lastLinkSeq":0}""")
        assertEquals(null, state.reactionIds)
        val game = game()
        val ann = game.caller("Ann", 0)
        val lena = game.caller("Lena", 1)
        val tom = game.caller("Tom", 2)
        push(game).also { it.subscribe(ann) }.close()
        game.withStore { it.putPushState(ann.player.id, GebitesJson.encodeToString(PushState.serializer(), state)) }
        val (_, picture) = photoOf(game, ann, lena, tom)
        game.react(lena.player, picture, "muscle")
        push(game).runPass()
        assertEquals(listOf("Lena reacted 💪"), messages().map { it.title })
    }

    @Test
    fun feedbackAdminsAreToldOfReportsOfOthersOnceToEveryDevice() {
        val feedback = FeedbackStore(tmp.root.resolve("feedback"), clock = { now })
        val first = game()
        val ann = first.caller("Ann", 0)
        val lena = first.caller("Lena", 1)
        val bob = first.caller("Bob", 2)
        val before = push(first, feedback = feedback)
        before.subscribe(ann)
        before.subscribe(bob)
        feedback.save(lena.player, feedback(text = "From before"))
        now += 1
        var (game, push) = restart(first to before, "Ann", true, feedback)
        push.runPass()
        // The backlog from before the start never pushes
        assertEquals(emptyList(), messages())
        // To every device of the admin, also with the map on screen; never to others
        val desktop = assertNotNull(game.authenticateDevice(game.pair(PairRequest(game.createPairing(ann).code)).token))
        push.subscribe(desktop)
        push.mapViewed(ann)
        val bug = feedback(text = "The map\njumps when I pause")
        feedback.save(lena.player, bug)
        push.runPass()
        val sent = takeSent()
        assertEquals(2, sent.size)
        assertTrue(sent.all { "Ann" in it.first })
        val message = sent.first().second
        assertEquals("Bug from Lena", message.title)
        assertEquals("The map jumps when I pause", message.body)
        assertEquals("feedback-${bug.id}", message.tag)
        assertEquals(PushOpenDto(PushScreens.MAP), message.open)
        push.runPass()
        assertEquals(emptyList(), messages())
        // Several at once: one push each, none replacing another; the admin's own report is never told
        feedback.save(ann.player, feedback(text = "Mine"))
        feedback.save(bob.player, feedback(text = "First"))
        now += 1
        feedback.save(lena.player, feedback(text = "Second"))
        push.runPass()
        val both = messages()
        assertEquals(4, both.size)
        assertEquals(
            setOf("Bug from Bob" to "First", "Bug from Lena" to "Second"),
            both.mapTo(HashSet()) { it.title to it.body },
        )
        assertEquals(2, both.mapTo(HashSet()) { it.tag }.size)
        // No longer an admin: nothing; again an admin: only what comes after that start
        now += 1
        restart(game to push, "Ann", false, feedback).let { (g, p) ->
            game = g
            push = p
        }
        feedback.save(lena.player, feedback(text = "Unseen"))
        push.runPass()
        now += 1
        restart(game to push, "Ann", true, feedback).let { (g, p) ->
            game = g
            push = p
        }
        push.runPass()
        assertEquals(emptyList(), messages())
        now += 1
        feedback.save(bob.player, feedback(text = "Seen"))
        push.runPass()
        assertEquals(setOf("Bug from Bob"), messages().mapTo(HashSet()) { it.title })
        // The other kinds, and a report without words
        feedback.save(bob.player, feedback().copy(kind = FeedbackKind.Idea, text = " "))
        push.runPass()
        val idea = messages().toSet().single()
        assertEquals("Idea from Bob" to "No words, only the details", idea.title to idea.body)
        feedback.save(bob.player, feedback().copy(kind = FeedbackKind.Other))
        push.runPass()
        assertEquals(setOf("Feedback from Bob"), messages().mapTo(HashSet()) { it.title })
    }

    @Test
    fun aReportRightAfterTheStartIsTold() {
        val feedback = FeedbackStore(tmp.root.resolve("feedback"), clock = { now })
        val first = game()
        val ann = first.caller("Ann", 0)
        val lena = first.caller("Lena", 1)
        val before = push(first, feedback = feedback)
        before.subscribe(ann)
        feedback.save(lena.player, feedback(text = "Backlog"))
        before.runPass()
        now += 1_000
        val (_, push) = restart(first to before, "Ann", true, feedback)
        // A report before any pass saw Ann as an admin: the pass it starts tells it
        now += 1
        feedback.save(lena.player, feedback(text = "Test report"))
        push.runPass()
        assertEquals(listOf("Test report"), messages().map { it.body })
    }

    @Test
    fun anAdminsToldReportsOutliveARestart() {
        val feedback = FeedbackStore(tmp.root.resolve("feedback"), clock = { now })
        val first = game()
        val ann = first.caller("Ann", 0)
        val lena = first.caller("Lena", 1)
        val none = push(first, feedback = feedback)
        none.subscribe(ann)
        now += 1
        val (game, admin) = restart(first to none, "Ann", true, feedback)
        now += 1
        feedback.save(lena.player, feedback(text = "Told"))
        admin.runPass()
        assertEquals(listOf("Told"), messages().map { it.body })
        // Saved with no pass before the stop: told after the start, the one told before never again
        now += 1
        feedback.save(lena.player, feedback(text = "Untold"))
        now += 1
        val (_, push) = restart(game to admin, "Ann", true, feedback)
        push.runPass()
        assertEquals(listOf("Untold"), messages().map { it.body })
    }

    @Test
    fun aRejectionIsPushedOnceToTheProposerAlsoWithTheMapOnScreen() {
        val game = game()
        val push = push(game)
        val ann = game.caller("Ann", 0)
        val bob = game.caller("Bob", 1)
        val cleo = game.caller("Cleo", 2)
        push.subscribe(ann)
        push.subscribe(bob)
        val tower = game.proposeLandmark(ann.player, proposal(0.0, "Westertoren"))
        push.runPass()
        // Bob is asked for his vote
        assertEquals(listOf("Ann proposed Westertoren"), messages().map { it.title })
        game.voteLandmark(bob.player, tower.id, false)
        game.voteLandmark(cleo.player, tower.id, false)
        push.runPass()
        val (endpoint, message) = takeSent().single()
        assertTrue("Ann" in endpoint)
        assertEquals("Westertoren was rejected", message.title)
        assertEquals("2 players voted no.", message.body)
        assertEquals("landmark-${tower.id}", message.tag)
        assertEquals(PushOpenDto(PushScreens.LANDMARKS), message.open)
        push.runPass()
        assertEquals(emptyList(), messages())
        // With the map on screen too: nothing on the map says it
        push.mapViewed(ann)
        val bridge = game.proposeLandmark(ann.player, proposal(4_000.0, "Bridge"))
        push.runPass()
        messages()
        game.voteLandmark(bob.player, bridge.id, false)
        game.voteLandmark(cleo.player, bridge.id, false)
        push.runPass()
        assertEquals(listOf("Bridge was rejected"), messages().map { it.title })
    }

    @Test
    fun theSeasonIsFinalOnceForAPlayerWhoScored() {
        val nov = Season(2026, 11)
        now = nov.startMs + 19 * DAY
        val game = game()
        val push = push(game)
        val ann = game.caller("Ann", 0)
        val bob = game.caller("Bob", 1)
        game.upload(ann.player, upload(square()))
        push.subscribe(ann)
        push.subscribe(bob)
        now = nov.finalAtMs - 1
        push.runPass()
        assertEquals(emptyList(), messages())
        now = nov.finalAtMs + 60_000
        push.runPass()
        // Bob scored nothing: only Ann
        val (endpoint, message) = takeSent().single()
        assertTrue("Ann" in endpoint)
        assertEquals("November is final", message.title)
        assertEquals("Your rank: 1. ", message.body.substringBefore("Your points"))
        assertEquals("season-2026-11", message.tag)
        assertEquals(PushOpenDto(PushScreens.RECAP, season = "2026-11"), message.open)
        now += 60_000
        push.runPass()
        assertEquals(emptyList(), messages())
    }

    @Test
    fun theSeasonIsPushedAlsoWithTheMapOnScreen() {
        // The web app has no wrap-up card: the push is the only place the result shows
        val nov = Season(2026, 11)
        now = nov.startMs + 19 * DAY
        val game = game()
        val push = push(game)
        val ann = game.caller("Ann", 0)
        game.upload(ann.player, upload(square()))
        push.subscribe(ann)
        now = nov.finalAtMs + 60_000
        push.mapViewed(ann)
        push.runPass()
        assertEquals("November is final", messages().single().title)
    }

    @Test
    fun aDeviceWithoutASubscriptionOnScreenDoesNotQuietThePhone() {
        val game = game()
        val push = push(game)
        val ann = game.caller("Ann", 0)
        val bob = game.caller("Bob", 1)
        val desktop = assertNotNull(game.authenticateDevice(game.pair(PairRequest(game.createPairing(ann).code)).token))
        game.upload(ann.player, upload(square()))
        val phone = push.subscribe(ann)
        // A desktop tab shows the map, without push turned on there
        push.mapViewed(desktop)
        now += 60_000
        game.upload(bob.player, upload(square(100.0)))
        push.runPass()
        val (endpoint, message) = takeSent().single()
        assertEquals(phone.endpoint, endpoint)
        assertTrue(message.title.startsWith("Bob took "), message.title)
    }

    @Test
    fun theDeviceOnScreenIsQuietTheOthersAreTold() {
        val game = game()
        val push = push(game)
        val ann = game.caller("Ann", 0)
        val lena = game.caller("Lena", 1)
        val desktop = assertNotNull(game.authenticateDevice(game.pair(PairRequest(game.createPairing(ann).code)).token))
        val phone = push.subscribe(ann)
        val tab = push.subscribe(desktop)
        push.mapViewed(desktop)
        game.proposeLandmark(lena.player, proposal(0.0, "Old Mill"))
        push.runPass()
        val (endpoint, message) = takeSent().single()
        assertEquals(phone.endpoint, endpoint)
        assertEquals("Lena proposed Old Mill", message.title)
        // Told: not to the tab later either
        now += PushService.ON_SCREEN_MS
        push.runPass()
        assertEquals(emptyList(), messages())
        // Both on screen: nothing sent, still told
        push.mapViewed(ann)
        push.mapViewed(desktop)
        game.proposeLandmark(lena.player, proposal(2_000.0, "Bridge"))
        push.runPass()
        now += PushService.ON_SCREEN_MS
        push.runPass()
        assertEquals(emptyList(), messages())
        // What the map does not say goes to both
        push.mapViewed(desktop)
        val mine = game.upload(ann.player, upload(square()))
        now += 60_000
        val theirs = game.upload(lena.player, upload(square(100.0)))
        game.proposeJoin(lena.player, theirs.claim!!.seq, mine.claim!!.seq)
        push.runPass()
        val joins = takeSent().filter { it.second.title == "Lena says you ran together" }.map { it.first }.toSet()
        assertEquals(setOf(phone.endpoint, tab.endpoint), joins)
    }

    @Test
    fun aSubscriptionRefusedAgainAndAgainIsDropped() {
        val game = game()
        val push = push(game)
        val ann = game.caller("Ann", 0)
        push.subscribe(ann)
        var n = 0
        val fetchOne = {
            n++
            push.fetched(FetchNotice(ann.player.id, Imports.SOURCE_POLAR, "k$n", 5_000.0, runId = "run-$n"))
            push.runPass()
        }
        val left = { game.withStore { it.loadPushSubscriptions() }.size }
        // Too many requests is no refusal, a success starts the count again
        status = { 429 }
        repeat(PushService.MAX_FAILURES) { fetchOne() }
        status = { 403 }
        repeat(PushService.MAX_FAILURES - 1) { fetchOne() }
        status = { 201 }
        fetchOne()
        status = { 403 }
        repeat(PushService.MAX_FAILURES - 1) { fetchOne() }
        assertEquals(1, left())
        fetchOne()
        assertEquals(0, left())
    }

    @Test
    fun goneSubscriptionsAreDroppedOtherFailuresKeepThem() {
        val game = game()
        val push = push(game)
        val ann = game.caller("Ann", 0)
        val lena = game.caller("Lena", 1)
        val gone = push.subscribe(ann, 1)
        val failing = push.subscribe(ann, 2)
        status = { if (it == gone.endpoint) 410 else 503 }
        game.proposeLandmark(lena.player, proposal(0.0, "Old Mill"))
        push.runPass()
        assertEquals(2, takeSent().size)
        val left = game.withStore { it.loadPushSubscriptions() }.map { it.endpoint }
        assertEquals(listOf(failing.endpoint), left)
        // Not sent again: what was told stays told
        status = { 201 }
        push.runPass()
        assertEquals(emptyList(), messages())
        // An unreachable push service is no failure of the pass
        val sender = PushSender { throw IOException("unreachable") }
        val broken = PushService(game, "https://gebites.example", sender, { now }).also { open += it }
        game.proposeLandmark(lena.player, proposal(2_000.0, "Bridge"))
        broken.runPass()
        assertEquals(listOf(failing.endpoint), game.withStore { it.loadPushSubscriptions() }.map { it.endpoint })
    }

    @Test
    fun aFailingPushSkipsOnlyItself() {
        val game = game()
        val ann = game.caller("Ann", 0)
        val bob = game.caller("Bob", 1)
        val lena = game.caller("Lena", 2)
        var calls = 0
        val sender =
            PushSender { request ->
                calls++
                if ("Ann" in request.endpoint) throw IllegalStateException("broken")
                sent += request.endpoint to PushMessageDto("", "", "", PushOpenDto(PushScreens.MAP))
                201
            }
        val push = PushService(game, "https://gebites.example", sender, { now }).also { open += it }
        push.subscribe(ann)
        push.subscribe(bob)
        game.proposeLandmark(lena.player, proposal(0.0, "Old Mill"))
        game.proposeLandmark(lena.player, proposal(2_000.0, "Bridge"))
        push.runPass()
        assertEquals(4, calls)
        assertEquals(2, takeSent().count { "Bob" in it.first })
        assertEquals(2, game.withStore { it.loadPushSubscriptions() }.size)
    }

    @Test
    fun signingADeviceOutRemovesItsSubscriptions() {
        val game = game()
        val push = push(game)
        val ann = game.caller("Ann", 0)
        val paired = game.pair(PairRequest(game.createPairing(ann).code))
        val web = assertNotNull(game.authenticateDevice(paired.token))
        push.subscribe(ann)
        val other = push.subscribe(web)
        game.revokeDevice(ann, ann.deviceId)
        assertEquals(listOf(other.endpoint), game.withStore { it.loadPushSubscriptions() }.map { it.endpoint })
        push.unsubscribe(web, PushUnsubscribeDto(other.endpoint))
        push.unsubscribe(web, PushUnsubscribeDto(other.endpoint))
        assertEquals(emptyList(), game.withStore { it.loadPushSubscriptions() })
    }

    @Test
    fun subscriptionsAreCheckedAndLimited() {
        val game = game()
        val push = push(game)
        val ann = game.caller("Ann", 0)
        val good = Browser("https://web.push.apple.com/QGuQyavXutnMH8A").subscription()

        fun refused(sub: PushSubscriptionDto) {
            val e = assertFailsWith<ApiException> { push.subscribe(ann, sub) }
            assertEquals(400 to "bad_subscription", e.status to e.code)
        }
        refused(good.copy(endpoint = "http://web.push.apple.com/x"))
        refused(good.copy(endpoint = "https://evil.example/x"))
        refused(good.copy(endpoint = "https://push.apple.com.evil.example/x"))
        refused(good.copy(endpoint = "https://web.push.apple.com:8443/x"))
        refused(good.copy(endpoint = "https://web.push.apple.com:443/x"))
        refused(good.copy(endpoint = "https://user@web.push.apple.com/x"))
        refused(good.copy(endpoint = "https://web.push.apple.com/" + "x".repeat(PushService.MAX_ENDPOINT_CHARS)))
        refused(good.copy(p256dh = WebPush.encode(ByteArray(65))))
        refused(good.copy(p256dh = "not base64!"))
        refused(good.copy(auth = WebPush.encode(ByteArray(15))))
        push.subscribe(ann, good)
        for (host in listOf(
            "fcm.googleapis.com",
            "updates.push.services.mozilla.com",
            "wns2-par02p.notify.windows.com",
        )) {
            push.subscribe(ann, good.copy(endpoint = "https://$host/x"))
        }
        repeat(PushService.MAX_SUBSCRIPTIONS) {
            now += 1
            push.subscribe(ann, good.copy(endpoint = "https://fcm.googleapis.com/fcm/send/$it"))
        }
        val kept = game.withStore { it.loadPushSubscriptions() }.map { it.endpoint }
        assertEquals((0 until PushService.MAX_SUBSCRIPTIONS).map { "https://fcm.googleapis.com/fcm/send/$it" }, kept)
        // Off: no key, no subscription
        val off = push(game, publicUrl = null)
        assertEquals("push_off", assertFailsWith<ApiException> { off.publicKey() }.code)
        assertEquals("push_off", assertFailsWith<ApiException> { off.subscribe(ann, good) }.code)
    }

    @Test
    fun theKeysSurviveARestart() {
        val game = game()
        val key = push(game).publicKey()
        assertEquals(65, WebPush.decode(key.publicKey)?.size)
        assertEquals(key, push(game).publicKey())
    }

    @Test
    fun runsTheChecksFetchedArePushedUnlessOnScreen() {
        val game = game()
        val push = push(game)
        val ann = game.caller("Ann", 0)
        push.subscribe(ann)
        val imported =
            FetchNotice(ann.player.id, Imports.SOURCE_POLAR, "abc", 5_230.0, runId = "polar-run", claimM2 = 42_000.0)
        push.fetched(imported)
        push.fetched(
            FetchNotice(
                ann.player.id,
                Imports.SOURCE_GARMIN,
                "7",
                3_000.0,
                skipped = FetchOutcomes.SKIPPED_FAST,
                kmh = 31,
                untilMs = now + DAY,
            ),
        )
        push.runPass()
        val (polar, garmin) = messages()
        assertEquals("Polar run imported", polar.title)
        assertEquals("5.23 km · +4.20 ha", polar.body)
        assertEquals(PushOpenDto(PushScreens.RUN, runId = "polar-run"), polar.open)
        assertEquals("Garmin run skipped", garmin.title)
        assertEquals("Looks like a ride (31 km/h). You can still import it until Dec 7, 12:00.", garmin.body)
        assertEquals(PushOpenDto(PushScreens.IMPORT), garmin.open)
        push.mapViewed(ann)
        push.fetched(imported)
        push.runPass()
        assertEquals(emptyList(), messages())
    }

    /** What a background check tells about [points] uploaded for [caller]. */
    private fun GameService.fetch(
        caller: Caller,
        points: List<TrackPoint>,
    ): FetchNotice {
        val up = upload(points)
        val run = RecordedRun(up.id, up.startedAtMs, up.endedAtMs, pathLengthM(points), points)
        val result = upload(caller.player, up)
        return assertNotNull(
            fetchNotice(caller.player.id, Imports.SOURCE_POLAR, "k", FetchResult.Imported(run, result)),
        )
    }

    @Test
    fun aFetchedRunThatLeftItsLoopOpenAsksToCloseIt() {
        val game = game()
        val push = push(game)
        val ann = game.caller("Ann", 0)
        push.subscribe(ann)
        val notice = game.fetch(ann, lateStart())
        push.fetched(notice)
        push.runPass()
        val message = messages().single()
        assertEquals("Close the loop of your Polar run?", message.title)
        assertEquals(
            "1.11 km · no loop closed. You ended 91 m from your start. Closing it adds 9.00 ha.",
            message.body,
        )
        assertEquals(PushOpenDto(PushScreens.RUN, runId = assertNotNull(notice.runId)), message.open)
        // Closed by hand meanwhile: nothing to ask
        game.closeRun(ann.player, assertNotNull(notice.runId))
        push.fetched(notice)
        push.runPass()
        assertEquals(
            "Polar run imported" to "1.11 km",
            messages().single().let { it.title to it.body },
        )
    }

    @Test
    fun aFetchedRunSaysWhatItTook() {
        val game = game()
        val push = push(game)
        val ann = game.caller("Ann", 0)
        val bob = game.caller("Bob", 1)
        game.upload(bob.player, upload(square().map { it.copy(tMs = it.tMs - 5 * DAY) }))
        now += DAY
        push.subscribe(ann)
        push.fetched(game.fetch(ann, square()))
        push.runPass()
        val message = messages().single()
        assertEquals("Polar run imported", message.title)
        assertTrue(message.body.startsWith("0.80 km · +4.00 ha · 4.00 ha from Bob"), message.body)
        // An out and back has no loop to close
        push.fetched(game.fetch(ann, outAndBack()))
        push.runPass()
        assertEquals("0.60 km · no loop closed", messages().single().body)
    }

    @Test
    fun textsAreTheApps() {
        assertEquals("0.42", PushService.formatHa(4_200.0))
        assertEquals("12.3", PushService.formatHa(123_000.0))
        assertEquals("123", PushService.formatHa(1_230_000.0))
        assertEquals("9.9", PushService.formatPoints(99))
        assertEquals("1,284", PushService.formatPoints(12_845))
        assertEquals(
            listOf("1st", "2nd", "3rd", "11th", "22nd"),
            listOf(1, 2, 3, 11, 22).map(PushService::formatOrdinal),
        )
        val names = mapOf("a" to "Ann", "b" to "Bob", "c" to "Cat")
        assertEquals("Ann", PushService.namesOf(listOf("a"), names))
        assertEquals("Ann and Bob", PushService.namesOf(listOf("a", "b"), names))
        assertEquals("Ann, Bob and Someone", PushService.namesOf(listOf("a", "b", "x"), names))
    }

    private companion object {
        const val DAY = 24 * 60 * 60 * 1000L
    }
}
