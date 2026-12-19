package com.lighthop.app.core.engine

import com.lighthop.app.core.matcher.CompiledRule
import com.lighthop.app.core.matcher.Decision
import com.lighthop.app.core.matcher.DefaultRuleMatcher
import com.lighthop.app.core.matcher.MatchInput
import com.lighthop.app.core.matcher.RejectReason
import com.lighthop.app.core.matcher.RuleMatcher
import com.lighthop.app.core.matcher.resolveActivityName
import com.lighthop.app.core.scan.NodeScanner
import com.lighthop.app.core.scan.ScanOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Immutable recognition policy snapshot published to the engine. */
data class RecognitionPolicy(
    val version: Long,
    val allowedPackages: Set<String>,
    val rules: List<CompiledRule>
)

data class RecognitionConfig(
    val maxScansPerSession: Int = 8,
    val contentDebounceMs: Long = 100,
    val cooldownMs: Long = 3000
)

fun interface MonotonicClock {
    fun nowMs(): Long
}

/** Outcomes only describe a recognition decision. P1 has no click executor at all. */
sealed interface SessionOutcome {
    val sessionId: Long
    val policyVersion: Long
    val packageName: String
    val activity: String
    val scans: Int

    data class CandidateFound(
        override val sessionId: Long,
        override val policyVersion: Long,
        override val packageName: String,
        override val activity: String,
        override val scans: Int,
        val ruleId: String
    ) : SessionOutcome

    data class Rejected(
        override val sessionId: Long,
        override val policyVersion: Long,
        override val packageName: String,
        override val activity: String,
        override val scans: Int,
        val reason: RejectReason
    ) : SessionOutcome

    data class Cancelled(
        override val sessionId: Long,
        override val policyVersion: Long,
        override val packageName: String,
        override val activity: String,
        override val scans: Int,
        val reason: RejectReason
    ) : SessionOutcome
}

/** Per-scan diagnostics: counts and a reason enum only. */
data class ScanReport(
    val sessionId: Long,
    val scans: Int,
    val candidateCount: Int,
    val reason: RejectReason?,
    val nodeCount: Int,
    val scanComplete: Boolean,
    val elapsedMs: Long
)

/**
 * Pure recognition session state machine (no Android framework types).
 *
 * Threading: all public methods and coroutine continuations must run on one thread
 * (the Android service uses Dispatchers.Main.immediate).
 *
 * Rules enforced here:
 * - a session only starts from a window-state event on an allowed package's splash activity
 * - first scan immediately, later content events are coalesced by 100ms, one pending scan only
 * - events never extend the deadline; each rule's timeout is checked by the matcher
 * - at most 8 scans per session, then BUDGET_EXHAUSTED
 * - duplicate window-state events never reopen the same launch
 * - pause / revoke / policy change / service disconnect cancels the active session and never replays
 * - minimum 3s cooldown per package between sessions
 * - P1 never clicks: a unique candidate simply ends the session with CandidateFound
 */
