package com.lighthop.app.data.repository

import com.lighthop.app.core.matcher.RejectReason
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * In-memory per-app last rejection reason for the current service connection. It stores only a
 * fixed enum, only while recording is enabled, and is cleared by the user or on disconnect.
 */
@Singleton
class DiagnosticsStore @Inject constructor() {
    private val _lastReasons = MutableStateFlow<Map<String, RejectReason>>(emptyMap())
    val lastReasons: StateFlow<Map<String, RejectReason>> = _lastReasons.asStateFlow()

    fun record(packageName: String, reason: RejectReason, recordingEnabled: Boolean) {
        if (!recordingEnabled) return
        _lastReasons.update { it + (packageName to reason) }
    }

    fun onConfirmed(packageName: String, recordingEnabled: Boolean) {
        if (!recordingEnabled) return
        _lastReasons.update { it - packageName }
    }

    fun clear() {
        _lastReasons.value = emptyMap()
    }
}
