package de.gebites.app.imports.garmin

import de.gebites.core.garmin.GarminActivity
import de.gebites.core.garmin.GarminApi
import de.gebites.core.garmin.GarminError
import de.gebites.core.garmin.GarminKey
import de.gebites.core.garmin.GarminToken
import java.security.ProviderException
import java.util.Base64

/** A [StringStore] in memory. */
class MapStore : StringStore {
    val values = HashMap<String, String>()

    override fun get(name: String): String? = values[name]

    override fun put(values: Map<String, String?>) {
        for ((k, v) in values) if (v == null) this.values.remove(k) else this.values[k] = v
    }
}

/**
 * A [SecretBox] that reverses and base64-encodes; [destroy] makes everything sealed before unreadable for good.
 * [failing] makes [open] and [seal] fail for now, as a busy keystore service does.
 */
class FakeBox : SecretBox {
    var generation = 0
    var destroyed = 0
    var failing = false

    override fun seal(plain: ByteArray): String {
        if (failing) throw IllegalStateException("keystore busy")
        return "$generation:" + Base64.getEncoder().encodeToString(plain.reversedArray())
    }

    override fun open(sealed: String): ByteArray {
        if (failing) throw ProviderException("keystore busy")
        val (gen, data) = sealed.split(":", limit = 2)
        if (gen.toInt() != generation) throw SecretGoneException("key gone")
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
