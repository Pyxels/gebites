package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.app.net.ServerUrl
import de.gebites.app.net.normalizeServerUrl
import de.gebites.app.sync.JoinResult
import de.gebites.core.api.normalizeName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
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
    ): JoinResult

    /** Forgets the account the server no longer knows. */
    suspend fun rejoin()
}

/**
 * First start and joining a server: checks the address (and loads its colour counts, for the suggested colour),
 * registers, and "Join again" after the server forgot this phone. Main thread only.
 */
class FirstStartController(
    private val scope: CoroutineScope,
    private val apiFor: (String, String?) -> GebitesApi,
    private val registration: Registration,
    private val allowHttp: Boolean,
) {
    private val mutableState = MutableStateFlow(FirstStartState())
    private val joinedEvents = Channel<Unit>(Channel.CONFLATED)
    private var checkJob: Job? = null

    /**
     * The registration id sent with Join, kept while server, name and colour stay the same: a retry after a lost
     * response then gets the same player back instead of burning the name.
     */
    private var lastAttempt: Pair<Triple<String, String, Int>, String>? = null

    /** First start's progress and the checked server's players. */
    val state: StateFlow<FirstStartState> = mutableState.asStateFlow()

    /** One event per successful Join (kept until the activity, maybe a recreated one, collects it). */
    val joined: Flow<Unit> = joinedEvents.receiveAsFlow()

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
            val result = registration.register(url, name, colorIndex, inviteCode.trim(), registrationId)
            val error =
                when (result) {
                    JoinResult.Joined -> null
                    JoinResult.LocalFailure -> FirstStartError.Failed
                    is JoinResult.Failed -> errorOf(result.error)
                }
            if (result == JoinResult.Joined) joinedEvents.trySend(Unit)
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
