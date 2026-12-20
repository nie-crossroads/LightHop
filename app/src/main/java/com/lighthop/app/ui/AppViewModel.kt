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
import com.lighthop.app.core.rules.ImportPreview
import com.lighthop.app.core.rules.ImportResult
import com.lighthop.app.core.rules.RuleDraft
import com.lighthop.app.core.rules.RuleInputValidator
import com.lighthop.app.core.rules.RuleValidation
import com.lighthop.app.core.time.AppClock
import com.lighthop.app.data.local.DailyCountEntity
import com.lighthop.app.data.local.RuleEntity
import com.lighthop.app.data.local.SkipRecordEntity
import com.lighthop.app.data.repository.AddTargetResult
import com.lighthop.app.data.repository.ConfirmOutcome
import com.lighthop.app.data.repository.ConfigRepository
import com.lighthop.app.data.repository.DiagnosticsStore
import com.lighthop.app.data.repository.ImportCommitResult
import com.lighthop.app.data.repository.PolicyRuntime
import com.lighthop.app.data.repository.PreviewController
import com.lighthop.app.data.repository.PreviewStartOutcome
import com.lighthop.app.data.repository.PreviewState
import com.lighthop.app.data.repository.RuleToggleResult
import com.lighthop.app.data.repository.RuntimeSnapshot
import com.lighthop.app.data.repository.SaveRuleResult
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
    private val config: ConfigRepository,
    private val runtime: PolicyRuntime,
    private val stats: StatsRepository,
    private val preview: PreviewController,
    private val diagnostics: DiagnosticsStore,
    private val clock: AppClock
) : ViewModel() {

    val snapshot: StateFlow<RuntimeSnapshot> = runtime.snapshot
    val previewState: StateFlow<PreviewState> = preview.state
    val lastReasons: StateFlow<Map<String, RejectReason>> = diagnostics.lastReasons
    val writeError: StateFlow<String?> = stats.writeError
    val probe: StateFlow<ProbeState> = RecognitionProbe.state

    val rules: StateFlow<List<RuleEntity>> = config.rulesFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList()
    )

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

    private companion object {
        const val CUSTOM_SCOPE_ERROR = "规则超出已确认的启动页或控件范围，请在应用详情核对"
    }

    private var idCounter = 0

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
        viewModelScope.launch { config.setAppEnabled(packageName, enabled) }
    }

    fun setRuleEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch {
            val result = config.setRuleEnabled(id, enabled) { row ->
                runtime.snapshot.value.apps[row.packageName]?.authorizedRuleIds?.contains(row.id) == true
            }
            if (result is RuleToggleResult.Refused) toast(result.message)
        }
    }

    /** Packages that already have an approval (built-in verified or confirmed generic). */
    fun allowedPackages(snapshot: RuntimeSnapshot = runtime.snapshot.value): Set<String> =
        snapshot.apps.filterValues { it.approval != null }.keys

    fun nextRuleId(): String {
        idCounter += 1
        val suffix = idCounter.toString().padStart(2, '0')
        return "user_${clock.wallMs()}_$suffix"
    }

    fun saveRule(draft: RuleDraft, editingId: String?, onResult: (SaveRuleResult) -> Unit) {
        viewModelScope.launch {
            val allowed = allowedPackages()
            val result = when (val validation = RuleInputValidator.validateDraft(draft, allowed)) {
                is RuleValidation.Invalid -> SaveRuleResult.Rejected(validation.message)
                is RuleValidation.Valid -> if (isWithinCustomScope(validation.draft, snapshot.value)) {
                    config.saveCustomRule(validation.draft, editingId)
                } else {
                    SaveRuleResult.Rejected(CUSTOM_SCOPE_ERROR)
                }
            }
            onResult(result)
        }
    }

    fun deleteRule(id: String, onDone: (Boolean) -> Unit) {
        viewModelScope.launch { onDone(config.deleteCustomRule(id)) }
    }

    /** Stateless parse of the pasted JSON; nothing is written until [commitImport]. */
    fun previewImport(raw: String): ImportResult {
        val snap = runtime.snapshot.value
        val allowed = allowedPackages(snap)
        val names = snap.catalog.apps.associate { it.packageName to it.name }
        val existing = rules.value.map { it.id }.toSet() + snap.catalog.rules.map { it.id }
        val parsed = RuleInputValidator.parseImport(raw, allowed, existing, names)
        if (parsed is ImportResult.Ready && parsed.preview.rules.any { !isWithinCustomScope(it, snap) }) {
            return ImportResult.Rejected(CUSTOM_SCOPE_ERROR)
        }
        return parsed
    }

    fun commitImport(preview: ImportPreview, onDone: (ImportCommitResult) -> Unit) {
        viewModelScope.launch {
            val snap = snapshot.value
            val result = if (preview.rules.all { isWithinCustomScope(it, snap) }) {
                config.importRules(preview.rules)
            } else {
                ImportCommitResult.Rejected(CUSTOM_SCOPE_ERROR)
            }
            onDone(result)
        }
    }

    private fun isWithinCustomScope(draft: RuleDraft, snap: RuntimeSnapshot): Boolean =
        snap.apps[draft.packageName]?.customRuleScope?.allows(
            draft.activity, draft.viewId, draft.type, draft.regions, draft.timeoutMs
        ) == true

    fun launcherActivity(packageName: String): String = try {
        context.packageManager.getLaunchIntentForPackage(packageName)?.component?.className
            ?.takeIf { it.startsWith("$packageName.") }?.removePrefix(packageName).orEmpty()
    } catch (_: SecurityException) {
        ""
    }

    fun validForDraft(result: PreviewState.Captured): Boolean = preview.validForDraft(result)

    fun startPreview(packageName: String, activityRaw: String): PreviewStartOutcome =
        preview.start(packageName, activityRaw)

    fun cancelPreview() {
        preview.cancel()
    }

    fun confirmPreview(onResult: (ConfirmOutcome) -> Unit) {
        viewModelScope.launch { onResult(preview.confirm()) }
    }

    fun addManualApp(packageName: String, name: String, onDone: (AddTargetResult) -> Unit) {
        viewModelScope.launch {
            val result = config.addManualApp(packageName.trim(), name)
            if (result is AddTargetResult.Added) runtime.refreshInstalled()
            onDone(result)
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
