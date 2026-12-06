package de.gebites.app.feedback

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val PREFS = "feedback"
private const val ON = "on"

/** Whether feedback mode is on, in the SharedPreferences "feedback"; off by default. */
class FeedbackSettings(
    context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val mutableOn = MutableStateFlow(prefs.getBoolean(ON, false))
    val on: StateFlow<Boolean> = mutableOn.asStateFlow()

    fun set(on: Boolean) {
        prefs.edit { putBoolean(ON, on) }
        mutableOn.value = on
    }
}
