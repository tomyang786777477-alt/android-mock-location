package com.tomyang.mocklocation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Shared, observable state between the foreground service and the UI. */
object MockLocationState {
    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _status = MutableStateFlow("未运行")
    val status: StateFlow<String> = _status.asStateFlow()

    /**
     * Coordinates actually being injected right now (WGS-84), or null
     * when not running. The UI compares this with the current map
     * selection so the two are never confused.
     */
    private val _injected = MutableStateFlow<Pair<Double, Double>?>(null)
    val injected: StateFlow<Pair<Double, Double>?> = _injected.asStateFlow()

    /**
     * Injection self-check, updated by the service after every push:
     * push count, per-provider read-back coordinates + isMock, and
     * whether the system grants this app the mock-location app-op.
     * Lets the user tell "system injection works but a third-party
     * location SDK ignores it" apart from "injection never happened".
     */
    private val _diagnostics = MutableStateFlow<String?>(null)
    val diagnostics: StateFlow<String?> = _diagnostics.asStateFlow()

    fun updateDiagnostics(text: String?) {
        _diagnostics.value = text
    }

    fun update(
        running: Boolean,
        message: String,
        injectedLatitude: Double? = null,
        injectedLongitude: Double? = null
    ) {
        _isRunning.value = running
        _status.value = message
        _injected.value = if (running && injectedLatitude != null && injectedLongitude != null) {
            injectedLatitude to injectedLongitude
        } else if (!running) {
            null
        } else {
            _injected.value
        }
    }
}
