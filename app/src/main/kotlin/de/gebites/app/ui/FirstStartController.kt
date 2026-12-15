package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.account.normalizePairingCode
import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.app.net.ServerUrl
import de.gebites.app.net.normalizeServerUrl
import de.gebites.app.sync.JoinResult
import de.gebites.core.api.DeviceErrors
import de.gebites.core.api.DeviceLimits
import de.gebites.core.api.normalizeName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** Why joining did not work. */
enum class FirstStartError {
    InvalidUrl,
    Insecure,
    Unreachable,
    WrongCode,

    /** "I already play": the code is wrong, used or older than 10 minutes. */
    BadPairingCode,
    RateLimited,
    NameTaken,
    BadName,
    Failed,
}

/**
 * First start: how many players use each colour on the checked server ([colorCounts] null until a check went
 * through; empty from a server without `/colors`), and progress.
 */
@Immutable
data class FirstStartState(
    val checkedUrl: String? = null,
    val colorCounts: List<Int>? = null,
    val checking: Boolean = false,
    val error: FirstStartError? = null,
    val submitting: Boolean = false,
)

/** The registration calls of the sync engine. */
interface Registration {
    suspend fun register(
        url: String,
        name: String,
        colorIndex: Int,
        inviteCode: String,
        registrationId: String,
        deviceLabel: String,
    ): JoinResult

    /** "I already play": joins as the player of a pairing code from another device of theirs. */
    suspend fun pair(
        url: String,
        code: String,
        label: String,
        pairingId: String,
    ): JoinResult

    /** Forgets the account the server no longer knows. */
    suspend fun rejoin()
}

/**
 * First start and joining a server: checks the address (and loads its colour counts, for the suggested colour),
 * registers or joins with a pairing code ("I already play") as the device [deviceLabel], and "Join again" after the
 * server forgot this phone. Main thread only.
 */
