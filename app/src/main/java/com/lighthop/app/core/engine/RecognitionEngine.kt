package com.lighthop.app.core.engine

import com.lighthop.app.core.matcher.CompiledRule
import com.lighthop.app.core.matcher.Decision
import com.lighthop.app.core.matcher.DefaultRuleMatcher
import com.lighthop.app.core.matcher.MatchInput
import com.lighthop.app.core.matcher.RejectReason
import com.lighthop.app.core.matcher.RuleMatcher
import com.lighthop.app.core.matcher.RuleSource
import com.lighthop.app.core.matcher.resolveActivityName
import com.lighthop.app.core.model.AppIdentity
import com.lighthop.app.core.model.NodeSnapshot
import com.lighthop.app.core.model.RectI
import com.lighthop.app.core.scan.NodeScanner
import com.lighthop.app.core.scan.ScanOutcome
import com.lighthop.app.core.rules.AutomaticSkip
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Immutable recognition policy snapshot published to the engine.
 *
 * [confirmedContentActivities] maps a package name to the fully-qualified activity that is
 * accepted as positive post-click evidence ("known content page"). Packages without an entry
 * can never be reported as a confirmed skip.
 */
data class RecognitionPolicy(
    val version: Long,
    val allowedPackages: Set<String>,
    val rules: List<CompiledRule>,
    val confirmedContentActivities: Map<String, String> = emptyMap(),
    /** Installed identity each allowed package was verified against when the policy was built. */
    val verifiedApps: Map<String, AppIdentity> = emptyMap()
)

data class RecognitionConfig(
    val maxScansPerSession: Int = 8,
    val contentDebounceMs: Long = 100,
    val cooldownMs: Long = 3000,
    val confirmationWindowMs: Long = 1000
)

fun interface MonotonicClock {
    fun nowMs(): Long
}

/** Outcomes only describe recognition/execution state. A submitted click is never proof of a skip. */
sealed interface SessionOutcome {
    val sessionId: Long
    val policyVersion: Long
    val packageName: String
    val activity: String
    val scans: Int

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

    /** The single click request was accepted by the system; post-click observation started. */
    data class ActionSubmitted(
        override val sessionId: Long,
        override val policyVersion: Long,
        override val packageName: String,
        override val activity: String,
        override val scans: Int,
        val ruleId: String
    ) : SessionOutcome

    /** Positive post-click evidence (known same-package content page in a new window) arrived. */
    data class Confirmed(
        override val sessionId: Long,
        override val policyVersion: Long,
        override val packageName: String,
        override val activity: String,
        override val scans: Int,
        val ruleId: String
    ) : SessionOutcome

