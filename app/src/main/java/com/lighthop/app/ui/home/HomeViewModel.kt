package com.lighthop.app.ui.home

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lighthop.app.BuildConfig
import com.lighthop.app.core.accessibility.AccessibilityPermission
import com.lighthop.app.core.accessibility.ServiceConnectionState
import com.lighthop.app.core.accessibility.ServiceStatusStore
import com.lighthop.app.core.diagnostics.ProbeState
import com.lighthop.app.core.diagnostics.RecognitionProbe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class UiServiceStatus { NO_TARGETS, NEEDS_PERMISSION, WAITING_CONNECTION, RUNNING }

data class HomeUiState(
    val status: UiServiceStatus = if (BuildConfig.DEBUG) UiServiceStatus.NEEDS_PERMISSION else UiServiceStatus.NO_TARGETS,
    val probe: ProbeState = ProbeState()
)

class HomeViewModel(application: Application) : AndroidViewModel(application) {

    private val permissionEnabled = MutableStateFlow(
        BuildConfig.DEBUG && AccessibilityPermission.isEnabledInSettings(application)
    )

    val uiState: StateFlow<HomeUiState> = combine(
        permissionEnabled,
        ServiceStatusStore.state,
        RecognitionProbe.state
    ) { enabled, connection, probe ->
        val status = when {
            !BuildConfig.DEBUG -> UiServiceStatus.NO_TARGETS
            !enabled -> UiServiceStatus.NEEDS_PERMISSION
            connection != ServiceConnectionState.CONNECTED -> UiServiceStatus.WAITING_CONNECTION
            else -> UiServiceStatus.RUNNING
        }
        HomeUiState(status = status, probe = probe)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState()
    )

    init {
        // Actual binding changes (connected / disconnected / interrupted) re-verify the
        // system setting so the displayed status never drifts from reality.
        viewModelScope.launch {
            ServiceStatusStore.state.collect { refreshPermission() }
        }
    }

    /** Re-reads system settings. Called on every ON_RESUME so revoked or granted access is real. */
    fun refreshPermission() {
        if (BuildConfig.DEBUG) permissionEnabled.value = AccessibilityPermission.isEnabledInSettings(getApplication())
    }
}
