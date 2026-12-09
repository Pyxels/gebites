package de.gebites.app.ui

import de.gebites.app.sync.CloseOutcome
import de.gebites.core.api.CloseRefusals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * "Close the loop" on a run's summary or detail (rule 21): the question first ([confirm], with the offer the screen
 * worked out, so nothing is computed here), then the server is asked ([closeRun]) and a notice says how it went. Runs
 * being closed are in [closing]: a second tap does nothing until the call ends.
 */
class CloseLoopController(
    private val scope: CoroutineScope,
    private val closeRun: suspend (String) -> CloseOutcome,
    private val messages: MessageController,
) {
    private val mutableConfirm = MutableStateFlow<RunCloseUi?>(null)

    /** The offer waiting for confirmation; its line shows on the map meanwhile. */
    val confirm: StateFlow<RunCloseUi?> = mutableConfirm.asStateFlow()

    private val inFlight = InFlight()

    /** Runs whose loop is being closed. */
    val closing: StateFlow<Set<String>> = inFlight.ids

    /** "Close the loop" on [offer]'s run: asks first. */
    fun request(offer: RunCloseUi) {
        mutableConfirm.value = offer
    }

    fun cancel() {
        mutableConfirm.value = null
    }

    /** Confirmed: closes the run's loop on the server; a notice says how it went. */
    fun confirm() {
        val offer = mutableConfirm.value ?: return
        mutableConfirm.value = null
        if (!inFlight.begin(offer.runId)) return
        scope.launch {
            val outcome =
                try {
                    closeRun(offer.runId)
                } finally {
                    inFlight.end(offer.runId)
                }
            messages.show(messageOf(outcome), LAND_MESSAGE_MS)
        }
    }

    private fun messageOf(outcome: CloseOutcome): UiMessage =
        when (outcome) {
            is CloseOutcome.Ok -> {
                UiMessage.LoopClosedByHand(outcome.result.claimM2)
            }

            is CloseOutcome.Refused -> {
                when (outcome.code) {
                    CloseRefusals.NOTHING_TO_CLOSE -> UiMessage.CloseNothing

                    CloseRefusals.CLOSE_CLOSED -> UiMessage.CloseClosed

                    // Deleted meanwhile, on another phone
                    CloseRefusals.RUN_DELETED -> UiMessage.CloseRunDeleted

                    else -> UiMessage.CloseFailed
                }
            }

            CloseOutcome.Offline -> {
                UiMessage.CloseOffline
            }

            CloseOutcome.Failed -> {
                UiMessage.CloseFailed
            }
        }
}
