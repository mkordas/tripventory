package io.tripventory.compose.story

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.common.userFacingError
import io.tripventory.shared.api.TravelContextDto

/** Private context belongs to the rendered login and a single, current request. No offline copy. */
internal class TravelContextAccess(private val ownerCurrent: () -> Boolean) {
    private var data by mutableStateOf<TravelContextDto?>(null)
    var errorMessage by mutableStateOf<String?>(null)
        private set
    private var active by mutableStateOf<Long?>(null)
    private var sequence = 0L

    val visible: TravelContextDto? get() = data.takeIf { ownerCurrent() }
    val busy: Boolean get() = active != null
    val canMutate: Boolean get() = ownerCurrent() && !busy && visible != null

    fun beginRead(): Long? {
        if (!ownerCurrent() || busy) return null
        data = null
        errorMessage = null
        return (++sequence).also { active = it }
    }

    fun beginMutation(): Long? {
        if (!canMutate) return null
        errorMessage = null
        return (++sequence).also { active = it }
    }

    private fun owns(attempt: Long): Boolean = ownerCurrent() && active == attempt

    fun complete(attempt: Long, value: TravelContextDto): Boolean {
        if (!owns(attempt)) return false
        data = value
        errorMessage = null
        active = null
        return true
    }

    fun fail(attempt: Long, error: Exception, fallback: String) {
        if (!owns(attempt)) return
        val status = (error as? ApiCallException)?.statusCode
        if (status == 401 || status == 403) data = null
        // KtorStoryApi wraps native/network errors as status 0; those are not API envelopes.
        errorMessage = if (status == 0) fallback else userFacingError(error, fallback).message
        active = null
    }

    fun cancel(attempt: Long) {
        if (owns(attempt)) active = null
    }
}
