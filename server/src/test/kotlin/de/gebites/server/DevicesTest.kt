package de.gebites.server

import de.gebites.core.api.DeviceDto
import de.gebites.core.api.DeviceLimits
import de.gebites.core.api.PairRequest
import de.gebites.core.api.RegisterRequest
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Several devices per player (concept rules 22 to 25): labels, pairing codes, the device list and signing out. */
class DevicesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-06 12:00 UTC */
    private var now = 1_796_558_400_000L
    private val open = ArrayList<GameService>()
    private val path get() = tmp.root.resolve("g.db").path

    private fun service(): GameService = GameService(Store.open(path), INVITE, { now }).also { open += it }

    @After
    fun close() {
        open.forEach { it.close() }
    }

    /** Closes every service and starts a new one on the same database, as a restart does. */
    private fun restart(): GameService {
        open.forEach { it.close() }
        open.clear()
        return service()
    }

    private fun assertApi(
        status: Int,
        code: String,
        block: () -> Unit,
    ) {
        val e = assertFailsWith<ApiException> { block() }
        assertEquals(status to code, e.status to e.code)
    }

    private fun GameService.caller(token: String): Caller = assertNotNull(authenticateDevice(token))

    private fun GameService.labels(token: String) = devices(caller(token)).map { it.label }

    @Test
    fun registeringKeepsTheDevicesLabel() {
        val s = service()
        val ann = s.register(RegisterRequest("Ann", 0, INVITE, deviceLabel = "  Pixel 8\n"))
        assertEquals(listOf("Pixel 8"), s.labels(ann.token))
        val bob = s.register(RegisterRequest("Bob", 1, INVITE, deviceLabel = " "))
        assertEquals(listOf(DeviceLimits.DEFAULT_LABEL), s.labels(bob.token))
        val cat = s.register(RegisterRequest("Cat", 2, INVITE))
        assertEquals(listOf(DeviceLimits.DEFAULT_LABEL), s.labels(cat.token))
        val long = "x".repeat(DeviceLimits.MAX_LABEL + 10)
        val dan = s.register(RegisterRequest("Dan", 3, INVITE, deviceLabel = long))
        assertEquals(listOf("x".repeat(DeviceLimits.MAX_LABEL)), s.labels(dan.token))
        // A retried registration is another device with its own label
        val eve = s.register(RegisterRequest("Eve", 4, INVITE, REG, deviceLabel = "Old"))
        val again = s.register(RegisterRequest("Eve", 4, INVITE, REG, deviceLabel = "New"))
        assertEquals(listOf("New", "Old"), s.labels(again.token))
        assertEquals(eve.player, again.player)
        // Kept across a restart
        assertEquals(listOf("Pixel 8"), restart().labels(ann.token))
    }

    @Test
    fun labelsAreCleanedAndCutWhole() {
        assertEquals("Pixel 8", deviceLabel("\tPixel\u0000 8 "))
        assertEquals(DeviceLimits.DEFAULT_LABEL, deviceLabel(null))
        // A surrogate pair across the cut is dropped whole
        val label = deviceLabel("x".repeat(DeviceLimits.MAX_LABEL - 1) + "🏃")
        assertEquals("x".repeat(DeviceLimits.MAX_LABEL - 1), label)
    }

    @Test
    fun aHandoverKeepsTheLabel() {
        val s = service()
        val ann = s.register(RegisterRequest("Ann", 0, INVITE))
        Store.open(path).use { it.putHandover(Handover(ann.player.id, sha256("handover42"), now + 60_000)) }
        val t = restart()
        val again = t.register(RegisterRequest("Ann", 0, "handover42", deviceLabel = "Tablet"))
        assertEquals(listOf("Tablet", DeviceLimits.DEFAULT_LABEL), t.labels(again.token))
    }

    @Test
    fun aPairingCodeAddsADeviceOfTheSamePlayerOnce() {
        val s = service()
        val ann = s.register(RegisterRequest("Ann", 0, INVITE, deviceLabel = "Pixel 8"))
        s.register(RegisterRequest("Bob", 1, INVITE))
        val pairing = s.createPairing(s.caller(ann.token))
        assertEquals(DeviceLimits.PAIRING_CODE_LENGTH, pairing.code.length)
        assertTrue(pairing.code.all { it in CODE_ALPHABET }, pairing.code)
        assertEquals(now + DeviceLimits.PAIRING_VALID_MS, pairing.untilMs)
        // Only the hash is stored
        Store.open(path).use { assertEquals(listOf(sha256(pairing.code)), it.loadPairings().map { p -> p.codeHash }) }
        // Case, spaces and dashes do not matter
        val typed =
            pairing.code
                .uppercase()
                .chunked(4)
                .joinToString(" - ")
        now += 1_000
        val joined = s.pair(PairRequest(typed, " Firefox on Linux "))
        assertEquals(ann.player, joined.player)
        assertNotEquals(ann.token, joined.token)
        assertEquals(ann.player.id, s.authenticate(joined.token)?.id)
        assertEquals(ann.player.id, s.authenticate(ann.token)?.id)
        assertEquals(listOf("Firefox on Linux", "Pixel 8"), s.labels(joined.token))
        // Once only, also after a restart
        assertApi(403, "bad_code") { s.pair(PairRequest(pairing.code)) }
        val t = restart()
        assertApi(403, "bad_code") { t.pair(PairRequest(pairing.code, pairingId = REG)) }
        assertEquals(ann.player.id, t.authenticate(joined.token)?.id)
        assertEquals(2, t.players().size)
    }

    @Test
    fun aPairingCodeExpires() {
        val s = service()
        val ann = s.register(RegisterRequest("Ann", 0, INVITE))
        val pairing = s.createPairing(s.caller(ann.token))
        now += DeviceLimits.PAIRING_VALID_MS + 1
        assertApi(403, "bad_code") { s.pair(PairRequest(pairing.code)) }
        // Valid up to its last millisecond
        val again = s.createPairing(s.caller(ann.token))
        now += DeviceLimits.PAIRING_VALID_MS
        assertEquals(ann.player, s.pair(PairRequest(again.code)).player)
    }

    @Test
    fun wrongPairingCodesAreLimitedApartFromInviteCodes() {
        val s = service()
        val ann = s.register(RegisterRequest("Ann", 0, INVITE))
        val pairing = s.createPairing(s.caller(ann.token))
        repeat(8) { assertApi(403, "bad_code") { s.pair(PairRequest("abcd${it + 2}efg"), "1.2.3.4") } }
        assertApi(403, "bad_code") { s.pair(PairRequest("not a code at all"), "1.2.3.4") }
        assertApi(403, "bad_code") { s.pair(PairRequest(""), "1.2.3.4") }
        // The tenth failure was counted: the right code is refused now, from that client only
        assertApi(429, "rate_limited") { s.pair(PairRequest(pairing.code), "1.2.3.4") }
        // Joining with the invite code is not blocked by guessed pairing codes
        s.register(RegisterRequest("Bob", 1, INVITE), "1.2.3.4")
        assertEquals(ann.player, s.pair(PairRequest(pairing.code), "5.6.7.8").player)
    }

    @Test
    fun aDeviceSignedOutCannotComeBackThroughTheRetry() {
        val s = service()
        val ann = s.register(RegisterRequest("Ann", 0, INVITE))
        val code = s.createPairing(s.caller(ann.token)).code
        val intruder = s.pair(PairRequest(code, "Web", REG))
        val id = s.devices(s.caller(intruder.token)).first { it.current }.id
        s.revokeDevice(s.caller(ann.token), id)
        assertApi(403, "bad_code") { s.pair(PairRequest(code, "Web", REG)) }
        // After a restart too
        val t = restart()
        assertApi(403, "bad_code") { t.pair(PairRequest(code, "Web", REG)) }
        assertEquals(1, t.devices(t.caller(ann.token)).size)
    }

    @Test
    fun aDeviceSignedOutMeanwhileSignsNoOtherOut() {
        val s = service()
        val ann = s.register(RegisterRequest("Ann", 0, INVITE))
        val web = s.pair(PairRequest(s.createPairing(s.caller(ann.token)).code))
        val webCaller = s.caller(web.token)
        val annDevice = s.devices(s.caller(ann.token)).first { it.current }.id
        s.revokeDevice(s.caller(ann.token), s.devices(webCaller).first { it.current }.id)
        assertApi(401, "unauthorized") { s.revokeDevice(webCaller, annDevice) }
        assertEquals(ann.player.id, s.authenticate(ann.token)?.id)
    }

    @Test
    fun aDeviceRetriesWithItsPairingId() {
        val s = service()
        val ann = s.register(RegisterRequest("Ann", 0, INVITE))
        val code = s.createPairing(s.caller(ann.token)).code
        assertApi(400, "bad_json") { s.pair(PairRequest(code, pairingId = REG.uppercase())) }
        val first = s.pair(PairRequest(code, "Web", REG))
        now += 5 * 60_000L
        // The answer got lost: the same device asks again
        val again = s.pair(PairRequest(code, "Web", REG))
        assertEquals(ann.player, again.player)
        assertNotEquals(first.token, again.token)
        assertEquals(ann.player.id, s.authenticate(first.token)?.id)
        assertEquals(ann.player.id, s.authenticate(again.token)?.id)
        // Another device, or none, cannot
        assertApi(403, "bad_code") { s.pair(PairRequest(code, pairingId = OTHER)) }
        assertApi(403, "bad_code") { s.pair(PairRequest(code)) }
        // After a restart too, while the code's validity after its use lasts
        val t = restart()
        assertEquals(ann.player, t.pair(PairRequest(code, "Web", REG)).player)
        now += 5 * 60_000L + 1
        assertApi(403, "bad_code") { t.pair(PairRequest(code, "Web", REG)) }
        assertEquals(4, t.devices(t.caller(ann.token)).size)
    }

    @Test
    fun myDevicesListTheCurrentOneFirstThenTheLatest() {
        val s = service()
        val ann = s.register(RegisterRequest("Ann", 0, INVITE, deviceLabel = "Phone A"))
        val bob = s.register(RegisterRequest("Bob", 1, INVITE))
        now += 60_000
        val web = s.pair(PairRequest(s.createPairing(s.caller(ann.token)).code, "Web"))
        now += 60_000
        val tablet = s.pair(PairRequest(s.createPairing(s.caller(ann.token)).code, "Tablet"))
        val mine = s.devices(s.caller(web.token))
        assertEquals(listOf("Web", "Tablet", "Phone A"), mine.map { it.label })
        assertEquals(listOf(true, false, false), mine.map { it.current })
        assertEquals(s.caller(web.token).deviceId, mine[0].id)
        assertEquals(listOf(now - 60_000, now, now - 120_000), mine.map { it.createdAtMs })
        // Ann's phone is used later than the others: it comes before them, after the current one
        now += 2 * 60 * 60_000L
        s.authenticate(ann.token)
        assertEquals(listOf("Tablet", "Phone A", "Web"), s.devices(s.caller(tablet.token)).map { it.label })
        // Only mine, named by short ids
        assertEquals(listOf(DeviceLimits.DEFAULT_LABEL), s.labels(bob.token))
        assertTrue(s.devices(s.caller(ann.token)).all { it.id.matches(Regex("[0-9a-f]{16}")) })
    }

    @Test
    fun aDeviceSignsAnotherOrItselfOut() {
        val s = service()
        val ann = s.register(RegisterRequest("Ann", 0, INVITE, deviceLabel = "Phone"))
        val bob = s.register(RegisterRequest("Bob", 1, INVITE))
        val web = s.pair(PairRequest(s.createPairing(s.caller(ann.token)).code, "Web"))
        val webId = s.caller(web.token).deviceId
        // Not mine, or no device at all
        assertApi(404, "no_device") { s.revokeDevice(s.caller(bob.token), webId) }
        assertApi(404, "no_device") { s.revokeDevice(s.caller(ann.token), "nope") }
        assertEquals(ann.player.id, s.authenticate(web.token)?.id)
        val left = s.revokeDevice(s.caller(ann.token), webId)
        assertEquals(listOf("Phone"), left.map { it.label })
        assertTrue(left.single().current)
        assertNull(s.authenticate(web.token))
        assertApi(404, "no_device") { s.revokeDevice(s.caller(ann.token), webId) }
        // Signing out this device: the list without it
        val laptop = s.pair(PairRequest(s.createPairing(s.caller(ann.token)).code, "Laptop"))
        val remaining = s.revokeDevice(s.caller(laptop.token), s.caller(laptop.token).deviceId)
        assertEquals(listOf(DeviceDto(s.caller(ann.token).deviceId, "Phone", now, now)), remaining)
        assertNull(s.authenticate(laptop.token))
        // Gone after a restart too
        val t = restart()
        assertNull(t.authenticate(web.token))
        assertNull(t.authenticate(laptop.token))
        assertEquals(ann.player.id, t.authenticate(ann.token)?.id)
    }

    @Test
    fun signingADeviceOutDropsTheCodesItMade() {
        val s = service()
        val ann = s.register(RegisterRequest("Ann", 0, INVITE))
        val web = s.pair(PairRequest(s.createPairing(s.caller(ann.token)).code, "Web"))
        val fromWeb = s.createPairing(s.caller(web.token)).code
        val fromPhone = s.createPairing(s.caller(ann.token)).code
        s.revokeDevice(s.caller(ann.token), s.caller(web.token).deviceId)
        assertApi(403, "bad_code") { s.pair(PairRequest(fromWeb)) }
        assertEquals(ann.player, restart().pair(PairRequest(fromPhone)).player)
    }

    @Test
    fun aPlayerHoldsAFewOpenCodesAtMost() {
        val s = service()
        val ann = s.register(RegisterRequest("Ann", 0, INVITE))
        val codes =
            (0..GameService.MAX_OPEN_PAIRINGS).map {
                now += 1_000
                s.createPairing(s.caller(ann.token)).code
            }
        assertEquals(codes.size, codes.toSet().size)
        Store.open(path).use { assertEquals(GameService.MAX_OPEN_PAIRINGS, it.loadPairings().size) }
        // The oldest was dropped, the others work
        assertApi(403, "bad_code") { s.pair(PairRequest(codes.first())) }
        codes.drop(1).forEach { assertEquals(ann.player, s.pair(PairRequest(it)).player) }
        // Stale codes are dropped when the next one is made
        now += 2 * DeviceLimits.PAIRING_VALID_MS
        s.createPairing(s.caller(ann.token))
        Store.open(path).use { assertEquals(1, it.loadPairings().size) }
    }

    @Test
    fun theLastUseIsNotedAtMostHourly() {
        val s = service()
        val created = now
        val ann = s.register(RegisterRequest("Ann", 0, INVITE))

        fun stored() = Store.open(path).use { it.scalar("SELECT last_seen_at FROM tokens").toLong() }

        fun listed() = s.devices(s.caller(ann.token)).single().lastSeenAtMs
        assertEquals(created, stored())
        now += 59 * 60_000L
        assertEquals(created, listed())
        assertEquals(created, stored())
        now += 60_000L
        assertEquals(now, listed())
        assertEquals(now, stored())
        val seen = now
        now += 30 * 60_000L
        assertEquals(seen, listed())
        val t = restart()
        assertEquals(seen, t.devices(t.caller(ann.token)).single().lastSeenAtMs)
    }

    private companion object {
        const val INVITE = "secret code"
        const val REG = "2f1c8f8e-5d6a-4b8e-9f3a-0c1d2e3f4a5b"
        const val OTHER = "3f1c8f8e-5d6a-4b8e-9f3a-0c1d2e3f4a5b"
    }
}
