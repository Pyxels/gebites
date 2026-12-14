package de.gebites.app.ui

import de.gebites.app.net.ApiError
import de.gebites.core.api.DeviceDto
import de.gebites.core.api.DeviceErrors
import de.gebites.core.api.DeviceLimits
import de.gebites.core.api.PairingCodeDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DevicesControllerTest {
    private val now = 1_000_000_000L
    private val me = DeviceDto("d1", "Pixel 8", 100, 900, current = true)
    private val laptop = DeviceDto("d2", "Firefox on Linux", 200, 800)
    private val tablet = DeviceDto("d3", "Samsung SM-X200", 300)

    private class FakeServer : DeviceServer {
        var list: MutableList<DeviceDto> = mutableListOf()
        var fail: ApiError? = null
        var revokeFail: ApiError? = null
        var codeUntil = 0L
        val revoked = ArrayList<String>()
        var listed = 0
        var codes = 0

        override suspend fun devices(): List<DeviceDto> {
            listed++
            fail?.let { throw it }
            return list.toList()
        }

        override suspend fun revoke(id: String): List<DeviceDto> {
            revokeFail?.let { throw it }
            revoked += id
            list.removeAll { it.id == id }
            return list.toList()
        }

        override suspend fun pairingCode(): PairingCodeDto {
            fail?.let { throw it }
            codes++
            return PairingCodeDto("abcd234$codes", codeUntil)
        }
    }

    private fun withDevices(block: suspend (DevicesController, FakeServer) -> Unit) =
        runBlocking {
            val scope = CoroutineScope(coroutineContext + Job())
            val server = FakeServer()
            block(DevicesController(scope, server) { now }, server)
            scope.cancel()
        }

    private suspend fun DevicesController.settled(): DevicesUi =
        withTimeout(10_000) {
            ui.first { !it.loading && it.signingOut == null && it.pairing?.loading != true }
        }

    @Test
    fun theListShowsThisDeviceFirstThenTheLastUsed() =
        withDevices { c, server ->
            server.list = mutableListOf(tablet, laptop, me)
            c.open()
            assertEquals(listOf(me, laptop, tablet), c.settled().devices)
        }

    @Test
    fun noAnswerSaysOnlineOnlyAndTryAgainLoads() =
        withDevices { c, server ->
            server.fail = ApiError.Network(IOException("down"))
            c.open()
            val ui = c.settled()
            assertNull(ui.devices)
            assertEquals(DevicesError.Offline, ui.error)
            server.fail = null
            server.list = mutableListOf(me)
            c.load()
            val again = c.settled()
            assertEquals(listOf(me), again.devices)
            assertNull(again.error)
        }

    @Test
    fun signedOutAndOtherErrorsAreToldApart() =
        withDevices { c, server ->
            server.fail = ApiError.Http(401, "unauthorized")
            c.open()
            assertEquals(DevicesError.SignedOut, c.settled().error)
            server.fail = ApiError.Http(500, "http_500")
            c.load()
            assertEquals(DevicesError.Failed, c.settled().error)
        }

    @Test
    fun signOutAsksFirstAndTheListBecomesTheAnswer() =
        withDevices { c, server ->
            server.list = mutableListOf(me, laptop, tablet)
            c.open()
            c.settled()
            // Not this device: it has no Sign out
            c.requestSignOut(me)
            assertNull(c.ui.value.confirm)
            c.requestSignOut(laptop)
            assertEquals(laptop, c.ui.value.confirm)
            c.cancelSignOut()
            assertNull(c.ui.value.confirm)
            assertTrue(server.revoked.isEmpty())
            c.requestSignOut(laptop)
            c.confirmSignOut()
            assertNull(c.ui.value.confirm)
            assertEquals(listOf(me, tablet), c.settled().devices)
            assertEquals(listOf("d2"), server.revoked)
        }

    @Test
    fun aDeviceGoneMeanwhileLoadsTheListAgain() =
        withDevices { c, server ->
            server.list = mutableListOf(me, laptop)
            c.open()
            c.settled()
            server.revokeFail = ApiError.Http(404, DeviceErrors.NO_DEVICE)
            server.list = mutableListOf(me)
            val before = server.listed
            c.requestSignOut(laptop)
            c.confirmSignOut()
            val ui = withTimeout(10_000) { c.ui.first { it.devices == listOf(me) && !it.loading } }
            assertNull(ui.signOutError)
            assertTrue(server.listed > before)
        }

    @Test
    fun aFailedSignOutKeepsTheList() =
        withDevices { c, server ->
            server.list = mutableListOf(me, laptop)
            c.open()
            c.settled()
            server.revokeFail = ApiError.Network(IOException("down"))
            c.requestSignOut(laptop)
            c.confirmSignOut()
            val ui = withTimeout(10_000) { c.ui.first { it.signOutError != null } }
            assertEquals(DevicesError.Offline, ui.signOutError)
            assertEquals(listOf(me, laptop), ui.devices)
        }

    @Test
    fun addADeviceShowsACodeAndNewCodeReplacesIt() =
        withDevices { c, server ->
            server.list = mutableListOf(me)
            server.codeUntil = now + DeviceLimits.PAIRING_VALID_MS
            c.open()
            c.newCode()
            val first = c.settled().pairing
            assertEquals("abcd2341", first?.code)
            assertEquals(now + DeviceLimits.PAIRING_VALID_MS, first?.validUntilMs)
            c.newCode()
            withTimeout(10_000) { c.ui.first { it.pairing?.code == "abcd2342" } }
            // Done: the code goes and the list loads again (a device may have joined)
            server.list = mutableListOf(me, laptop)
            c.closePairing()
            val ui = c.settled()
            assertNull(ui.pairing)
            assertEquals(listOf(me, laptop), ui.devices)
        }

    @Test
    fun noCodeWithoutAnAnswer() =
        withDevices { c, server ->
            server.fail = ApiError.Network(IOException("down"))
            c.newCode()
            val pairing = c.settled().pairing
            assertNull(pairing?.code)
            assertEquals(DevicesError.Offline, pairing?.error)
        }

    @Test
    fun openingAgainForgetsTheCodeAndTheQuestion() =
        withDevices { c, server ->
            server.list = mutableListOf(me, laptop)
            server.codeUntil = now + 60_000
            c.open()
            c.newCode()
            c.settled()
            c.requestSignOut(laptop)
            c.open()
            val ui = c.settled()
            assertNull(ui.pairing)
            assertNull(ui.confirm)
        }

    @Test
    fun theCodeRunsOutOnThisPhonesClock() {
        val valid = DeviceLimits.PAIRING_VALID_MS
        // The server's time when it agrees with the phone
        assertEquals(now + 540_000, DevicesController.pairingDeadline(now + 540_000, now))
        assertEquals(now + valid, DevicesController.pairingDeadline(now + valid, now))
        // Clocks apart: the full ten minutes from now
        assertEquals(now + valid, DevicesController.pairingDeadline(now + valid + 3_600_000, now))
        assertEquals(now + valid, DevicesController.pairingDeadline(now - 3_600_000, now))
    }
}
