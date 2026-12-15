package de.gebites.app.ui

import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.app.sync.JoinResult
import de.gebites.core.api.DeviceErrors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FirstStartControllerTest {
    /** The calls of First start: register and pair record what they got and answer [answer]. */
    private class FakeRegistration : Registration {
        var answer: JoinResult = JoinResult.Joined()
        val registered = ArrayList<List<Any>>()
        val paired = ArrayList<List<String>>()

        override suspend fun register(
            url: String,
            name: String,
            colorIndex: Int,
            inviteCode: String,
            registrationId: String,
            deviceLabel: String,
        ): JoinResult {
            registered += listOf(url, name, colorIndex, inviteCode, deviceLabel)
            return answer
        }

        override suspend fun pair(
            url: String,
            code: String,
            label: String,
            pairingId: String,
        ): JoinResult {
            paired += listOf(url, code, label, pairingId)
            return answer
        }

        override suspend fun rejoin() = Unit
    }

    /** No server is asked on these paths (only checking the address would). */
    private val noApi: (String, String?) -> GebitesApi = { _, _ -> error("No server is asked here") }

    private fun withFirstStart(block: suspend (FirstStartController, FakeRegistration) -> Unit) =
        runBlocking {
            val scope = CoroutineScope(coroutineContext + Job())
            val registration = FakeRegistration()
            block(FirstStartController(scope, noApi, registration, allowHttp = false, "Pixel 8"), registration)
            scope.cancel()
        }

    private suspend fun FirstStartController.done(): FirstStartState =
        withTimeout(10_000) { state.first { !it.submitting } }

    @Test
    fun joiningSendsThisPhonesName() =
        withFirstStart { c, registration ->
            c.join("run.example.org", "Ann", 2, " invite ")
            assertNull(c.done().error)
            assertEquals(
                listOf<Any>("https://run.example.org", "Ann", 2, "invite", "Pixel 8"),
                registration.registered[0],
            )
        }

    @Test
    fun pairingSendsTheCodeAsLettersAndDigitsWithThisPhonesName() =
        withFirstStart { c, registration ->
            c.pair("https://run.example.org/", "ABCD 2345")
            assertNull(c.done().error)
            val (url, code, label, id) = registration.paired.single()
            assertEquals("https://run.example.org", url)
            assertEquals("abcd2345", code)
            assertEquals("Pixel 8", label)
            assertTrue(Regex("[0-9a-f-]{36}").matches(id))
        }

    @Test
    fun aRetryKeepsThePairingIdUntilServerOrCodeChange() =
        withFirstStart { c, registration ->
            registration.answer = JoinResult.Failed(ApiError.Network(IOException("lost")))
            c.pair("run.example.org", "abcd2345")
            assertEquals(FirstStartError.Unreachable, c.done().error)
            c.pair("run.example.org", "ABCD-2345")
            c.done()
            c.pair("run.example.org", "abcd2346")
            c.done()
            val ids = registration.paired.map { it[3] }
            assertEquals(ids[0], ids[1])
            assertNotEquals(ids[1], ids[2])
        }

    @Test
    fun aWrongCodeAndTooManyShowUnderTheCode() =
        withFirstStart { c, registration ->
            registration.answer = JoinResult.Failed(ApiError.Http(403, DeviceErrors.BAD_CODE))
            c.pair("run.example.org", "abcd2345")
            assertEquals(FirstStartError.BadPairingCode, c.done().error)
            registration.answer = JoinResult.Failed(ApiError.Http(429, "rate_limited"))
            c.pair("run.example.org", "abcd2345")
            assertEquals(FirstStartError.RateLimited, c.done().error)
            c.clearError()
            assertNull(c.state.value.error)
        }

    @Test
    fun aShortCodeOrBadAddressAsksNobody() =
        withFirstStart { c, registration ->
            c.pair("run.example.org", "abcd")
            assertEquals(FirstStartError.BadPairingCode, c.state.value.error)
            c.pair("http://run.example.org", "abcd2345")
            assertEquals(FirstStartError.Insecure, c.state.value.error)
            c.pair("", "abcd2345")
            assertEquals(FirstStartError.InvalidUrl, c.state.value.error)
            assertTrue(registration.paired.isEmpty())
        }
}
