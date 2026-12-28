package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.guarded
import de.gebites.app.imports.garmin.GarminCheck
import de.gebites.app.imports.garmin.GarminKeyPlace
import de.gebites.app.imports.garmin.GarminSync
import de.gebites.app.imports.garmin.GarminTrigger
import de.gebites.app.imports.garmin.GarminUi
import de.gebites.app.imports.garmin.PhoneReport
import de.gebites.app.imports.garmin.SetKeyResult
import de.gebites.core.RecordedRun
import de.gebites.core.garmin.GarminRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The Add key dialog: [saving] while Garmin checks the key, [error] when it was not stored. */
@Immutable
data class GarminKeyDialog(
    val saving: Boolean = false,
    val error: SetKeyResult? = null,
)

/**
 * The Garmin section of the import settings: Add key (checked with Garmin before it is stored), Check now and Remove key.
 * Runs a check imported go to [onImported] (the sync uploads them; the map says so). A key saved or removed is told to
 * the server ([place], rule 27); while the server holds my key ([keyOnServer]) the phone keeps none. Main thread only.
 */
class GarminController(
    private val scope: CoroutineScope,
    private val garmin: GarminSync,
    private val place: GarminKeyPlace? = null,
    private val onImported: (List<RecordedRun>) -> Unit,
) {
    private val mutableDialog = MutableStateFlow<GarminKeyDialog?>(null)

    val ui: StateFlow<GarminUi> = garmin.ui

    /** The server holds my Garmin key: the import settings offer no key of the phone's own. */
    val keyOnServer: StateFlow<Boolean> = place?.onServer ?: MutableStateFlow(false)

    /** The Add key dialog, null when closed. */
    val keyDialog: StateFlow<GarminKeyDialog?> = mutableDialog.asStateFlow()

    /** Reads the stored state, and where my key is (the import settings or Import opened). */
    fun refresh() {
        scope.launch { guarded("Garmin state", Unit) { garmin.refresh() } }
        if (place != null) scope.launch { guarded("Garmin place", Unit) { place.refresh() } }
    }

    fun openKeyDialog() {
        mutableDialog.value = GarminKeyDialog()
    }

    /** Cancel or Back: closes the dialog unless the key is being checked. */
    fun closeKeyDialog() {
        if (mutableDialog.value?.saving != true) mutableDialog.value = null
    }

    /**
     * Save: the server is told first that this phone holds a key; when it holds my key itself, nothing is stored and
     * the dialog closes on "Your Garmin key is on the server". Else Garmin checks [raw]; taken (or offline) it is
     * stored and the dialog closes, refused it says so (and the server hears that the phone holds none after all).
     * Without an answer from the server the key is stored all the same, and a later sync tells it.
     */
    fun saveKey(raw: String) {
        if (mutableDialog.value?.saving != false) return
        mutableDialog.value = GarminKeyDialog(saving = true)
        scope.launch {
            val result = if (place != null) place.whileSaving { saveWithPlace(raw, place) } else save(raw)
            when (result) {
                null -> {
                    // The server holds my key: nothing stored here
                    mutableDialog.value = null
                }

                SetKeyResult.Saved -> {
                    mutableDialog.value = null
                    checkNow()
                }

                SetKeyResult.Unchecked -> {
                    mutableDialog.value = null
                }

                SetKeyResult.Rejected, SetKeyResult.Invalid, SetKeyResult.Failed -> {
                    mutableDialog.value = GarminKeyDialog(error = result)
                }
            }
        }
    }

    private suspend fun save(raw: String): SetKeyResult =
        guarded("Garmin key", SetKeyResult.Failed) { garmin.setKey(raw) }

    /** [save] told to the server first; null when the server holds my key (nothing is stored then). */
    private suspend fun saveWithPlace(
        raw: String,
        place: GarminKeyPlace,
    ): SetKeyResult? {
        val report =
            if (GarminRules.key(raw) != null) {
                guarded("Garmin place", PhoneReport.Failed) { place.report(holds = true) }
            } else {
                null
            }
        if (report == PhoneReport.OnServer) return null
        val result = save(raw)
        val stored = result == SetKeyResult.Saved || result == SetKeyResult.Unchecked
        // Not stored after all: the server hears what the phone holds (a key from before, or none)
        if (report != null && !stored) {
            guarded("Garmin place", PhoneReport.Failed) { place.report(holds = garmin.ui.value.hasKey) }
        }
        return result
    }

    fun checkNow() {
        if (garmin.ui.value.busy) return
        scope.launch {
            val runs = guarded("Garmin check", GarminCheck.NONE) { garmin.check(GarminTrigger.Manual) }.imported
            if (runs.isNotEmpty()) onImported(runs)
        }
    }

    /** Remove key: gone from the phone, then the server hears that the phone holds none (a sync retries that). */
    fun removeKey() {
        scope.launch {
            guarded("Garmin key removal", Unit) { garmin.removeKey() }
            if (place != null) guarded("Garmin place", PhoneReport.Failed) { place.report(holds = false) }
        }
    }
}