    /** A click was attempted (or raised for confirmation) but the skip could not be confirmed. */
    data class Unconfirmed(
        override val sessionId: Long,
        override val policyVersion: Long,
        override val packageName: String,
        override val activity: String,
        override val scans: Int,
        val ruleId: String?,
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

/** One post-recognition re-verification round: counts and a reason enum only. */
data class VerificationReport(
    val sessionId: Long,
    val scans: Int,
    val candidate: Boolean,
    val reason: RejectReason?,
    val nodeCount: Int,
    val elapsedMs: Long
)

/**
 * Pure recognition + guarded execution state machine (no Android framework types).
 *
 * Threading: all public methods and coroutine continuations must run on one thread
 * (the Android service uses Dispatchers.Main.immediate).
 *
 * Rules enforced here:
 * - a session only starts from a window-state event on an allowed package's splash activity
 * - first scan immediately, later content events are coalesced by 100ms, one pending scan only
 * - events never extend the deadline; each rule's timeout is checked by the matcher
 * - at most 8 scans per session (re-verification reads count toward the budget), then BUDGET_EXHAUSTED
 * - duplicate window-state events never reopen the same launch
 * - pause / revoke / policy change / service disconnect cancels the active session or observation
 * - minimum 3s cooldown per package between sessions
 * - a unique candidate triggers a fresh verification read; only then is the single attempt
 *   claimed and the click port invoked at most once. Refused / failed / unactionable ends the
 *   session without retry; accepted enters a bounded observation window for a known content page
 * - observation never scans or clicks again; pause / policy change / disconnect / leaving the
 *   target cancel it as unconfirmed
 */
class RecognitionEngine(
    private val scope: CoroutineScope,
    private val clock: MonotonicClock,
    private val scanner: NodeScanner,
    private val config: RecognitionConfig = RecognitionConfig(),
    private val matcher: RuleMatcher = DefaultRuleMatcher,
    private val clicker: NodeClicker = NodeClicker { ClickResult.NotActionable(RejectReason.ACTION_UNAVAILABLE) },
    private val onSessionStarted: (sessionId: Long, policyVersion: Long) -> Unit = { _, _ -> },
    private val onScan: (ScanReport) -> Unit = {},
    private val onVerification: (VerificationReport) -> Unit = {},
    private val onOutcome: (SessionOutcome) -> Unit = {}
) {
    private class Session(
        val id: Long,
        val policyVersion: Long,
        val packageName: String,
        var activity: String,
        var windowId: Long,
        val startedAtMs: Long,
        val maxTimeoutMs: Int,
        val expectedIdentity: AppIdentity?,
        var rules: List<CompiledRule>
    ) {
        var redirected = false
        var followedAdWindow = false
        var scans: Int = 0
        var pendingScan: Job? = null
        var deadlineJob: Job? = null
        var finished: Boolean = false
        var attempted: Boolean = false

        /**
         * Set once a scan has observed every splash-page marker exactly once. Before that, a
         * missing marker means the page is still loading; afterwards it means the page changed.
         */
        var markerSeen: Boolean = false
    }

    private class Confirmation(
        val sessionId: Long,
        val policyVersion: Long,
        val packageName: String,
        val activity: String,
        val splashWindowId: Long,
        val ruleId: String,
        val confirmedContentActivity: String,
        val scans: Int,
        val startedAtMs: Long
    ) {
        var timeoutJob: Job? = null
        var finished: Boolean = false
    }

    private var policy: RecognitionPolicy? = null
    private var running: Boolean = false
    private var nextSessionId: Long = 1L
    private var session: Session? = null
    private var confirmation: Confirmation? = null
    // P2 permits only fresh fixture windows. Reject reused or out-of-order IDs
    // conservatively; keep one number per authorized package, never page history.
    private val latestSplashWindow = mutableMapOf<String, Long>()
    private val cooldownUntil = mutableMapOf<String, Long>()

    var policyVersion: Long? = null
        private set

    var activeSessionId: Long? = null
        private set

    /** Debug/test visibility only: session id currently awaiting post-click evidence. */
    val awaitingConfirmationSessionId: Long?
        get() = confirmation?.sessionId

    fun updatePolicy(newPolicy: RecognitionPolicy?) {
        confirmation?.let { finishConfirmation(it, confirmed = false, reason = RejectReason.POLICY_CHANGED) }
        session?.let { finishCancelled(it, RejectReason.POLICY_CHANGED) }
        policy = newPolicy?.copy(
            allowedPackages = newPolicy.allowedPackages.toSet(),
            rules = newPolicy.rules.map { it.copy(regions = it.regions.toSet()) },
            confirmedContentActivities = newPolicy.confirmedContentActivities.toMap(),
            verifiedApps = newPolicy.verifiedApps.toMap()
        )
        policyVersion = newPolicy?.version
    }

    fun setRunning(enabled: Boolean) {
        running = enabled
        if (!enabled) {
            confirmation?.let { finishConfirmation(it, confirmed = false, reason = RejectReason.SERVICE_PAUSED) }
            session?.let { finishCancelled(it, RejectReason.SERVICE_PAUSED) }
        }
    }

    fun onServiceDisconnected() {
        running = false
        confirmation?.let { finishConfirmation(it, confirmed = false, reason = RejectReason.SERVICE_DISCONNECTED) }
        session?.let { finishCancelled(it, RejectReason.SERVICE_DISCONNECTED) }
    }

    /** Debug-only helper used by instrumented tests; never called by product code. */
    fun resetSessionState() {
        session?.let { cancelJobsOnly(it) }
        session = null
        activeSessionId = null
        confirmation?.let {
            it.finished = true
            it.timeoutJob?.cancel()
        }
        confirmation = null
        latestSplashWindow.clear()
        cooldownUntil.clear()
    }

    fun onWindowIdentityLost() {
        confirmation?.let { finishConfirmation(it, false, RejectReason.STALE_WINDOW) }
        session?.let { finishCancelled(it, RejectReason.STALE_WINDOW) }
    }

    fun onWindowState(
        packageName: String, rawActivity: String, windowId: Long, eventAgeMs: Long = 0,
        declaredAdPage: Boolean = false, declaredLanding: Boolean = false,
        declaredRedirect: Boolean = false
    ) {
        if (windowId < 0 || rawActivity.isBlank() || eventAgeMs < 0) {
            onWindowIdentityLost()
            return
        }
        val resolvedActivity = resolveActivityName(packageName, rawActivity)
        val dedicated = declaredAdPage && AutomaticSkip.isAdPage(packageName, resolvedActivity)

        val landing = declaredLanding && AutomaticSkip.isLanding(packageName, resolvedActivity)

        // Observation of the post-click window transition happens before any new recognition work.
        confirmation?.let { pending ->
            handleConfirmationWindow(pending, packageName, resolvedActivity, windowId, eventAgeMs)
        }

        val active = session
        if (active != null) {
            if (active.packageName == packageName && active.activity == resolvedActivity && active.windowId == windowId) {
                // Repeated window-state event in the same window: never reopen or extend the session.
                return
            }
            // Framework panes can emit state events without replacing the Activity.
            // The live root must still match this package and window on every read.
            if (active.packageName == packageName &&
                active.rules.first().source == RuleSource.AUTOMATIC &&
                (rawActivity.startsWith("android.") ||
                    rawActivity.startsWith("androidx."))) return
            val redirect = declaredRedirect && !active.redirected &&
                clock.nowMs() - active.startedAtMs < 1500 && AutomaticSkip.canRedirect(packageName, resolvedActivity)
            // Keep the original timer, scan and click budgets across the launcher redirect.
            if (running && active.packageName == packageName && !active.attempted &&
                !active.followedAdWindow && windowId > active.windowId &&
                active.rules.all { it.source == RuleSource.AUTOMATIC } &&
                (dedicated || redirect || (landing && !active.redirected)) &&
                clock.nowMs() - eventAgeMs >= active.startedAtMs) {
                active.pendingScan?.cancel()
                active.redirected = true
                active.followedAdWindow = dedicated
                active.windowId = windowId
                latestSplashWindow[packageName] = windowId
                active.activity = resolvedActivity
                active.rules = active.rules.map { it.copy(activity = resolvedActivity) }
                runScan(active)
                return
            }
            finishCancelled(active, RejectReason.STALE_WINDOW)
        }

        val currentPolicy = policy ?: return
        if (!running) return

        if (packageName !in currentPolicy.allowedPackages) return

        val exactRules = currentPolicy.rules.filter {
            it.enabled && it.packageName == packageName &&
                resolveActivityName(it.packageName, it.activity) == resolvedActivity
        }
        // Android may never expose the router's window. Only a manifest-verified,
        // landing or dedicated splash-ad activity may start directly in that case.
        val pageRules = if (exactRules.isEmpty() && (dedicated || landing)) {
            currentPolicy.rules.filter {
                it.enabled && it.packageName == packageName && it.source == RuleSource.AUTOMATIC
            }.map { it.copy(activity = resolvedActivity) }
        } else exactRules
        if (pageRules.isEmpty()) return
        if (windowId <= (latestSplashWindow[packageName] ?: -1L)) return
        // A launch seen during cooldown cannot become eligible via a later duplicate.
        latestSplashWindow[packageName] = windowId

        val now = clock.nowMs()
        val cooldown = cooldownUntil[packageName]
        if (cooldown != null && now - eventAgeMs < cooldown) return

        val maxTimeoutMs = pageRules.maxOf { it.timeoutMs }
        if (eventAgeMs >= maxTimeoutMs) return
        val created = Session(
            id = nextSessionId++,
            policyVersion = currentPolicy.version,
            packageName = packageName,
            activity = resolvedActivity,
            windowId = windowId,
            startedAtMs = now - eventAgeMs,
            maxTimeoutMs = maxTimeoutMs,
            expectedIdentity = currentPolicy.verifiedApps[packageName],
            rules = pageRules
        )
        created.followedAdWindow = dedicated
        session = created
        activeSessionId = created.id
        onSessionStarted(created.id, created.policyVersion)
        created.deadlineJob = scope.launch {
            delay(maxTimeoutMs - eventAgeMs)
            onDeadline(created.id)
        }
        // A launcher alias can dispatch its landing event before the active root switches.
        // Yield to the real window, keeping the deadline measured from the first event.
        if (landing && exactRules.isEmpty() && eventAgeMs < 180) {
            created.pendingScan = scope.launch {
                delay(180 - eventAgeMs)
                runScan(created)
            }
        } else runScan(created)
    }

    fun onContentChanged(packageName: String, windowId: Long) {
        // During post-click observation content updates are ignored entirely: no scan, no click.
        if (confirmation != null) return
        val active = session ?: return
        if (active.packageName != packageName || active.windowId != windowId) {
            // A queued content notification can precede its Activity event. It cannot
            // authorize a scan. Every scheduled read checks the live window independently.
            if (active.packageName == packageName && windowId >= 0 &&
                active.rules.first().source == RuleSource.AUTOMATIC) return
            finishCancelled(active, RejectReason.STALE_WINDOW)
            return
        }
        if (!running || active.attempted) return
        if (active.rules.first().source == RuleSource.AUTOMATIC && active.pendingScan?.isActive == true) return
        // Coalesce content changes: keep only the newest pending scan, never touch the deadline.
        active.pendingScan?.cancel()
        active.pendingScan = scope.launch {
            delay(config.contentDebounceMs)
            runScan(active)
        }
    }

    private fun retryAutomatic(active: Session, reason: RejectReason, elapsed: Long): Boolean {
        if (active.rules.first().source != RuleSource.AUTOMATIC) return false
        when (reason) {
            RejectReason.INCOMPLETE_SCAN, RejectReason.NO_MATCH,
            RejectReason.NOT_CLICKABLE, RejectReason.OUT_OF_REGION -> Unit
            else -> return false
        }
        // Keep two reads for fresh verification and the live click target. Schedule
        // from session start so a slow first tree doesn't add another full delay.
        if (active.scans >= config.maxScansPerSession - 2) {
            finishRejected(active, reason)
        } else {
            val next = when (active.scans) {
                1 -> 180L
                2 -> 600L
                3 -> 1250L
                4 -> 2300L
                else -> 3900L
            }
            active.pendingScan = scope.launch {
                delay((next - elapsed).coerceAtLeast(90L))
                runScan(active)
            }
        }
        return true
    }

    private fun runScan(active: Session) {
        if (session !== active || active.finished || active.attempted) return
        if (clock.nowMs() - active.startedAtMs >= active.maxTimeoutMs) {
            finishRejected(active, RejectReason.EXPIRED)
            return
        }
        if (active.scans >= config.maxScansPerSession) {
            finishRejected(active, RejectReason.BUDGET_EXHAUSTED)
            return
        }
        active.scans += 1
        val outcome = scan(active)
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
            finishRejected(active, RejectReason.STALE_WINDOW)
            return
        }
        val windowBounds = outcome.windowBounds
        if (outcome.failed || windowBounds == null) {
            onScan(ScanReport(active.id, active.scans, 0, RejectReason.SCAN_FAILED, outcome.nodes.size, outcome.complete, elapsed))
            finishRejected(active, RejectReason.SCAN_FAILED)
            return
        }

        if (markersObserved(active, outcome.nodes)) active.markerSeen = true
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
            is Decision.Candidate -> verifyBeforeClick(active, outcome, elapsed, decision)
            is Decision.Skip -> {
                onScan(ScanReport(active.id, active.scans, 0, decision.reason, outcome.nodes.size, outcome.complete, elapsed))
                if (retryAutomatic(active, decision.reason, elapsed)) return
                when (decision.reason) {
                    // Retryable within the remaining window: wait for later content updates.
                    RejectReason.NO_MATCH,
                    RejectReason.NOT_CLICKABLE,
                    RejectReason.OUT_OF_REGION -> {
                        if (active.scans >= config.maxScansPerSession) {
                            finishRejected(active, RejectReason.BUDGET_EXHAUSTED)
                        }
                    }
                    // Real splash pages can create their window before the ad views are
                    // attached. While the marker has never been observed, the page is still
                    // loading: keep waiting for content updates (zero clicks are possible
                    // because the matcher requires the marker before accepting a candidate).
                    // Once the marker was seen, losing it means the page changed: stop.
                    RejectReason.NOT_SPLASH_PAGE -> {
                        if (active.markerSeen) {
                            finishRejected(active, decision.reason)
                        } else if (active.scans >= config.maxScansPerSession) {
                            finishRejected(active, RejectReason.BUDGET_EXHAUSTED)
                        }
                    }
                    else -> finishRejected(active, decision.reason)
                }
            }
        }
    }

