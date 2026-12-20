package com.lighthop.app.core.engine

import com.lighthop.app.core.matcher.RejectReason
import com.lighthop.app.core.matcher.resolveActivityName
import com.lighthop.app.core.model.AppIdentity
import com.lighthop.app.core.rules.GenericPreviewMatcher
import com.lighthop.app.core.rules.PreviewCandidate
import com.lighthop.app.core.scan.NodeScanner
import com.lighthop.app.core.scan.ScanOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** In-memory request for one read-only preview. Never persisted and never wired to a clicker. */
data class PreviewRequest(
    val id: Long,
    val packageName: String,
    val activity: String,
    val timeoutMs: Int = 8000,
    val expectedIdentity: AppIdentity? = null
)

sealed interface PreviewOutcome {
    val requestId: Long

    data class Matched(override val requestId: Long, val candidate: PreviewCandidate) : PreviewOutcome
    data class Failed(override val requestId: Long, val reason: RejectReason) : PreviewOutcome
    data class Cancelled(override val requestId: Long, val reason: RejectReason? = null) : PreviewOutcome
}

/**
 * Read-only generic preview state machine for unadapted apps. It shares the scan budget and
 * safety limits with recognition, but has no clicker port at all and never executes an action.
 *
 * Threading: like [RecognitionEngine], every method and continuation runs on one thread.
 */
class PreviewEngine(
    private val scope: CoroutineScope,
    private val clock: MonotonicClock,
    private val scanner: NodeScanner,
    private val config: RecognitionConfig = RecognitionConfig(),
    private val onOutcome: (PreviewOutcome) -> Unit = {}
) {
    private class Active(val request: PreviewRequest, val startedAtMs: Long) {
        var scans = 0
        var windowId = -1L
        var pendingScan: Job? = null
        var deadlineJob: Job? = null
        var finished = false
    }

    private var active: Active? = null

    val activeRequestId: Long? get() = active?.request?.id

    fun start(request: PreviewRequest) {
        active?.let { finish(it, PreviewOutcome.Cancelled(it.request.id)) }
        val created = Active(request, clock.nowMs())
        active = created
        created.deadlineJob = scope.launch {
            delay(request.timeoutMs.toLong())
            if (active === created && !created.finished) {
                finish(created, PreviewOutcome.Failed(request.id, RejectReason.EXPIRED))
            }
        }
    }

    fun cancel() {
        active?.let { finish(it, PreviewOutcome.Cancelled(it.request.id)) }
    }

    fun onServiceDisconnected() {
        active?.let { finish(it, PreviewOutcome.Cancelled(it.request.id, RejectReason.SERVICE_DISCONNECTED)) }
    }

    fun onWindowIdentityLost() {
        active?.let { finish(it, PreviewOutcome.Failed(it.request.id, RejectReason.STALE_WINDOW)) }
    }

    fun onWindowState(packageName: String, rawActivity: String, windowId: Long, eventAgeMs: Long = 0) {
        val current = active ?: return
        if (current.finished) return
        if (packageName != current.request.packageName) return
        if (resolveActivityName(packageName, rawActivity) != current.request.activity) return
        if (windowId < 0 || eventAgeMs < 0) {
            finish(current, PreviewOutcome.Failed(current.request.id, RejectReason.STALE_WINDOW))
            return
        }
        val elapsed = clock.nowMs() - current.startedAtMs
        if (eventAgeMs >= current.request.timeoutMs || elapsed >= current.request.timeoutMs) {
            finish(current, PreviewOutcome.Failed(current.request.id, RejectReason.EXPIRED))
            return
        }
        if (current.windowId == windowId && current.scans > 0) return
        current.windowId = windowId
        current.pendingScan?.cancel()
        scan(current)
    }

    fun onContentChanged(packageName: String, windowId: Long) {
        val current = active ?: return
        if (current.finished) return
        if (packageName != current.request.packageName || windowId != current.windowId) return
        current.pendingScan?.cancel()
        current.pendingScan = scope.launch {
            delay(config.contentDebounceMs)
            scan(current)
        }
    }

    private fun scan(current: Active) {
        if (active !== current || current.finished) return
        val now = clock.nowMs()
        if (now - current.startedAtMs >= current.request.timeoutMs) {
            finish(current, PreviewOutcome.Failed(current.request.id, RejectReason.EXPIRED))
            return
        }
        if (current.scans >= config.maxScansPerSession) {
            finish(current, PreviewOutcome.Failed(current.request.id, RejectReason.BUDGET_EXHAUSTED))
            return
        }
        current.scans += 1
        val outcome: ScanOutcome = try {
            scanner.scan(current.request.packageName, current.windowId, current.request.expectedIdentity)
        } catch (_: Exception) {
            finish(current, PreviewOutcome.Failed(current.request.id, RejectReason.SCAN_FAILED))
            return
        }
        if (active !== current || current.finished) return
        if (clock.nowMs() - current.startedAtMs >= current.request.timeoutMs) {
            finish(current, PreviewOutcome.Failed(current.request.id, RejectReason.EXPIRED))
            return
        }
        if (outcome.staleWindow) {
            finish(current, PreviewOutcome.Failed(current.request.id, RejectReason.STALE_WINDOW))
            return
        }
        val bounds = outcome.windowBounds
        if (outcome.failed || bounds == null) {
            finish(current, PreviewOutcome.Failed(current.request.id, RejectReason.SCAN_FAILED))
            return
        }
        when (val decision = GenericPreviewMatcher.decide(current.request.packageName, outcome.nodes, outcome.complete, bounds)) {
            is GenericPreviewMatcher.Decision.Candidate ->
                finish(current, PreviewOutcome.Matched(current.request.id, decision.candidate))
            is GenericPreviewMatcher.Decision.Failed ->
                finish(current, PreviewOutcome.Failed(current.request.id, decision.reason))
            is GenericPreviewMatcher.Decision.Retry -> {
                if (current.scans >= config.maxScansPerSession) {
                    finish(current, PreviewOutcome.Failed(current.request.id, RejectReason.BUDGET_EXHAUSTED))
                }
            }
        }
    }

    private fun finish(current: Active, outcome: PreviewOutcome) {
        if (current.finished) return
        current.finished = true
        current.pendingScan?.cancel()
        current.deadlineJob?.cancel()
        if (active === current) active = null
        onOutcome(outcome)
    }
}