class FirstStartController(
    private val scope: CoroutineScope,
    private val apiFor: (String, String?) -> GebitesApi,
    private val registration: Registration,
    private val allowHttp: Boolean,
    private val deviceLabel: String = DeviceLimits.DEFAULT_LABEL,
) {
    private val mutableState = MutableStateFlow(FirstStartState())
    private var checkJob: Job? = null

    /**
     * The registration id sent with Join, kept while server, name and colour stay the same: a retry after a lost
     * response then gets the same player back instead of burning the name.
     */
    private var lastAttempt: Pair<Triple<String, String, Int>, String>? = null

    /** The pairing id sent with "I already play", kept while server and code stay the same (see [lastAttempt]). */
    private var lastPairing: Pair<Pair<String, String>, String>? = null

    /** First start's progress and the checked server's players. */
    val state: StateFlow<FirstStartState> = mutableState.asStateFlow()

    /** "Join again" after the server forgot this phone: back to First start, prefilled. */
    fun rejoin() {
        scope.launch {
            registration.rejoin()
            mutableState.value = FirstStartState()
        }
    }

    /** Checks the server address on First start and loads its colour counts, for the suggested colour. */
    fun checkServer(raw: String) {
        val url =
            when (val checked = normalizeServerUrl(raw, allowHttp)) {
                is ServerUrl.Ok -> checked.url
                ServerUrl.Insecure -> return error(FirstStartError.Insecure)
                ServerUrl.Invalid -> return error(FirstStartError.InvalidUrl)
            }
        val current = mutableState.value
        if (current.checkedUrl == url && current.colorCounts != null && current.error == null) return
        checkJob?.cancel()
        mutableState.update { it.copy(checking = true, error = null) }
        checkJob =
            scope.launch {
                val counts = loadColorCounts(url)
                mutableState.update {
                    it.copy(
                        checkedUrl = url,
                        colorCounts = counts,
                        checking = false,
                        error = if (counts == null) FirstStartError.Unreachable else null,
                    )
                }
            }
    }

    /** Joins the server; on success the identity is saved and the screens move on by themselves. */
    fun join(
        rawUrl: String,
        rawName: String,
        colorIndex: Int,
        inviteCode: String,
    ) {
        if (mutableState.value.submitting) return
        val url =
            when (val checked = normalizeServerUrl(rawUrl, allowHttp)) {
                is ServerUrl.Ok -> checked.url
                ServerUrl.Insecure -> return error(FirstStartError.Insecure)
                ServerUrl.Invalid -> return error(FirstStartError.InvalidUrl)
            }
        val name = normalizeName(rawName) ?: return error(FirstStartError.BadName)
        checkJob?.cancel()
        val attempt = Triple(url, name, colorIndex)
        val registrationId =
            lastAttempt?.takeIf { it.first == attempt }?.second
                ?: UUID.randomUUID().toString().also { lastAttempt = attempt to it }
        mutableState.update { it.copy(submitting = true, checking = false, error = null) }
        scope.launch {
            val result = registration.register(url, name, colorIndex, inviteCode.trim(), registrationId, deviceLabel)
            val error = errorOf(result)
            // The id belongs to an earlier attempt the server took: the next try starts afresh
            if ((result as? JoinResult.Failed)?.error.let {
                    it is ApiError.Http && it.code == "registration_conflict"
                }
            ) {
                lastAttempt = null
            }
            mutableState.update { it.copy(submitting = false, error = error) }
        }
    }

    /**
     * "I already play": joins the server as the player whose other device showed [rawCode] (case, spaces and dashes
     * ignored); on success the identity is saved as after [join].
     */
    fun pair(
        rawUrl: String,
        rawCode: String,
    ) {
        if (mutableState.value.submitting) return
        val url =
            when (val checked = normalizeServerUrl(rawUrl, allowHttp)) {
                is ServerUrl.Ok -> checked.url
                ServerUrl.Insecure -> return error(FirstStartError.Insecure)
                ServerUrl.Invalid -> return error(FirstStartError.InvalidUrl)
            }
        val code = normalizePairingCode(rawCode)
        if (code.length != DeviceLimits.PAIRING_CODE_LENGTH) return error(FirstStartError.BadPairingCode)
        checkJob?.cancel()
        val attempt = url to code
        val pairingId =
            lastPairing?.takeIf { it.first == attempt }?.second
                ?: UUID.randomUUID().toString().also { lastPairing = attempt to it }
        mutableState.update { it.copy(submitting = true, checking = false, error = null) }
        scope.launch {
            val error = errorOf(registration.pair(url, code, deviceLabel, pairingId))
            mutableState.update { it.copy(submitting = false, error = error) }
        }
    }

    /** Switching between joining and "I already play": the error of the other form goes. */
    fun clearError() {
        mutableState.update { it.copy(error = null) }
    }

    private fun errorOf(result: JoinResult): FirstStartError? =
        when (result) {
            is JoinResult.Joined -> null
            JoinResult.LocalFailure -> FirstStartError.Failed
            is JoinResult.Failed -> errorOf(result.error)
        }

    private fun error(e: FirstStartError) {
        checkJob?.cancel()
        mutableState.update { it.copy(checking = false, error = e) }
    }

    /**
     * The colour counts of the server at [url]: null when it is no (reachable) gebites server, empty when it answers
     * health but has no `/colors` (an older server).
     */
    private suspend fun loadColorCounts(url: String): List<Int>? =
        withContext(Dispatchers.IO) {
            val api = apiFor(url, null)
            try {
                api.health()
            } catch (e: CancellationException) {
                throw e
            } catch (_: ApiError) {
                return@withContext null
            }
            try {
                api.colors().counts
            } catch (e: CancellationException) {
                throw e
            } catch (_: ApiError) {
                emptyList()
            }
        }

    private fun errorOf(e: ApiError): FirstStartError =
        when {
            e is ApiError.Network -> FirstStartError.Unreachable
            e !is ApiError.Http -> FirstStartError.Failed
            e.code == "bad_invite" -> FirstStartError.WrongCode
            e.code == DeviceErrors.BAD_CODE -> FirstStartError.BadPairingCode
            e.code == "rate_limited" -> FirstStartError.RateLimited
            e.code == "name_taken" -> FirstStartError.NameTaken
            e.code == "bad_name" -> FirstStartError.BadName
            e.status >= SERVER_ERROR -> FirstStartError.Unreachable
            else -> FirstStartError.Failed
        }

    private companion object {
        const val SERVER_ERROR = 500
    }
}
