package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.guarded
import de.gebites.app.imports.garmin.GarminCheck
import de.gebites.app.imports.garmin.GarminSync
import de.gebites.app.imports.garmin.GarminTrigger
import de.gebites.app.imports.garmin.GarminUi
import de.gebites.app.imports.garmin.SetKeyResult
import de.gebites.core.RecordedRun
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
 * The Garmin section of the settings: Add key (checked with Garmin before it is stored), Check now and Remove key.
 * Runs a check imported go to [onImported] (the sync uploads them; the map says so). Main thread only.
 */
class GarminController(
    private val scope: CoroutineScope,
    private val garmin: GarminSync,
    private val onImported: (List<RecordedRun>) -> Unit,
) {
    private val mutableDialog = MutableStateFlow<GarminKeyDialog?>(null)

    val ui: StateFlow<GarminUi> = garmin.ui

    /** The Add key dialog, null when closed. */
    val keyDialog: StateFlow<GarminKeyDialog?> = mutableDialog.asStateFlow()

    /** Reads the stored state (the settings or Import opened). */
    fun refresh() {
        scope.launch { guarded("Garmin state", Unit) { garmin.refresh() } }
    }

    fun openKeyDialog() {
        mutableDialog.value = GarminKeyDialog()
    }

    /** Cancel or Back: closes the dialog unless the key is being checked. */
    fun closeKeyDialog() {
        if (mutableDialog.value?.saving != true) mutableDialog.value = null
    }

    /** Save: Garmin checks [raw]; taken (or offline) it is stored and the dialog closes, refused it says so. */
    fun saveKey(raw: String) {
        if (mutableDialog.value?.saving != false) return
        mutableDialog.value = GarminKeyDialog(saving = true)
        scope.launch {
            when (val result = guarded("Garmin key", SetKeyResult.Failed) { garmin.setKey(raw) }) {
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

    fun checkNow() {
        if (garmin.ui.value.busy) return
        scope.launch {
            val runs = guarded("Garmin check", GarminCheck.NONE) { garmin.check(GarminTrigger.Manual) }.imported
            if (runs.isNotEmpty()) onImported(runs)
        }
    }

    fun removeKey() {
        scope.launch { guarded("Garmin key removal", Unit) { garmin.removeKey() } }
    }
}