    /** Every distinct splash-page marker of the active rules is present exactly once. */
    private fun markersObserved(active: Session, nodes: List<NodeSnapshot>): Boolean {
        val markers = active.rules.mapNotNull { it.marker }.distinct()
        if (markers.isEmpty()) return true
        return markers.all { marker ->
            nodes.count { it.viewId == marker.viewId && it.className == marker.className } == 1
        }
    }

    /**
     * A unique candidate was recognized. Re-read the current window/tree and re-run the whole
     * match before a click may be claimed. All of this is synchronous on the engine thread;
     * any event injected during the read (pause, policy update, disconnect, window change)
     * cancels the session and is observed through the session-token checks below.
     */
    private fun verifyBeforeClick(active: Session, firstOutcome: ScanOutcome, elapsed: Long, first: Decision.Candidate) {
        onScan(ScanReport(active.id, active.scans, 1, null, firstOutcome.nodes.size, firstOutcome.complete, elapsed))
        if (session !== active || active.finished || active.attempted) return

        if (active.scans >= config.maxScansPerSession) {
            // The verification read has no budget left; never click on an unverified candidate.
            finishRejected(active, RejectReason.BUDGET_EXHAUSTED)
            return
        }
        active.scans += 1
        val verified = scan(active)
        if (session !== active || active.finished) return

        val verifyElapsed = clock.nowMs() - active.startedAtMs
        if (verifyElapsed >= active.maxTimeoutMs) {
            onVerification(VerificationReport(active.id, active.scans, false, RejectReason.EXPIRED, verified.nodes.size, verifyElapsed))
            finishRejected(active, RejectReason.EXPIRED)
            return
        }
        if (verified.staleWindow || (verified.windowBounds != null && verified.windowBounds != firstOutcome.windowBounds)) {
            onVerification(VerificationReport(active.id, active.scans, false, RejectReason.STALE_WINDOW, 0, verifyElapsed))
            finishRejected(active, RejectReason.STALE_WINDOW)
            return
        }
        val windowBounds = verified.windowBounds
        if (verified.failed || windowBounds == null) {
            onVerification(VerificationReport(active.id, active.scans, false, RejectReason.SCAN_FAILED, verified.nodes.size, verifyElapsed))
            finishRejected(active, RejectReason.SCAN_FAILED)
            return
        }

        // Re-check service/policy identity at the completion of the fresh read.
        if (!running) {
            finishCancelled(active, RejectReason.SERVICE_PAUSED)
            return
        }
        val currentPolicy = policy
        if (currentPolicy == null || currentPolicy.version != active.policyVersion) {
            finishCancelled(active, RejectReason.POLICY_CHANGED)
            return
        }
        if (session !== active || active.finished || active.attempted) return

        val decision = matcher.decide(
            MatchInput(
                packageName = active.packageName,
                activity = active.activity,
                elapsedMs = verifyElapsed,
                nodes = verified.nodes,
                scanComplete = verified.complete,
                windowBounds = windowBounds
            ),
            active.rules
        )
        when (decision) {
            is Decision.Skip -> {
                onVerification(VerificationReport(active.id, active.scans, false, decision.reason, verified.nodes.size, verifyElapsed))
                if (retryAutomatic(active, decision.reason, verifyElapsed)) return
                when (decision.reason) {
                    // The target moved / changed between recognition and execution. The stale locator
                    // is discarded; only a later content event may re-identify a stable target while
                    // time and scan budget remain.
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
            is Decision.Candidate -> {
                if (active.rules.first().source == RuleSource.AUTOMATIC &&
                    (decision.ruleId != first.ruleId || decision.evidence != first.evidence)) {
                    finishRejected(active, RejectReason.CONFLICT)
                    return
                }
                onVerification(VerificationReport(active.id, active.scans, true, null, verified.nodes.size, verifyElapsed))
                claimAndClick(active, currentPolicy, verified.nodes, verified.complete, windowBounds)
            }
        }
    }

    private fun claimAndClick(
        active: Session,
        currentPolicy: RecognitionPolicy,
        nodes: List<NodeSnapshot>,
        complete: Boolean,
        windowBounds: RectI
    ) {
        if (session !== active || active.finished || active.attempted) return
        if (!running) {
            finishCancelled(active, RejectReason.SERVICE_PAUSED)
            return
        }
        if (currentPolicy.version != active.policyVersion || policy?.version != active.policyVersion) {
            finishCancelled(active, RejectReason.POLICY_CHANGED)
            return
        }

        // Final pure re-check against the claim instant: deadline, rule validity, uniqueness,
        // clickability, bounds and region using the freshly read snapshots only.
        val claimElapsed = clock.nowMs() - active.startedAtMs
        val claimDecision = matcher.decide(
            MatchInput(
                packageName = active.packageName,
                activity = active.activity,
                elapsedMs = claimElapsed,
                nodes = nodes,
                scanComplete = complete,
                windowBounds = windowBounds
            ),
            active.rules
        )
        if (claimDecision !is Decision.Candidate) {
            finishRejected(active, (claimDecision as Decision.Skip).reason)
            return
        }
        if (claimElapsed >= active.maxTimeoutMs) {
            finishRejected(active, RejectReason.EXPIRED)
            return
        }

        // The Android clicker performs one last bounded walk to obtain a live node.
        if (active.scans >= config.maxScansPerSession) {
            finishRejected(active, RejectReason.BUDGET_EXHAUSTED)
            return
        }
        active.scans++
        val rule = active.rules.singleOrNull { it.id == claimDecision.ruleId }
            ?: return finishRejected(active, RejectReason.CONFLICT)
        // Claim the single attempt before any system call. No suspension from here until
        // performAction returns, so pause/policy/window changes cannot interleave.
        active.attempted = true
        val request = ClickRequest(
            sessionId = active.id,
            policyVersion = active.policyVersion,
            packageName = active.packageName,
            activity = active.activity,
            windowId = active.windowId,
            ruleId = claimDecision.ruleId,
            expiresAtMs = active.startedAtMs + rule.timeoutMs,
            viewId = claimDecision.locator.viewId,
            className = claimDecision.locator.className,
            bounds = claimDecision.locator.bounds,
            windowBounds = windowBounds,
            expectedIdentity = active.expectedIdentity,
            marker = rule.marker ?: claimDecision.evidence,
            automatic = rule.source == RuleSource.AUTOMATIC,
            byLabel = rule.byLabel
        )
        val result = try {
            clicker.click(request)
        } catch (_: Exception) {
            ClickResult.Failed
        }
        if (session !== active || active.finished) return
        val confirmedContent = currentPolicy.confirmedContentActivities[active.packageName]
        val scansAtClick = active.scans
        val sessionId = active.id
        val policyVersion = active.policyVersion
        val pkg = active.packageName
        val activity = active.activity
        // The session ends now: a second request for the same launch is impossible.
        endSession(active)

        when (result) {
            ClickResult.Accepted -> {
                onOutcome(SessionOutcome.ActionSubmitted(sessionId, policyVersion, pkg, activity, scansAtClick, claimDecision.ruleId))
                if (confirmedContent == null) {
                    onOutcome(
                        SessionOutcome.Unconfirmed(
                            sessionId, policyVersion, pkg, activity, scansAtClick,
                            claimDecision.ruleId, RejectReason.NO_POST_CONDITION
                        )
                    )
                } else {
                    startConfirmation(
                        sessionId, policyVersion, pkg, activity, active.windowId,
                        claimDecision.ruleId, confirmedContent, scansAtClick
                    )
                }
            }
            ClickResult.Refused -> onOutcome(
                SessionOutcome.Unconfirmed(sessionId, policyVersion, pkg, activity, scansAtClick, claimDecision.ruleId, RejectReason.CLICK_REFUSED)
            )
            ClickResult.Failed -> onOutcome(
                SessionOutcome.Unconfirmed(sessionId, policyVersion, pkg, activity, scansAtClick, claimDecision.ruleId, RejectReason.CLICK_FAILED)
            )
            is ClickResult.NotActionable -> onOutcome(
                SessionOutcome.Rejected(sessionId, policyVersion, pkg, activity, scansAtClick, result.reason)
            )
        }
    }

    private fun startConfirmation(
        sessionId: Long,
        policyVersion: Long,
        packageName: String,
        activity: String,
        splashWindowId: Long,
        ruleId: String,
        confirmedContentActivity: String,
        scans: Int
    ) {
        val pending = Confirmation(
            sessionId = sessionId,
            policyVersion = policyVersion,
            packageName = packageName,
            activity = activity,
            splashWindowId = splashWindowId,
            ruleId = ruleId,
            confirmedContentActivity = confirmedContentActivity,
            scans = scans,
            startedAtMs = clock.nowMs()
        )
        confirmation = pending
        pending.timeoutJob = scope.launch {
            delay(config.confirmationWindowMs)
            if (confirmation === pending && !pending.finished) {
                finishConfirmation(pending, confirmed = false, reason = RejectReason.CONFIRMATION_TIMEOUT)
            }
        }
    }

    private fun handleConfirmationWindow(
        pending: Confirmation,
        packageName: String,
        resolvedActivity: String,
        windowId: Long,
        eventAgeMs: Long
    ) {
        if (pending.finished) return
        val elapsed = clock.nowMs() - pending.startedAtMs
        if (elapsed >= config.confirmationWindowMs) {
            finishConfirmation(pending, false, RejectReason.CONFIRMATION_TIMEOUT)
            return
        }
        if (packageName == pending.packageName &&
            resolvedActivity == pending.confirmedContentActivity &&
            // A backlogged window event can predate the accepted click.
            eventAgeMs <= elapsed &&
            windowId != pending.splashWindowId
        ) {
            finishConfirmation(pending, confirmed = true, reason = null)
            return
        }
        // A duplicate window-state event for the very splash window that was clicked keeps observing.
        if (packageName == pending.packageName &&
            resolvedActivity == pending.activity &&
            windowId == pending.splashWindowId
        ) {
            return
        }
        // Another ad page, an external app, a same-window page switch or any other window transition
        // is not positive evidence. Observation ends as unconfirmed and never clicks again.
        finishConfirmation(pending, confirmed = false, reason = RejectReason.STALE_WINDOW)
    }

    private fun finishConfirmation(pending: Confirmation, confirmed: Boolean, reason: RejectReason?) {
        if (pending.finished) return
        pending.finished = true
        pending.timeoutJob?.cancel()
        if (confirmation === pending) confirmation = null
        if (confirmed) {
            onOutcome(
                SessionOutcome.Confirmed(
                    pending.sessionId, pending.policyVersion, pending.packageName,
                    pending.activity, pending.scans, pending.ruleId
                )
            )
        } else {
            onOutcome(
                SessionOutcome.Unconfirmed(
                    pending.sessionId, pending.policyVersion, pending.packageName,
                    pending.activity, pending.scans, pending.ruleId,
                    reason ?: RejectReason.CONFIRMATION_TIMEOUT
                )
            )
        }
    }

    private fun scan(active: Session): ScanOutcome = try {
        if (active.rules.all { it.source == RuleSource.AUTOMATIC }) {
            scanner.scanAutomatic(active.packageName, active.windowId, active.expectedIdentity,
                active.startedAtMs + active.maxTimeoutMs)
        } else scanner.scan(active.packageName, active.windowId, active.expectedIdentity)
    } catch (_: Exception) {
        ScanOutcome(nodes = emptyList(), complete = false, failed = true)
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
        val cooldown = clock.nowMs() + config.cooldownMs
        cooldownUntil[active.packageName] = if (active.rules.first().source == RuleSource.AUTOMATIC) {
            // An empty search already consumed the launch window. Do not add
            // another three seconds of inactivity after every negative result.
            val deadline = active.startedAtMs + active.maxTimeoutMs
            if (active.attempted) maxOf(cooldown, deadline) else deadline
        } else cooldown
    }

    private fun cancelJobsOnly(active: Session) {
        active.finished = true
        active.pendingScan?.cancel()
        active.deadlineJob?.cancel()
    }
}
