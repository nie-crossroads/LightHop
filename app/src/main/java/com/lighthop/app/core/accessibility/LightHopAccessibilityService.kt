package com.lighthop.app.core.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import com.lighthop.app.core.diagnostics.RecognitionProbe
import com.lighthop.app.core.engine.MonotonicClock
import com.lighthop.app.core.engine.PreviewEngine
import com.lighthop.app.core.engine.PreviewRequest
import com.lighthop.app.core.engine.RecognitionEngine
import com.lighthop.app.core.engine.SessionOutcome
import com.lighthop.app.data.repository.DiagnosticsStore
import com.lighthop.app.data.repository.PolicyRuntime
import com.lighthop.app.data.repository.PreviewController
import com.lighthop.app.data.repository.PreviewState
import com.lighthop.app.data.repository.StatsRepository
import com.lighthop.app.di.ApplicationScope
import dagger.hilt.android.AndroidEntryPoint
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Accessibility service entry point. Only lightweight filtering happens here: node access is
 * delegated to the bounded scanner/clicker adapter, matching and session state live in pure
 * Kotlin engines, and configuration comes from the repository-driven [PolicyRuntime].
 *
 * The system-level package filter is always restricted to the currently allowed packages (and
 * an active preview target), or to this app's own package when idle, so no other app's events
 * are delivered or inspected.
 */
@AndroidEntryPoint
class LightHopAccessibilityService : AccessibilityService() {

    @Inject lateinit var runtime: PolicyRuntime
    @Inject lateinit var previewController: PreviewController
    @Inject lateinit var stats: StatsRepository
    @Inject lateinit var diagnostics: DiagnosticsStore
    @Inject @ApplicationScope lateinit var appScope: CoroutineScope

    private var engine: RecognitionEngine? = null
    private var previewEngine: PreviewEngine? = null
    private var engineScope: CoroutineScope? = null
    private var collectorsJob: Job? = null
    private var watchedPackages: Set<String> = emptySet()

    override fun onServiceConnected() {
        super.onServiceConnected()
        engine?.onServiceDisconnected()
        collectorsJob?.cancel()
        engineScope?.cancel()

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        engineScope = scope
        val clock = MonotonicClock { SystemClock.elapsedRealtime() }
        val scanner = AndroidNodeScanner(this)
        val created = RecognitionEngine(
            scope = scope,
            clock = clock,
            scanner = scanner,
            clicker = AndroidNodeClicker(this),
            onSessionStarted = { _, version -> RecognitionProbe.onSessionStarted(version) },
            onScan = { report -> RecognitionProbe.onScanReport(report) },
            onVerification = { report -> RecognitionProbe.onVerification(report) },
            onOutcome = { outcome -> onEngineOutcome(outcome) }
        )
        val createdPreview = PreviewEngine(
            scope = scope,
            clock = clock,
            scanner = scanner,
            onOutcome = { outcome -> previewController.onEngineOutcome(outcome) }
        )
        engine = created
        previewEngine = createdPreview

        val initial = runtime.snapshot.value
        created.updatePolicy(initial.policy)
        created.setRunning(initial.masterEnabled && initial.loaded)

        ServiceHandle.active = this
        ServiceStatusStore.markConnected()
        runtime.onServiceConnected()
        RecognitionProbe.onServiceConnected(initial.policy.version)

        collectorsJob = scope.launch {
            launch {
                runtime.snapshot.collect { snap ->
                    val eng = engine ?: return@collect
                    if (!snap.loaded) return@collect
                    if (eng.policyVersion != snap.policy.version) {
                        eng.updatePolicy(snap.policy)
                        RecognitionProbe.onPolicyApplied(snap.policy.version)
                    }
                    eng.setRunning(snap.masterEnabled)
                    updateFilter(snap.policy.allowedPackages, previewController.state.value)
                }
            }
            launch {
                previewController.state.collect { state ->
                    val pEngine = previewEngine ?: return@collect
                    val watching = state as? PreviewState.Waiting
                    if (watching != null) {
                        if (pEngine.activeRequestId != watching.requestId) {
                            pEngine.start(
                                PreviewRequest(
                                    id = watching.requestId,
                                    packageName = watching.packageName,
                                    activity = watching.resolvedActivity,
                                    expectedIdentity = watching.identity
                                )
                            )
                        }
                    } else if (pEngine.activeRequestId != null) {
                        pEngine.cancel()
                    }
                    updateFilter(runtime.snapshot.value.policy.allowedPackages, state)
                }
            }
            launch {
                runtime.snapshot
                    .map { it.loaded to it.masterEnabled }
                    .distinctUntilChanged()
                    .collect { (loaded, master) ->
                        engine?.setRunning(loaded && master)
                    }
            }
        }
    }

