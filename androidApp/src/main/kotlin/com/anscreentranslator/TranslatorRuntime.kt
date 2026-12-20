package com.anscreentranslator

import com.anscreentranslator.core.status.TranslatorPhase
import com.anscreentranslator.core.status.TranslatorStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Process-wide runtime status shared between the foreground service and the UI. */
object TranslatorRuntime {
    private val _status = MutableStateFlow(TranslatorStatus())
    val status: StateFlow<TranslatorStatus> = _status.asStateFlow()

    /** Incremented whenever the service persists settings (e.g. from the quick panel). */
    private val _settingsRevision = MutableStateFlow(0)
    val settingsRevision: StateFlow<Int> = _settingsRevision.asStateFlow()

    fun set(status: TranslatorStatus) {
        _status.value = status
    }

    fun update(transform: (TranslatorStatus) -> TranslatorStatus) {
        _status.update(transform)
    }

    fun resetIdle(message: String = "Tidak aktif") {
        _status.value = TranslatorStatus(phase = TranslatorPhase.IDLE, message = message)
    }

    fun bumpSettingsRevision() {
        _settingsRevision.update { it + 1 }
    }
}
