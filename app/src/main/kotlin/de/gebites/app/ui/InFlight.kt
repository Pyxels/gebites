package de.gebites.app.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** Ids with a call in flight (join requests being answered), so a second tap does not send a second answer. */
class InFlight {
    private val mutableIds = MutableStateFlow<Set<String>>(emptySet())

    val ids: StateFlow<Set<String>> = mutableIds

    /** Marks [id] in flight; false when it is already, then the caller does nothing. */
    fun begin(id: String): Boolean {
        var started = false
        mutableIds.update {
            started = id !in it
            it + id
        }
        return started
    }

    fun end(id: String) {
        mutableIds.update { it - id }
    }
}
