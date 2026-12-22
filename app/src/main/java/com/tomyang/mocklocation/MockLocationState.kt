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

    fun update(running: Boolean, message: String) {
        _isRunning.value = running
        _status.value = message
    }
}
