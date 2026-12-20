package com.lighthop.app.data.repository

import com.lighthop.app.core.accessibility.ServiceConnectionState
import com.lighthop.app.core.accessibility.ServiceStatusStore
import com.lighthop.app.core.engine.PreviewOutcome
import com.lighthop.app.core.matcher.RejectReason
import com.lighthop.app.core.matcher.resolveActivityName
import com.lighthop.app.core.model.AppIdentity
import com.lighthop.app.core.rules.PreviewCandidate
import com.lighthop.app.core.time.AppClock
import com.lighthop.app.data.AndroidAppInfoProvider
import com.lighthop.app.di.ApplicationScope
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class PreviewFailure(val message: String) {
    NOT_INSTALLED("无法核对该应用的安装信息，请确认包名与安装状态"),
    SERVICE_NOT_CONNECTED("请先开启无障碍服务并等待连接"),
    INVALID_ACTIVITY("启动页需为以点开头的相对类名，例如 .SplashActivity"),
    AMBIGUOUS("发现多个候选，无法确认"),
    INCOMPLETE_SCAN("控件树不完整，无法确认"),
    NO_CANDIDATE("未找到符合条件的跳过控件"),
    EXPIRED("检测或确认已超时，请重新开始"),
    ACTIVE_TARGET("请先暂停自动跳过或关闭该应用，再进行只读检测"),
    OUT_OF_SCOPE("该页面不在已验证的启动页范围内"),
    STALE_WINDOW("页面或窗口已变化，请重新开始"),
    CANCELLED("已取消预览"),
    IDENTITY_CHANGED("应用版本或安装身份已变化，请重新预览"),
    SCAN_FAILED("读取页面失败，请稍后重试"),
    BUDGET_EXHAUSTED("识别预算已用尽，未找到稳定目标")
}

sealed interface PreviewState {
    val requestId: Long

    data object Idle : PreviewState {
        override val requestId: Long = 0L
    }

    data class Waiting(
        override val requestId: Long,
        val packageName: String,
        val activityRaw: String,
        val resolvedActivity: String,
        val expiresAtWallMs: Long,
        val expiresAtElapsedMs: Long,
        val identity: AppIdentity
    ) : PreviewState

    data class Captured(
        override val requestId: Long,
        val packageName: String,
        val activityRaw: String,
        val resolvedActivity: String,
        val expiresAtWallMs: Long,
        val expiresAtElapsedMs: Long,
        val identity: AppIdentity,
        val candidate: PreviewCandidate
    ) : PreviewState

    data class Failed(
        override val requestId: Long,
        val packageName: String,
        val activityRaw: String,
        val failure: PreviewFailure
    ) : PreviewState
}

sealed interface ConfirmOutcome {
    data object Confirmed : ConfirmOutcome
    data class Refused(val message: String) : ConfirmOutcome
}

sealed interface PreviewStartOutcome {
    data object Started : PreviewStartOutcome
    data class Refused(val failure: PreviewFailure) : PreviewStartOutcome
}

/**
 * In-memory controller for read-only previews of unadapted apps. Candidates live only in memory
 * and are destroyed on cancel, 60-second expiry, service disconnect or identity change. Nothing
 * is persisted until the user confirms, and confirmation can never click the current page.
 */
