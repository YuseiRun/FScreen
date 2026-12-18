package org.fscreen.cast

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.fscreen.data.Receiver

/** Process-wide cast state, shared between the service, tiles and UI. */
object CastState {
    data class Session(
        val receiver: Receiver,
        val startedAt: Long,
        val streamUrl: String,
        val audio: Boolean,
    )

    private val _session = MutableStateFlow<Session?>(null)
    val session: StateFlow<Session?> = _session.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    val isCasting: Boolean
        get() = _session.value != null

    fun start(session: Session) {
        _error.value = null
        _session.value = session
    }

    fun stop() {
        _session.value = null
    }

    fun reportError(message: String) {
        _error.value = message
    }

    fun clearError() {
        _error.value = null
    }
}
