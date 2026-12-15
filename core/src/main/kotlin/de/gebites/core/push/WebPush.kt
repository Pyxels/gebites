package de.gebites.core.push

import java.math.BigInteger
import java.net.URI
import java.nio.ByteBuffer
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Web Push with the JDK's crypto only: the payload encrypted for one browser subscription as RFC 8291 says
 * (`aes128gcm`, RFC 8188: ECDH on P-256, HKDF with SHA-256, AES-128-GCM, one record), and the server identified to the
 * push service with a VAPID header (RFC 8292: an ES256 JWT and the server's public key).
 */
object WebPush {
    /** The record size written into the header; a push message is far below it, so one record holds it. */
    const val RECORD_SIZE = 4096

    /** The bytes of an uncompressed P-256 point: 0x04, then x and y of 32 bytes each. */
    const val PUBLIC_KEY_BYTES = 65

    /** The bytes of a subscription's auth secret. */
    const val AUTH_BYTES = 16

    /** The longest a VAPID JWT may be valid (RFC 8292: at most 24 hours). */
    const val MAX_JWT_SECONDS = 24 * 60 * 60L

    private const val SALT_BYTES = 16
    private const val HTTPS_PORT = 443
    private const val HTTP_PORT = 80
    private const val KEY_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private const val COORDINATE_BYTES = 32

    /** The last (and only) record's padding delimiter (RFC 8188). */
    private const val LAST_RECORD: Byte = 2
    private const val ZERO: Byte = 0
    private const val ONE: Byte = 1

    private val params: ECParameterSpec by lazy {
        AlgorithmParameters
            .getInstance("EC")
            .apply { init(ECGenParameterSpec("secp256r1")) }
            .getParameterSpec(ECParameterSpec::class.java)
    }

    private val base64Url = Base64.getUrlEncoder().withoutPadding()

    /** [bytes] as base64url without padding. */
    fun encode(bytes: ByteArray): String = base64Url.encodeToString(bytes)

    /** Base64url (with or without padding, as browsers give it) as bytes; null when it is not base64url. */
    fun decode(text: String): ByteArray? =
        try {
            Base64.getUrlDecoder().decode(text.trimEnd('='))
        } catch (_: IllegalArgumentException) {
            null
        }

    /** A new P-256 key pair from [random]. */
    fun newKeyPair(random: SecureRandom = SecureRandom()): KeyPair =
        KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp256r1"), random)
            generateKeyPair()
        }

    /** [key] as an uncompressed point (65 bytes). */
    fun publicBytes(key: ECPublicKey): ByteArray {
        val out = ByteArray(PUBLIC_KEY_BYTES)
        out[0] = 4
        unsigned(key.w.affineX).copyInto(out, 1)
        unsigned(key.w.affineY).copyInto(out, 1 + COORDINATE_BYTES)
        return out
    }

    /** [key]'s private scalar (32 bytes). */
    fun privateBytes(key: ECPrivateKey): ByteArray = unsigned(key.s)

    /**
     * The public key of the uncompressed point [bytes]; [IllegalArgumentException] when it is not one on P-256 (the
     * JDK checks the curve when the key is used).
     */
    fun publicKey(bytes: ByteArray): ECPublicKey {
        require(bytes.size == PUBLIC_KEY_BYTES && bytes[0] == 4.toByte()) { "Not an uncompressed P-256 point" }
        val x = BigInteger(1, bytes.copyOfRange(1, 1 + COORDINATE_BYTES))
        val y = BigInteger(1, bytes.copyOfRange(1 + COORDINATE_BYTES, PUBLIC_KEY_BYTES))
        val curve = params.curve
        val p = (curve.field as ECFieldFp).p
        // y² = x³ + ax + b (mod p): a point off the curve is refused here, not in some later key agreement
        val left = y.modPow(BigInteger.TWO, p)
        val right =
            x
                .pow(3)
                .add(curve.a.multiply(x))
                .add(curve.b)
                .mod(p)
        require(x < p && y < p && left == right) { "Not a point on P-256" }
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), params)) as ECPublicKey
    }

    /** The private key of the scalar [bytes] (32 bytes). */
    fun privateKey(bytes: ByteArray): ECPrivateKey =
        KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(BigInteger(1, bytes), params)) as ECPrivateKey

    /** The key pair of the private scalar [privateBytes] and its public point [publicBytes]. */
    fun keyPair(
        privateBytes: ByteArray,
        publicBytes: ByteArray,
    ): KeyPair = KeyPair(publicKey(publicBytes), privateKey(privateBytes))

    /**
     * [plaintext] encrypted for the subscription with public key [uaPublic] (65 bytes) and auth secret [authSecret]
     * (16 bytes): the body of the push request, `Content-Encoding: aes128gcm`. A new ephemeral key pair and salt are
     * made from [random] unless given ([serverKeys], [salt]: for the RFC's test vector).
     */
    fun encrypt(
        plaintext: ByteArray,
        uaPublic: ByteArray,
        authSecret: ByteArray,
        random: SecureRandom = SecureRandom(),
        serverKeys: KeyPair = newKeyPair(random),
        salt: ByteArray = ByteArray(SALT_BYTES).also(random::nextBytes),
    ): ByteArray {
        require(authSecret.size == AUTH_BYTES) { "The auth secret has ${authSecret.size} bytes" }
        require(salt.size == SALT_BYTES) { "The salt has ${salt.size} bytes" }
        val asPublic = publicBytes(serverKeys.public as ECPublicKey)
        val (cek, nonce) =
            keys(serverKeys.private as ECPrivateKey, publicKey(uaPublic), uaPublic, asPublic, authSecret, salt)
        val record = plaintext + LAST_RECORD
        // One record: the header's record size has to hold it with the tag
        require(record.size + TAG_BITS / 8 <= RECORD_SIZE) { "The payload is too large for one record" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(cek, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        val ciphertext = cipher.doFinal(record)
        return ByteBuffer
            .allocate(SALT_BYTES + 4 + 1 + asPublic.size + ciphertext.size)
            .put(salt)
            .putInt(RECORD_SIZE)
            .put(asPublic.size.toByte())
            .put(asPublic)
            .put(ciphertext)
            .array()
    }

    /**
     * The plaintext of a push [body] as the browser with [uaKeys] and [authSecret] decrypts it; for tests (the server
     * never decrypts). [IllegalArgumentException] or a crypto exception when it does not decrypt.
     */
    fun decrypt(
        body: ByteArray,
        uaKeys: KeyPair,
        authSecret: ByteArray,
    ): ByteArray {
        val buffer = ByteBuffer.wrap(body)
        val salt = ByteArray(SALT_BYTES).also(buffer::get)
        buffer.int
        val idLength = buffer.get().toInt() and 0xFF
        val asPublic = ByteArray(idLength).also(buffer::get)
        val ciphertext = ByteArray(buffer.remaining()).also(buffer::get)
        val uaPublic = publicBytes(uaKeys.public as ECPublicKey)
        val (cek, nonce) =
            keys(uaKeys.private as ECPrivateKey, publicKey(asPublic), uaPublic, asPublic, authSecret, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(cek, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        val record = cipher.doFinal(ciphertext)
        val end = record.indexOfLast { it != 0.toByte() }
        require(end >= 0 && record[end] == LAST_RECORD) { "No last record delimiter" }
        return record.copyOfRange(0, end)
    }

    /** The content encryption key and nonce of RFC 8291 section 3.4, from either side's private key. */
    private fun keys(
        privateKey: ECPrivateKey,
        otherPublic: ECPublicKey,
        uaPublic: ByteArray,
        asPublic: ByteArray,
        authSecret: ByteArray,
        salt: ByteArray,
    ): Pair<ByteArray, ByteArray> {
        val ecdh =
            KeyAgreement.getInstance("ECDH").run {
                init(privateKey)
                doPhase(otherPublic, true)
                generateSecret()
            }
        val keyInfo = "WebPush: info".toByteArray() + ZERO + uaPublic + asPublic
        val ikm = hkdf(authSecret, ecdh, keyInfo, COORDINATE_BYTES)
        val cek = hkdf(salt, ikm, "Content-Encoding: aes128gcm".toByteArray() + ZERO, KEY_BYTES)
        val nonce = hkdf(salt, ikm, "Content-Encoding: nonce".toByteArray() + ZERO, NONCE_BYTES)
        return cek to nonce
    }

    /** HKDF with HMAC-SHA-256 (RFC 5869) for at most one block of output, as Web Push needs. */
    private fun hkdf(
        salt: ByteArray,
        ikm: ByteArray,
        info: ByteArray,
        length: Int,
    ): ByteArray {
        val prk = hmac(salt, ikm)
        return hmac(prk, info + ONE).copyOf(length)
    }

    private fun hmac(
        key: ByteArray,
        data: ByteArray,
    ): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(data)
        }

    /** [value] as exactly 32 unsigned big-endian bytes. */
    private fun unsigned(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        return when {
            raw.size == COORDINATE_BYTES -> raw
            raw.size > COORDINATE_BYTES -> raw.copyOfRange(raw.size - COORDINATE_BYTES, raw.size)
            else -> ByteArray(COORDINATE_BYTES - raw.size) + raw
        }
    }

    /**
     * The `Authorization` header of a push to [endpoint] (RFC 8292): `vapid t=<JWT>, k=<public key>`, the JWT signed
     * with [keys] (ES256) for the endpoint's origin, valid until [expiresAtS] (seconds; at most a day after now), with
     * [subject] the server's contact (an https URL or mailto:).
     */
    fun vapidHeader(
        endpoint: String,
        keys: KeyPair,
        subject: String,
        expiresAtS: Long,
    ): String {
        val jwt = vapidJwt(origin(endpoint), keys.private as ECPrivateKey, subject, expiresAtS)
        return "vapid t=$jwt, k=${encode(publicBytes(keys.public as ECPublicKey))}"
    }

    /** The JWT of [vapidHeader]: header and claims as JSON, base64url, signed in the JWS form of ES256 (r and s). */
    fun vapidJwt(
        audience: String,
        privateKey: ECPrivateKey,
        subject: String,
        expiresAtS: Long,
    ): String {
        val header = encode("""{"typ":"JWT","alg":"ES256"}""".toByteArray())
        val claims = encode("""{"aud":${json(audience)},"exp":$expiresAtS,"sub":${json(subject)}}""".toByteArray())
        val input = "$header.$claims"
        val signature =
            Signature.getInstance("SHA256withECDSAinP1363Format").run {
                initSign(privateKey)
                update(input.toByteArray())
                sign()
            }
        return "$input.${encode(signature)}"
    }

    /** Whether [jwt]'s ES256 signature is [publicKey]'s; for tests. */
    fun verifyJwt(
        jwt: String,
        publicKey: ECPublicKey,
    ): Boolean {
        val parts = jwt.split('.')
        if (parts.size != 3) return false
        val signature = decode(parts[2]) ?: return false
        return Signature.getInstance("SHA256withECDSAinP1363Format").run {
            initVerify(publicKey)
            update("${parts[0]}.${parts[1]}".toByteArray())
            verify(signature)
        }
    }

    /**
     * The origin of [endpoint] ("https://host[:port]"), the JWT's audience, as browsers serialise it: scheme and host
     * in lower case, without the scheme's default port.
     */
    fun origin(endpoint: String): String {
        val uri = URI(endpoint)
        val scheme = uri.scheme.lowercase(Locale.ROOT)
        val default =
            when (scheme) {
                "https" -> HTTPS_PORT
                "http" -> HTTP_PORT
                else -> -1
            }
        val port = if (uri.port == -1 || uri.port == default) "" else ":${uri.port}"
        return "$scheme://${uri.host.lowercase(Locale.ROOT)}$port"
    }

    /** [text] as a JSON string. */
    private fun json(text: String): String =
        buildString {
            append('"')
            for (c in text) {
                when {
                    c == '"' || c == '\\' -> append('\\').append(c)
                    c < ' ' -> append("\\u%04x".format(c.code))
                    else -> append(c)
                }
            }
            append('"')
        }
}
