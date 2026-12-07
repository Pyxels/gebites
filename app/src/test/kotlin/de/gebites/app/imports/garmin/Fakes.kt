package de.gebites.app.imports.garmin

import java.security.GeneralSecurityException
import java.util.Base64

/** A [StringStore] in memory. */
class MapStore : StringStore {
    val values = HashMap<String, String>()

    override fun get(name: String): String? = values[name]

    override fun put(values: Map<String, String?>) {
        for ((k, v) in values) if (v == null) this.values.remove(k) else this.values[k] = v
    }
}

/** A [SecretBox] that reverses and base64-encodes; [destroy] makes everything sealed before unreadable. */
class FakeBox : SecretBox {
    var generation = 0
    var destroyed = 0

    override fun seal(plain: ByteArray): String =
        "$generation:" + Base64.getEncoder().encodeToString(plain.reversedArray())

    override fun open(sealed: String): ByteArray {
        val (gen, data) = sealed.split(":", limit = 2)
        if (gen.toInt() != generation) throw GeneralSecurityException("key gone")
        return Base64.getDecoder().decode(data).reversedArray()
    }

    override fun destroy() {
        destroyed++
        generation++
    }
}

/** A [GarminApi] with canned answers; counts calls and records the tokens used. */
class FakeGarminApi : GarminApi {
    var tokens = ArrayDeque<() -> String>()
    var tokenCalls = 0
    var listCalls = 0
    val fitCalls = ArrayList<Long>()
    val usedTokens = ArrayList<String>()
    var keysSeen = ArrayList<String>()

    /** The list, or an error to throw. */
    var list: () -> List<GarminActivity> = { emptyList() }
    val fits = HashMap<Long, () -> ByteArray>()

    /** Thrown by the next data call (once), then cleared. */
    var nextDataError: GarminError? = null

    override fun token(key: GarminKey): GarminToken {
        tokenCalls++
        keysSeen += key.value
        val next = tokens.removeFirstOrNull() ?: { "token-$tokenCalls" }
        return GarminToken(next())
    }

    override fun activities(
        token: GarminToken,
        start: Int,
        limit: Int,
    ): List<GarminActivity> {
        listCalls++
        usedTokens += token.value
        nextDataError?.let {
            nextDataError = null
            throw it
        }
        return list().drop(start).take(limit)
    }

    override fun fit(
        token: GarminToken,
        activityId: Long,
    ): ByteArray {
        fitCalls += activityId
        usedTokens += token.value
        nextDataError?.let {
            nextDataError = null
            throw it
        }
        return fits[activityId]?.invoke() ?: throw GarminError.Server(404)
    }
}
