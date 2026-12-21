package com.lighthop.app.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lighthop.app.core.accessibility.AccessibilityPermission
import com.lighthop.app.core.accessibility.ServiceConnectionState
import com.lighthop.app.core.accessibility.ServiceStatusStore
import com.lighthop.app.core.diagnostics.ProbeState
import com.lighthop.app.core.diagnostics.RecognitionProbe
import com.lighthop.app.core.matcher.RejectReason
import com.lighthop.app.data.local.DailyCountEntity
import com.lighthop.app.data.local.SkipRecordEntity
import com.lighthop.app.data.repository.DiagnosticsStore
import com.lighthop.app.data.repository.PolicyRuntime
import com.lighthop.app.data.repository.RuntimeSnapshot
import com.lighthop.app.data.repository.SettingsRepository
import com.lighthop.app.data.repository.StatsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ServiceUi(
    val authorized: Boolean = false,
    val connected: Boolean = false
)

data class StatsUi(
    val records: List<SkipRecordEntity> = emptyList(),
    val daily: List<DailyCountEntity> = emptyList(),
    val olderTotal: Long = 0L
)

/**
 * Activity-scoped view model that exposes repository state to every page. Pages keep only
 * transient input (search text, open dialog, draft) locally; all persisted state lives in
 * DataStore/Room and reaches the service and pages through [PolicyRuntime].
 */
@HiltViewModel
class AppViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    private val runtime: PolicyRuntime,
    private val stats: StatsRepository,
    private val diagnostics: DiagnosticsStore,
) : ViewModel() {

    val snapshot: StateFlow<RuntimeSnapshot> = runtime.snapshot
    val lastReasons: StateFlow<Map<String, RejectReason>> = diagnostics.lastReasons
    val writeError: StateFlow<String?> = stats.writeError
    val probe: StateFlow<ProbeState> = RecognitionProbe.state

    private val permissionEnabled = MutableStateFlow(AccessibilityPermission.isEnabledInSettings(context))

    val serviceUi: StateFlow<ServiceUi> = combine(
        permissionEnabled,
        ServiceStatusStore.state
    ) { authorized, connection ->
        ServiceUi(authorized = authorized, connected = connection == ServiceConnectionState.CONNECTED)
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        ServiceUi(
            authorized = permissionEnabled.value,
            connected = ServiceStatusStore.state.value == ServiceConnectionState.CONNECTED
        )
    )

    val statsUi: StateFlow<StatsUi> = combine(
        stats.records,
        stats.dailyCounts,
        stats.olderTotal
    ) { records, daily, older ->
        StatsUi(records = records, daily = daily, olderTotal = older?.count ?: 0L)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StatsUi())

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    init {
        viewModelScope.launch {
            ServiceStatusStore.state.collect { refreshPermission() }
        }
    }

    fun toast(message: String) {
        _messages.tryEmit(message)
    }

    /** Re-reads the system accessibility setting whenever the app returns to the foreground. */
    fun refreshPermission() {
        permissionEnabled.value = AccessibilityPermission.isEnabledInSettings(context)
        runtime.refreshInstalled()
    }

    fun markGuideSeen() {
        viewModelScope.launch { settings.markGuideSeen() }
    }

    fun setMaster(enabled: Boolean) {
        viewModelScope.launch { settings.setMasterEnabled(enabled) }
    }

    fun setRecording(enabled: Boolean) {
        viewModelScope.launch {
            settings.setRecordingEnabled(enabled)
            if (!enabled) diagnostics.clear()
        }
    }

    fun setAppEnabled(packageName: String, enabled: Boolean) {
        viewModelScope.launch {
            if (!runtime.setDetection(packageName, enabled)) {
                runtime.refreshInstalled()
                toast("无法确认启动页，请检查应用版本和安装状态")
            }
        }
    }

    fun addAndEnable(apps: Map<String, String>, done: (List<String>) -> Unit) {
        viewModelScope.launch {
            val failed = apps.filterNot { (pkg, name) -> runtime.addAndEnable(pkg, name) }
            done(failed.values.toList())
        }
    }

    fun clearStats(onDone: (ok: Boolean, message: String) -> Unit) {
        viewModelScope.launch {
            val ok = stats.clearAll()
            diagnostics.clear()
            onDone(ok, if (ok) "记录与统计已清空" else "清空失败，旧记录仍保留")
        }
    }
}
