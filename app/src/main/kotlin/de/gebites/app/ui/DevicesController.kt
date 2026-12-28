package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.net.ApiError
import de.gebites.core.api.DeviceDto
import de.gebites.core.api.DeviceErrors
import de.gebites.core.api.DeviceLimits
import de.gebites.core.api.PairingCodeDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The server calls of the Devices screen, with this phone's account. They throw [ApiError]. */
interface DeviceServer {
    suspend fun devices(): List<DeviceDto>

    /** Signs my device [id] out; the answer is my remaining devices. */
    suspend fun revoke(id: String): List<DeviceDto>

    suspend fun pairingCode(): PairingCodeDto
}

/** Why a call of the Devices screen did not work. */
enum class DevicesError {
    /** No answer: the devices are online only. */
    Offline,

    /** The server signed this phone out (401); the map then offers "Join again". */
    SignedOut,

    /** Any other error answer. */
    Failed,
}

/**
 * The code of "Add a device" while it shows: [code] once the server answered, valid on this phone's clock until
 * [validUntilMs] (see [pairingDeadline]).
 */
@Immutable
data class PairingUi(
    val code: String? = null,
    val validUntilMs: Long = 0,
    val loading: Boolean = false,
    val error: DevicesError? = null,
)

/**
 * The Devices screen: my devices ([devices], null until loaded; this one first), the device whose "Sign out" waits for
 * confirmation ([confirm]), and "Add a device" while it shows ([pairing]). Online only: nothing is queued.
 */
@Immutable
data class DevicesUi(
    val devices: List<DeviceDto>? = null,
    val loading: Boolean = false,
    /** Loading the list did not work. */
    val error: DevicesError? = null,
    val confirm: DeviceDto? = null,
    /** The id of the device being signed out. */
    val signingOut: String? = null,
    /** Signing a device out did not work. */
    val signOutError: DevicesError? = null,
    val pairing: PairingUi? = null,
)

/**
 * My devices, from the You screen (rules 22 to 24): the list, "Sign out" on another device (asked first) and "Add a device"
 * with a one-time code. Main thread only; [clock] is this phone's.
 */
class DevicesController(
    private val scope: CoroutineScope,
    private val server: DeviceServer,
    private val clock: () -> Long,
) {
    private val mutableUi = MutableStateFlow(DevicesUi())
    private var loadJob: Job? = null
    private var pairingJob: Job? = null

    val ui: StateFlow<DevicesUi> = mutableUi.asStateFlow()

    /** The screen opens: a fresh list, nothing asked, no code. */
    fun open() {
        pairingJob?.cancel()
        mutableUi.value = DevicesUi()
        load()
    }

    /** Loads the list again (Try again, and after "Add a device" closes: a device may have joined). */
    fun load() {
        loadJob?.cancel()
        mutableUi.update { it.copy(loading = true, error = null) }
        loadJob =
            scope.launch {
                try {
                    val devices = server.devices()
                    mutableUi.update { it.copy(devices = sorted(devices), loading = false) }
                } catch (e: ApiError) {
                    mutableUi.update { it.copy(loading = false, error = errorOf(e)) }
                }
            }
    }

    /** "Sign out" on another device: asked first. */
    fun requestSignOut(device: DeviceDto) {
        if (device.current) return
        mutableUi.update { it.copy(confirm = device, signOutError = null) }
    }

    fun cancelSignOut() {
        mutableUi.update { it.copy(confirm = null) }
    }

    /** Signs the device asked about out; the list becomes the server's answer. */
    fun confirmSignOut() {
        val device = mutableUi.value.confirm ?: return
        if (mutableUi.value.signingOut != null) return
        // A list asked for before is older than the answer of the sign out: it must not bring the device back
        loadJob?.cancel()
        mutableUi.update { it.copy(confirm = null, signingOut = device.id, signOutError = null, loading = false) }
        scope.launch {
            try {
                val left = server.revoke(device.id)
                mutableUi.update { it.copy(devices = sorted(left), signingOut = null) }
            } catch (e: ApiError) {
                if (e is ApiError.Http && e.code == DeviceErrors.NO_DEVICE) {
                    // Signed out meanwhile (from another device): the list is behind
                    mutableUi.update { it.copy(signingOut = null) }
                    load()
                } else {
                    mutableUi.update { it.copy(signingOut = null, signOutError = errorOf(e)) }
                }
            }
        }
    }

    /** "Add a device" and "New code": asks the server for a code; an older one stays valid until it runs out. */
    fun newCode() {
        pairingJob?.cancel()
        mutableUi.update { it.copy(pairing = (it.pairing ?: PairingUi()).copy(loading = true, error = null)) }
        pairingJob =
            scope.launch {
                try {
                    val answer = server.pairingCode()
                    val until = pairingDeadline(answer.untilMs, clock())
                    mutableUi.update { it.copy(pairing = PairingUi(answer.code, until)) }
                } catch (e: ApiError) {
                    mutableUi.update { ui ->
                        ui.copy(pairing = ui.pairing?.copy(loading = false, error = errorOf(e)))
                    }
                }
            }
    }

    /** Done on "Add a device": the code goes, and the list loads again with the device that may have joined. */
    fun closePairing() {
        pairingJob?.cancel()
        mutableUi.update { it.copy(pairing = null) }
        load()
    }

    private fun errorOf(e: ApiError): DevicesError =
        when {
            e is ApiError.Network -> DevicesError.Offline
            e is ApiError.Http && e.status == UNAUTHORIZED -> DevicesError.SignedOut
            else -> DevicesError.Failed
        }

    companion object {
        private const val UNAUTHORIZED = 401

        /** This device first, then the most recently used (or added). */
        fun sorted(devices: List<DeviceDto>): List<DeviceDto> =
            devices.sortedWith(
                compareByDescending<DeviceDto> { it.current }
                    .thenByDescending { it.lastSeenAtMs ?: it.createdAtMs }
                    .thenBy { it.id },
            )

        /**
         * Until when a pairing code made now is valid on this phone's clock ([nowMs]): the server's [untilMs] when it
         * lies within [DeviceLimits.PAIRING_VALID_MS] from now, else (the clocks disagree) the full time from now.
         */
        fun pairingDeadline(
            untilMs: Long,
            nowMs: Long,
        ): Long {
            val left = untilMs - nowMs
            return if (left in 1..DeviceLimits.PAIRING_VALID_MS) untilMs else nowMs + DeviceLimits.PAIRING_VALID_MS
        }
    }
}