class RecognitionEngine(
    private val scope: CoroutineScope,
    private val clock: MonotonicClock,
    private val scanner: NodeScanner,
    private val config: RecognitionConfig = RecognitionConfig(),
    private val matcher: RuleMatcher = DefaultRuleMatcher,
    private val onSessionStarted: (sessionId: Long, policyVersion: Long) -> Unit = { _, _ -> },
    private val onScan: (ScanReport) -> Unit = {},
    private val onOutcome: (SessionOutcome) -> Unit = {}
) {
    private data class LaunchKey(val packageName: String, val activity: String, val windowId: Long)

    private class Session(
        val id: Long,
        val policyVersion: Long,
        val packageName: String,
        val activity: String,
        val windowId: Long,
        val startedAtMs: Long,
        val maxTimeoutMs: Int,
        val rules: List<CompiledRule>
    ) {
        var scans: Int = 0
        var pendingScan: Job? = null
        var deadlineJob: Job? = null
        var finished: Boolean = false
    }

    private var policy: RecognitionPolicy? = null
    private var running: Boolean = false
    private var nextSessionId: Long = 1L
    private var session: Session? = null
    private var staleLaunch: LaunchKey? = null
    private val cooldownUntil = mutableMapOf<String, Long>()

    var policyVersion: Long? = null
        private set

    var activeSessionId: Long? = null
        private set

    fun updatePolicy(newPolicy: RecognitionPolicy?) {
        session?.let { finishCancelled(it, RejectReason.POLICY_CHANGED) }
        policy = newPolicy?.copy(
            allowedPackages = newPolicy.allowedPackages.toSet(),
            rules = newPolicy.rules.map { it.copy(regions = it.regions.toSet()) }
        )
        policyVersion = newPolicy?.version
    }

    fun setRunning(enabled: Boolean) {
        running = enabled
        if (!enabled) session?.let { finishCancelled(it, RejectReason.SERVICE_PAUSED) }
    }

    fun onServiceDisconnected() {
        running = false
        session?.let { finishCancelled(it, RejectReason.SERVICE_DISCONNECTED) }
    }

    /** Debug-only helper used by instrumented tests; never called by product code. */
    fun resetSessionState() {
        session?.let { cancelJobsOnly(it) }
        session = null
        activeSessionId = null
        staleLaunch = null
        cooldownUntil.clear()
    }

    fun onWindowIdentityLost() {
        session?.let { finishCancelled(it, RejectReason.STALE_WINDOW) }
    }

    fun onWindowState(packageName: String, rawActivity: String, windowId: Long) {
        if (windowId < 0 || rawActivity.isBlank()) {
            onWindowIdentityLost()
            return
        }
        val resolvedActivity = resolveActivityName(packageName, rawActivity)
        val key = LaunchKey(packageName, resolvedActivity, windowId)
        val active = session
        if (active != null) {
            if (active.packageName == packageName && active.activity == resolvedActivity && active.windowId == windowId) {
                // Repeated window-state event in the same window: never reopen or extend the session.
                return
            }
            finishCancelled(active, RejectReason.STALE_WINDOW)
        }

        val currentPolicy = policy ?: return
        if (!running) return

        if (packageName !in currentPolicy.allowedPackages) {
            staleLaunch = null // any other package is credible evidence of leaving
            return
        }

        val pageRules = currentPolicy.rules.filter {
            it.enabled && it.packageName == packageName &&
                resolveActivityName(it.packageName, it.activity) == resolvedActivity
        }
        if (pageRules.isEmpty()) {
            // Non-splash page or app without splash rule: leave evidence, never scan.
            if (staleLaunch?.packageName == packageName) staleLaunch = null
            return
        }

        if (staleLaunch == key) return

        val now = clock.nowMs()
        val cooldown = cooldownUntil[packageName]
        if (cooldown != null && now < cooldown) return

        val maxTimeoutMs = pageRules.maxOf { it.timeoutMs }
        val created = Session(
            id = nextSessionId++,
            policyVersion = currentPolicy.version,
            packageName = packageName,
            activity = resolvedActivity,
            windowId = windowId,
            startedAtMs = now,
            maxTimeoutMs = maxTimeoutMs,
            rules = pageRules
        )
        session = created
        activeSessionId = created.id
        onSessionStarted(created.id, created.policyVersion)
        created.deadlineJob = scope.launch {
            delay(maxTimeoutMs.toLong())
            onDeadline(created.id)
        }
        runScan(created)
    }

    fun onContentChanged(packageName: String, windowId: Long) {
        val active = session ?: return
        if (active.packageName != packageName || active.windowId != windowId) {
            finishCancelled(active, RejectReason.STALE_WINDOW)
            staleLaunch = null // the window the session was bound to is gone
            return
        }
        if (!running) return
        // Coalesce content changes: keep only the newest pending scan, never touch the deadline.
        active.pendingScan?.cancel()
        active.pendingScan = scope.launch {
            delay(config.contentDebounceMs)
            runScan(active)
        }
    }

    private fun runScan(active: Session) {
        if (session !== active || active.finished) return
        if (clock.nowMs() - active.startedAtMs >= active.maxTimeoutMs) {
            finishRejected(active, RejectReason.EXPIRED)
            return
        }
        if (active.scans >= config.maxScansPerSession) {
            finishRejected(active, RejectReason.BUDGET_EXHAUSTED)
            return
        }
        active.scans += 1
        val outcome = try {
            scanner.scan(active.packageName, active.windowId)
        } catch (_: Exception) {
            ScanOutcome(nodes = emptyList(), complete = false, failed = true)
        }
        if (session !== active || active.finished) return

        // Synchronous window queries may outlast one or more rules while the deadline
        // job is waiting on this same thread. Match against the completion time.
        val elapsed = clock.nowMs() - active.startedAtMs
        if (elapsed >= active.maxTimeoutMs) {
            onScan(ScanReport(active.id, active.scans, 0, RejectReason.EXPIRED, outcome.nodes.size, outcome.complete, elapsed))
            finishRejected(active, RejectReason.EXPIRED)
            return
        }
        if (outcome.staleWindow) {
            onScan(ScanReport(active.id, active.scans, 0, RejectReason.STALE_WINDOW, 0, false, elapsed))
            staleLaunch = null
            finishRejected(active, RejectReason.STALE_WINDOW)
            return
        }
        val windowBounds = outcome.windowBounds
        if (outcome.failed || windowBounds == null) {
            onScan(ScanReport(active.id, active.scans, 0, RejectReason.SCAN_FAILED, outcome.nodes.size, outcome.complete, elapsed))
            finishRejected(active, RejectReason.SCAN_FAILED)
            return
        }

        val decision = matcher.decide(
            MatchInput(
                packageName = active.packageName,
                activity = active.activity,
                elapsedMs = elapsed,
                nodes = outcome.nodes,
                scanComplete = outcome.complete,
                windowBounds = windowBounds
            ),
            active.rules
        )

        when (decision) {
            is Decision.Candidate -> {
                onScan(ScanReport(active.id, active.scans, 1, null, outcome.nodes.size, outcome.complete, elapsed))
                endSession(active)
                onOutcome(
                    SessionOutcome.CandidateFound(
                        sessionId = active.id,
                        policyVersion = active.policyVersion,
                        packageName = active.packageName,
                        activity = active.activity,
                        scans = active.scans,
                        ruleId = decision.ruleId
                    )
                )
            }
            is Decision.Skip -> {
                onScan(ScanReport(active.id, active.scans, 0, decision.reason, outcome.nodes.size, outcome.complete, elapsed))
                when (decision.reason) {
                    // Retryable within the remaining window: wait for later content updates.
                    RejectReason.NO_MATCH,
                    RejectReason.NOT_CLICKABLE,
                    RejectReason.OUT_OF_REGION -> {
                        if (active.scans >= config.maxScansPerSession) {
                            finishRejected(active, RejectReason.BUDGET_EXHAUSTED)
                        }
                    }
                    else -> finishRejected(active, decision.reason)
                }
            }
        }
    }

    private fun onDeadline(sessionId: Long) {
        val active = session ?: return
        if (active.id != sessionId || active.finished) return
        active.pendingScan?.cancel()
        finishRejected(active, RejectReason.EXPIRED)
    }

    private fun finishRejected(active: Session, reason: RejectReason) {
        if (active.finished) return
        endSession(active)
        onOutcome(
            SessionOutcome.Rejected(
                sessionId = active.id,
                policyVersion = active.policyVersion,
                packageName = active.packageName,
                activity = active.activity,
                scans = active.scans,
                reason = reason
            )
        )
    }

    private fun finishCancelled(active: Session, reason: RejectReason) {
        if (active.finished) return
        endSession(active)
        onOutcome(
            SessionOutcome.Cancelled(
                sessionId = active.id,
                policyVersion = active.policyVersion,
                packageName = active.packageName,
                activity = active.activity,
                scans = active.scans,
                reason = reason
            )
        )
    }

    private fun endSession(active: Session) {
        if (active.finished) return
        active.finished = true
        active.pendingScan?.cancel()
        active.deadlineJob?.cancel()
        if (session === active) {
            session = null
            activeSessionId = null
        }
        staleLaunch = LaunchKey(active.packageName, active.activity, active.windowId)
        cooldownUntil[active.packageName] = clock.nowMs() + config.cooldownMs
    }

    private fun cancelJobsOnly(active: Session) {
        active.finished = true
        active.pendingScan?.cancel()
        active.deadlineJob?.cancel()
    }
}
