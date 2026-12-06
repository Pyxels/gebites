package de.gebites.app.update

import android.content.Context
import androidx.core.content.edit
import de.gebites.core.version.AppVersion
import de.gebites.core.version.Verdict
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where Download goes: the newest release's page, with its APK. */
const val RELEASES_URL = "https://github.com/Pyxels/gebites/releases/latest"

/**
 * [verdict] as the player sees it: an available update they put off with Later ([dismissed], the version then
 * offered) shows nothing until a newer one comes. A required update always shows.
 */
fun visibleVerdict(
    verdict: Verdict,
    dismissed: String?,
): Verdict {
    if (verdict !is Verdict.UpdateAvailable) return verdict
    val later = dismissed?.let(AppVersion::parse) ?: return verdict
    return if (verdict.latest > later) verdict else Verdict.Ok
}

private const val PREFS = "update"
private const val DISMISSED = "dismissed"

/** The update notice's memory: the version the player last answered Later to, in SharedPreferences. */
class UpdateNotice(
    context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val mutableDismissed = MutableStateFlow(prefs.getString(DISMISSED, null))
    val dismissed: StateFlow<String?> = mutableDismissed.asStateFlow()

    /** Later: no card for [version] (or older) again. */
    fun dismiss(version: AppVersion) {
        val text = version.toString()
        prefs.edit { putString(DISMISSED, text) }
        mutableDismissed.value = text
    }
}
