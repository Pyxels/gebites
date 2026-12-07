package de.gebites.app.ui

import de.gebites.app.run.BackgroundStatus
import de.gebites.core.territory.OwnerSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How long a message shows. */
const val MESSAGE_MS = 3_000L

/** Land taken is news worth a longer look. */
const val LAND_MESSAGE_MS = 6_000L

/**
 * The notices that are not a feature's own: the one-shot [message] (gone after its time), the location
 * [permissionProblem], and the battery and background notice ([backgroundNotice]). Main thread only.
 */
class MessageController(
    private val scope: CoroutineScope,
) {
    private val mutableMessage = MutableStateFlow<UiMessage?>(null)
    private val mutablePermission = MutableStateFlow<PermissionProblem?>(null)
    private val mutableBackgroundNotice = MutableStateFlow<BackgroundNoticeUi?>(null)
    private var messageJob: Job? = null

    val message: StateFlow<UiMessage?> = mutableMessage.asStateFlow()
    val permissionProblem: StateFlow<PermissionProblem?> = mutablePermission.asStateFlow()

    /** The battery and background notice on screen (kept across a configuration change), null when none. */
    val backgroundNotice: StateFlow<BackgroundNoticeUi?> = mutableBackgroundNotice.asStateFlow()

    /** Shows [m] for [ms], in place of the message showing. */
    fun show(
        m: UiMessage,
        ms: Long = MESSAGE_MS,
    ) {
        messageJob?.cancel()
        mutableMessage.value = m
        messageJob =
            scope.launch {
                delay(ms)
                mutableMessage.value = null
            }
    }

    /** Takes the message down now if it is one of [which]. */
    fun clear(which: (UiMessage) -> Boolean) {
        val current = mutableMessage.value ?: return
        if (!which(current)) return
        messageJob?.cancel()
        mutableMessage.value = null
    }

    fun showPermissionProblem(openSettings: Boolean) {
        mutablePermission.value = PermissionProblem(openSettings)
    }

    fun clearPermissionProblem() {
        mutablePermission.value = null
    }

    /** Shows the notice with [status]; [beforeRun]: the run starts once it is passed. */
    fun showBackgroundNotice(
        status: BackgroundStatus,
        beforeRun: Boolean,
    ) {
        mutableBackgroundNotice.value = BackgroundNoticeUi(status, beforeRun)
    }

    /** The settings may have changed meanwhile (back from them): the notice shows [status]. */
    fun refreshBackgroundNotice(status: BackgroundStatus) {
        mutableBackgroundNotice.update { it?.copy(status = status) }
    }

    fun closeBackgroundNotice() {
        mutableBackgroundNotice.value = null
    }
}

/**
 * "X took land from you" for land taken while the app is open ([totals] by taker); null without any. A taker key is
 * a player id, or the ids of a joint run's owners.
 */
fun landTakenMessage(
    totals: Map<String, Double>,
    owners: Owners,
): UiMessage.LandTaken? {
    val top = totals.maxByOrNull { it.value } ?: return null
    val names =
        OwnerSet
            .parse(top.key)
            .ids
            .map { owners.resolve(it).name }
    val known = if (names.any { it == null || it == UNKNOWN_NAME }) emptyList() else names.filterNotNull()
    return UiMessage.LandTaken(known, totals.values.sum(), totals.size)
}