@Singleton
class PreviewController @Inject constructor(
    private val config: ConfigRepository,
    private val runtime: PolicyRuntime,
    private val appInfo: AndroidAppInfoProvider,
    private val clock: AppClock,
    @ApplicationScope private val scope: CoroutineScope
) {
    private val _state = MutableStateFlow<PreviewState>(PreviewState.Idle)
    val state: StateFlow<PreviewState> = _state.asStateFlow()
    private var nextRequestId = 1L
    private var expiryJob: Job? = null

    fun start(packageName: String, activityRaw: String): PreviewStartOutcome {
        expiryJob?.cancel()
        val requestId = nextRequestId++
        val raw = activityRaw.trim()
        val installed = appInfo.read(packageName)
        if (installed == null) return fail(requestId, packageName, raw, PreviewFailure.NOT_INSTALLED)
        if (ServiceStatusStore.state.value != ServiceConnectionState.CONNECTED) {
            return fail(requestId, packageName, raw, PreviewFailure.SERVICE_NOT_CONNECTED)
        }
        if (!ACTIVITY.matches(raw) || raw.length > 120) {
            return fail(requestId, packageName, raw, PreviewFailure.INVALID_ACTIVITY)
        }
        val snap = runtime.snapshot.value
        val target = snap.apps[packageName]
        if (snap.masterEnabled && target?.selected == true) {
            return fail(requestId, packageName, raw, PreviewFailure.ACTIVE_TARGET)
        }
        if (target?.approved == true &&
            resolveActivityName(packageName, raw) !in target.customRuleScope?.verifiedActivities.orEmpty()
        ) {
            return fail(requestId, packageName, raw, PreviewFailure.OUT_OF_SCOPE)
        }
        val identity = AppIdentity(installed.versionCode, installed.signatureHash)
        val request = PreviewState.Waiting(
            requestId = requestId,
            packageName = packageName,
            activityRaw = raw,
            resolvedActivity = resolveActivityName(packageName, raw),
            expiresAtWallMs = clock.wallMs() + PREVIEW_TTL_MS,
            expiresAtElapsedMs = clock.elapsedRealtimeMs() + PREVIEW_TTL_MS,
            identity = identity
        )
        _state.value = request
        expiryJob = scope.launch {
            delay(PREVIEW_TTL_MS)
            if ((_state.value as? PreviewState.Waiting)?.requestId == requestId ||
                (_state.value as? PreviewState.Captured)?.requestId == requestId
            ) {
                _state.value = PreviewState.Failed(requestId, packageName, raw, PreviewFailure.EXPIRED)
            }
        }
        return PreviewStartOutcome.Started
    }

    fun cancel() {
        expiryJob?.cancel()
        when (val current = _state.value) {
            is PreviewState.Waiting -> _state.value = PreviewState.Failed(current.requestId, current.packageName, current.activityRaw, PreviewFailure.CANCELLED)
            is PreviewState.Captured -> _state.value = PreviewState.Failed(current.requestId, current.packageName, current.activityRaw, PreviewFailure.CANCELLED)
            else -> Unit
        }
    }

    fun onServiceDisconnected() {
        expiryJob?.cancel()
        when (val current = _state.value) {
            is PreviewState.Waiting -> _state.value = PreviewState.Failed(current.requestId, current.packageName, current.activityRaw, PreviewFailure.SERVICE_NOT_CONNECTED)
            is PreviewState.Captured -> _state.value = PreviewState.Failed(current.requestId, current.packageName, current.activityRaw, PreviewFailure.SERVICE_NOT_CONNECTED)
            else -> Unit
        }
    }

    /** Called on the service main thread with preview-engine results. */
    fun onEngineOutcome(outcome: PreviewOutcome) {
        val current = _state.value as? PreviewState.Waiting ?: return
        if (current.requestId != outcome.requestId) return
        when (outcome) {
            is PreviewOutcome.Matched -> {
                if (clock.elapsedRealtimeMs() > current.expiresAtElapsedMs) {
                    _state.value = PreviewState.Failed(current.requestId, current.packageName, current.activityRaw, PreviewFailure.EXPIRED)
                    return
                }
                _state.value = PreviewState.Captured(
                    requestId = current.requestId,
                    packageName = current.packageName,
                    activityRaw = current.activityRaw,
                    resolvedActivity = current.resolvedActivity,
                    expiresAtWallMs = current.expiresAtWallMs,
                    expiresAtElapsedMs = current.expiresAtElapsedMs,
                    identity = current.identity,
                    candidate = outcome.candidate
                )
            }
            is PreviewOutcome.Failed ->
                _state.value = PreviewState.Failed(current.requestId, current.packageName, current.activityRaw, mapFailure(outcome.reason))
            is PreviewOutcome.Cancelled -> {
                val failure = if (outcome.reason == RejectReason.SERVICE_DISCONNECTED) PreviewFailure.SERVICE_NOT_CONNECTED else PreviewFailure.CANCELLED
                _state.value = PreviewState.Failed(current.requestId, current.packageName, current.activityRaw, failure)
            }
        }
    }

    /** Copying a result into an editor grants no permission and writes no rule. */
    fun validForDraft(result: PreviewState.Captured): Boolean {
        if (state.value != result || clock.elapsedRealtimeMs() >= result.expiresAtElapsedMs) return false
        val installed = appInfo.read(result.packageName) ?: return false
        return result.identity == AppIdentity(installed.versionCode, installed.signatureHash)
    }

    /** Persists the approved normalised rule only after re-checking expiry and identity. */
    suspend fun confirm(): ConfirmOutcome {
        val current = _state.value as? PreviewState.Captured
            ?: return ConfirmOutcome.Refused("尚无可确认的预览")
        if (clock.elapsedRealtimeMs() > current.expiresAtElapsedMs) {
            _state.value = PreviewState.Failed(current.requestId, current.packageName, current.activityRaw, PreviewFailure.EXPIRED)
            return ConfirmOutcome.Refused(PreviewFailure.EXPIRED.message)
        }
        if (runtime.snapshot.value.apps[current.packageName]?.approval != null) {
            return ConfirmOutcome.Refused("此应用已有可用规则，无需通用确认")
        }
        val installed = appInfo.read(current.packageName)
        val identityNow = installed?.let { AppIdentity(it.versionCode, it.signatureHash) }
        if (identityNow == null || identityNow != current.identity) {
            _state.value = PreviewState.Failed(current.requestId, current.packageName, current.activityRaw, PreviewFailure.IDENTITY_CHANGED)
            return ConfirmOutcome.Refused(PreviewFailure.IDENTITY_CHANGED.message)
        }
        val saved = config.confirmGeneric(
            packageName = current.packageName,
            activityRaw = current.activityRaw,
            candidateViewId = current.candidate.viewId,
            candidateClassName = current.candidate.className,
            identity = current.identity
        )
        if (!saved) return ConfirmOutcome.Refused("保存失败，原配置未改变")
        expiryJob?.cancel()
        _state.value = PreviewState.Idle
        runtime.refreshInstalled()
        return ConfirmOutcome.Confirmed
    }

    private fun fail(requestId: Long, pkg: String, raw: String, failure: PreviewFailure): PreviewStartOutcome {
        _state.value = PreviewState.Failed(requestId, pkg, raw, failure)
        return PreviewStartOutcome.Refused(failure)
    }

    private fun mapFailure(reason: RejectReason): PreviewFailure = when (reason) {
        RejectReason.AMBIGUOUS, RejectReason.CONFLICT -> PreviewFailure.AMBIGUOUS
        RejectReason.INCOMPLETE_SCAN -> PreviewFailure.INCOMPLETE_SCAN
        RejectReason.EXPIRED -> PreviewFailure.EXPIRED
        RejectReason.STALE_WINDOW, RejectReason.INVALID_BOUNDS -> PreviewFailure.STALE_WINDOW
        RejectReason.BUDGET_EXHAUSTED -> PreviewFailure.BUDGET_EXHAUSTED
        RejectReason.NOT_CLICKABLE, RejectReason.OUT_OF_REGION, RejectReason.NO_MATCH -> PreviewFailure.NO_CANDIDATE
        else -> PreviewFailure.SCAN_FAILED
    }

    companion object {
        const val PREVIEW_TTL_MS = 60_000L
        private val ACTIVITY = Regex("^\\.[A-Za-z][A-Za-z0-9_.$]*$")
    }
}
