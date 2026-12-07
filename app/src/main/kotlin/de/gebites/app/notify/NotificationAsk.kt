package de.gebites.app.notify

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val PREFS = "onboarding"
private const val DECIDED = "notifications_decided"

/**
 * The notification question at the first run or the first land (see [de.gebites.app.ui.notificationAskBeforeRun]
 * and [de.gebites.app.ui.notificationAskDue]): whether it was [decided] (asked once, whatever the answer), kept in
 * SharedPreferences so it never comes again.
 */
class NotificationAsk(
    private val context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val mutableDecided = MutableStateFlow(prefs.getBoolean(DECIDED, false))
    val decided: StateFlow<Boolean> = mutableDecided.asStateFlow()

    /** Asked (Allow or Not now): not again. */
    @Synchronized
    fun decide() {
        if (mutableDecided.value) return
        prefs.edit { putBoolean(DECIDED, true) }
        mutableDecided.value = true
    }

    /** Whether Android needs asking: from Android 13 on, while notifications are not allowed. */
    fun needed(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
}
