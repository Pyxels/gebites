package de.gebites.app.ui

import de.gebites.app.sync.SyncData
import de.gebites.app.update.visibleVerdict
import de.gebites.core.version.AppVersion
import de.gebites.core.version.Verdict
import de.gebites.core.version.versionVerdict
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * What to say about this app's version ([appVersion]; null never shows an update) against the server's last answer:
 * an update card on the map, or the block. An update put off with Later ([dismissed]) is hidden.
 */
class UpdateCheck(
    private val syncData: StateFlow<SyncData>,
    private val appVersion: AppVersion?,
    private val dismissed: StateFlow<String?>,
    private val dismiss: (AppVersion) -> Unit,
) {
    val verdict: Flow<Verdict> =
        combine(syncData.map { it.serverVersion }.distinctUntilChanged(), dismissed) { dto, later ->
            appVersion?.let { visibleVerdict(versionVerdict(it, dto), later) } ?: Verdict.Ok
        }.distinctUntilChanged()

    /** Later on the update card: nothing more about this version. */
    fun later() {
        val verdict =
            appVersion?.let { visibleVerdict(versionVerdict(it, syncData.value.serverVersion), dismissed.value) }
        (verdict as? Verdict.UpdateAvailable)?.let { dismiss(it.latest) }
    }
}
