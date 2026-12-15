package de.gebites.core.push

import java.security.interfaces.ECPublicKey
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebPushTest {
    private fun b64(text: String) = checkNotNull(WebPush.decode(text))

    /** RFC 8291, Appendix A. */
    @Test
    fun theRfcVectorEncryptsToTheRfcCiphertext() {
        val plaintext = "When I grow up, I want to be a watermelon".toByteArray()
        val server =
            WebPush.keyPair(
                b64("yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw"),
                b64("BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8"),
            )
        val browser =
            WebPush.keyPair(
                b64("q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94"),
                b64("BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4"),
            )
        val auth = b64("BTBZMqHH6r4Tts7J_aSIgg")
        val body =
            WebPush.encrypt(
                plaintext,
                WebPush.publicBytes(browser.public as ECPublicKey),
                auth,
                serverKeys = server,
                salt = b64("DGv6ra1nlYgDCS1FRnbzlw"),
            )
        assertEquals(
            "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6Tlz" +
                "AC8wEqKK6PBru3jl7A_yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN",
            WebPush.encode(body),
        )
        assertContentEquals(plaintext, WebPush.decrypt(body, browser, auth))
    }

    @Test
    fun aFreshEncryptionDecryptsWithTheBrowserKeys() {
        val browser = WebPush.newKeyPair()
        val auth = ByteArray(16) { it.toByte() }
        val plaintext = """{"title":"Bob took 0.42 ha from you"}""".toByteArray()
        val a = WebPush.encrypt(plaintext, WebPush.publicBytes(browser.public as ECPublicKey), auth)
        val b = WebPush.encrypt(plaintext, WebPush.publicBytes(browser.public as ECPublicKey), auth)
        // Salt and key are new every time
        assertFalse(a.contentEquals(b))
        assertContentEquals(plaintext, WebPush.decrypt(a, browser, auth))
        // The header: salt, record size 4096, the 65 byte key id
        assertEquals(listOf<Byte>(0, 0, 0x10, 0), a.copyOfRange(16, 20).toList())
        assertEquals(65, a[20].toInt())
    }

    @Test
    fun keysOffTheCurveAreRefused() {
        val point = WebPush.publicBytes(WebPush.newKeyPair().public as ECPublicKey)
        point[64] = (point[64] + 1).toByte()
        assertFailsWith<IllegalArgumentException> { WebPush.publicKey(point) }
        assertFailsWith<IllegalArgumentException> { WebPush.publicKey(ByteArray(65)) }
        assertFailsWith<IllegalArgumentException> { WebPush.publicKey(ByteArray(33)) }
    }

    @Test
    fun theVapidJwtIsSignedForTheEndpointsOrigin() {
        val keys = WebPush.newKeyPair()
        val header =
            WebPush.vapidHeader("https://fcm.googleapis.com/fcm/send/abc", keys, "https://gebites.example", 1_000)
        val (t, k) = header.removePrefix("vapid ").split(", ")
        val jwt = t.removePrefix("t=")
        assertEquals(WebPush.encode(WebPush.publicBytes(keys.public as ECPublicKey)), k.removePrefix("k="))
        assertTrue(WebPush.verifyJwt(jwt, keys.public as ECPublicKey))
        assertFalse(WebPush.verifyJwt(jwt, WebPush.newKeyPair().public as ECPublicKey))
        val claims = WebPush.decode(jwt.split('.')[1])!!.decodeToString()
        assertEquals("""{"aud":"https://fcm.googleapis.com","exp":1000,"sub":"https://gebites.example"}""", claims)
        assertEquals(64, WebPush.decode(jwt.split('.')[2])!!.size)
        assertEquals("https://h.example:8443", WebPush.origin("https://h.example:8443/a?b"))
        assertEquals("https://web.push.apple.com", WebPush.origin("https://Web.Push.Apple.COM:443/x"))
        assertEquals("http://h.example", WebPush.origin("HTTP://h.example:80/x"))
    }

    @Test
    fun keysSurviveTheirBytes() {
        val keys = WebPush.newKeyPair()
        val again =
            WebPush.keyPair(
                WebPush.privateBytes(keys.private as java.security.interfaces.ECPrivateKey),
                WebPush.publicBytes(keys.public as ECPublicKey),
            )
        val jwt = WebPush.vapidJwt("https://a.example", again.private as java.security.interfaces.ECPrivateKey, "x", 1)
        assertTrue(WebPush.verifyJwt(jwt, keys.public as ECPublicKey))
        assertNull(WebPush.decode("not base64!"))
    }
}
