package io.tripventory.compose.story

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** A single authoritative revision for the review editor; late completions never unlock Save. */
internal class StoryReviewRevision {
    private var revision = 0L
    var pending by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    val canSave: Boolean get() = !pending && error == null

    fun begin(): Long {
        pending = true
        error = null
        return ++revision
    }

    fun succeed(token: Long): Boolean {
        if (token != revision || !pending) return false
        pending = false
        return true
    }

    fun fail(token: Long, message: String): Boolean {
        if (token != revision || !pending) return false
        error = message
        pending = false
        return true
    }

    fun invalidate() {
        revision++
        pending = false
        error = null
    }
}