    private fun onEngineOutcome(outcome: SessionOutcome) {
        RecognitionProbe.onOutcome(outcome)
        val recording = runtime.snapshot.value.recordingEnabled
        when (outcome) {
            is SessionOutcome.Confirmed -> {
                if (recording) stats.submitConfirmed(
                    sessionId = UUID.randomUUID().toString(),
                    packageName = outcome.packageName,
                    ruleId = outcome.ruleId,
                    occurredAtMs = System.currentTimeMillis()
                )
                diagnostics.onConfirmed(outcome.packageName, recording)
            }
            is SessionOutcome.Rejected -> diagnostics.record(outcome.packageName, outcome.reason, recording)
            is SessionOutcome.Cancelled -> diagnostics.record(outcome.packageName, outcome.reason, recording)
            is SessionOutcome.Unconfirmed -> diagnostics.record(outcome.packageName, outcome.reason, recording)
            is SessionOutcome.ActionSubmitted -> Unit
        }
    }

    /**
     * Keeps the system package filter non-empty: when there is nothing to watch, only this app's
     * own package is listed and its events are ignored. This avoids both observing unrelated
     * apps and disabling the service between selections.
     */
    private fun updateFilter(allowedPackages: Set<String>, previewState: PreviewState) {
        val next = LinkedHashSet<String>()
        next += allowedPackages
        val waiting = previewState as? PreviewState.Waiting
        if (waiting != null) next += waiting.packageName
        if (next.isEmpty()) next += packageName
        if (next == watchedPackages) return
        watchedPackages = next
        val info = serviceInfo ?: return
        info.packageNames = next.toTypedArray()
        serviceInfo = info
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val activeEngine = engine ?: return
        val activePreview = previewEngine ?: return
        if (event == null) {
            activeEngine.onWindowIdentityLost()
            activePreview.onWindowIdentityLost()
            return
        }
        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) {
            return
        }
        val pkg = event.packageName?.toString() ?: return
        if (pkg !in watchedPackages) return
        if (pkg == packageName) {
            // Own app events are only the idle sentinel or the user returning to LightHop.
            activeEngine.onWindowIdentityLost()
            activePreview.onWindowIdentityLost()
            return
        }
        RecognitionProbe.onTargetEvent()

        when (type) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val activityClass = event.className?.toString()
                val windowId = event.windowId
                val hasPageIdentity = !activityClass.isNullOrBlank()
                val hasWindowIdentity = windowId >= 0
                RecognitionProbe.onTargetWindowState(
                    pageIdentity = hasPageIdentity,
                    windowIdentity = hasWindowIdentity
                )
                if (!hasWindowIdentity) RecognitionProbe.onMissingWindowIdentity()
                val age = SystemClock.uptimeMillis() - event.eventTime
                activeEngine.onWindowState(pkg, activityClass.orEmpty(), windowId.toLong(), age)
                activePreview.onWindowState(pkg, activityClass.orEmpty(), windowId.toLong(), age)
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                RecognitionProbe.onTargetContentChange()
                val windowId = event.windowId.toLong()
                activeEngine.onContentChanged(pkg, windowId)
                activePreview.onContentChanged(pkg, windowId)
            }
            else -> return
        }
    }

    override fun onInterrupt() {
        stopEngine(interrupted = true)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        stopEngine(interrupted = false)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        stopEngine(interrupted = false)
        super.onDestroy()
    }

    private fun stopEngine(interrupted: Boolean) {
        val hadEngine = engine != null || previewEngine != null
        collectorsJob?.cancel()
        collectorsJob = null
        engine?.onServiceDisconnected()
        previewEngine?.onServiceDisconnected()
        engine = null
        previewEngine = null
        engineScope?.cancel()
        engineScope = null
        if (!hadEngine && ServiceHandle.active !== this) return
        if (ServiceHandle.active === this) ServiceHandle.active = null
        ServiceStatusStore.markDisconnected(interrupted)
        RecognitionProbe.onServiceDisconnected()
        diagnostics.clear()
        previewController.onServiceDisconnected()
        val permissionEnabled = AccessibilityPermission.isEnabledInSettings(this)
        appScope.launch { runtime.onServiceStopped(permissionEnabled) }
    }

    internal fun ownsSession(sessionId: Long, version: Long): Boolean =
        ServiceHandle.active === this && engine?.activeSessionId == sessionId && engine?.policyVersion == version

    internal fun engineForTests(): RecognitionEngine? = engine
}
