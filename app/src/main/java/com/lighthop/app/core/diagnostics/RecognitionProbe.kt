package com.lighthop.app.core.diagnostics

import com.lighthop.app.BuildConfig
import com.lighthop.app.core.model.NodeSnapshot
import com.lighthop.app.core.model.RectI
import com.lighthop.app.core.rules.AutomaticSkip

import com.lighthop.app.core.engine.ScanReport
import com.lighthop.app.core.engine.SessionOutcome
import com.lighthop.app.core.engine.VerificationReport
import com.lighthop.app.core.matcher.RejectReason
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class ProbeOutcomeKind { ACTION_SUBMITTED, CONFIRMED, UNCONFIRMED, REJECTED, CANCELLED }

/**
 * In-memory debug observation for the recognition + guarded execution pipeline.
 * It stores only counters, booleans and fixed reason enums — never package names, activity
 * names, node fields, event payloads or any text. Nothing here is persisted.
 */
data class ProbeState(
    val serviceConnections: Int = 0,
    val serviceDisconnects: Int = 0,
    val targetPackageEvents: Int = 0,
    val windowStateEvents: Int = 0,
    val contentChangeEvents: Int = 0,
    val pageIdentityObserved: Boolean = false,
    val windowIdentityObserved: Boolean = false,
    val missingWindowIdentityEvents: Int = 0,
    val sessionsStarted: Int = 0,
    val scans: Int = 0,
    val smallButtons: Int = 0,
    val smallContainers: Int = 0,
    val smallLeaves: Int = 0,
    val smallViews: Int = 0,
    val labelHits: Int = 0,
    val compositeHits: Int = 0,
    val firstScanMs: Long? = null,
    val maxWalkMs: Long = 0,
    val incomplete: Int = 0,
    val candidateDecisions: Int = 0,
    val lastNodeCount: Int = 0,
    val lastScanComplete: Boolean? = null,
    val lastWindowBoundsValid: Boolean? = null,
    val lastScanReason: RejectReason? = null,
    val lastScanElapsedMs: Long? = null,
    val verifications: Int = 0,
    val verificationCandidates: Int = 0,
    val lastVerificationReason: RejectReason? = null,
    /** Time from the splash window being observed to the end of the latest verification read. */
    val lastVerificationElapsedMs: Long? = null,
    val actionsSubmitted: Int = 0,
    val actionsConfirmed: Int = 0,
    val actionsUnconfirmed: Int = 0,
    val lastUnconfirmedReason: RejectReason? = null,
    val lastOutcomeKind: ProbeOutcomeKind? = null,
    val lastOutcomeReason: RejectReason? = null,
    val rejectedOutcomes: Map<RejectReason, Int> = emptyMap(),
    val cancelledOutcomes: Map<RejectReason, Int> = emptyMap(),
    val unconfirmedReasons: Map<RejectReason, Int> = emptyMap(),
    val lastPolicyVersion: Long? = null
)

object RecognitionProbe {
    @Volatile private var testing = false

    private inline fun observe(change: (ProbeState) -> ProbeState) {
        if (BuildConfig.DEBUG && testing) _state.update(change)
    }
    private val _state = MutableStateFlow(ProbeState())
    val state: StateFlow<ProbeState> = _state.asStateFlow()

    fun onServiceConnected(policyVersion: Long) {
        observe {
            it.copy(
                serviceConnections = it.serviceConnections + 1,
                lastPolicyVersion = policyVersion
            )
        }
    }

    fun onPolicyApplied(policyVersion: Long) {
        observe { it.copy(lastPolicyVersion = policyVersion) }
    }

    fun onServiceDisconnected() {
        observe { it.copy(serviceDisconnects = it.serviceDisconnects + 1) }
    }

    fun onTargetEvent() {
        observe { it.copy(targetPackageEvents = it.targetPackageEvents + 1) }
    }

    fun onTargetWindowState(pageIdentity: Boolean, windowIdentity: Boolean) {
        observe {
            it.copy(
                windowStateEvents = it.windowStateEvents + 1,
                pageIdentityObserved = it.pageIdentityObserved || pageIdentity,
                windowIdentityObserved = it.windowIdentityObserved || windowIdentity
            )
        }
    }

    fun onTargetContentChange() {
        observe { it.copy(contentChangeEvents = it.contentChangeEvents + 1) }
    }

    fun onMissingWindowIdentity() {
        observe { it.copy(missingWindowIdentityEvents = it.missingWindowIdentityEvents + 1) }
    }

    fun onSessionStarted(policyVersion: Long) {
        observe {
            it.copy(sessionsStarted = it.sessionsStarted + 1, lastPolicyVersion = policyVersion)
        }
    }

    fun onWalk(nodes: List<NodeSnapshot>, bounds: RectI,
               duration: Long, complete: Boolean) {
        observe { p ->
            val small = nodes.filter { it.bounds.isValid && bounds.contains(it.bounds) &&
                it.bounds.width <= bounds.width / 3 && it.bounds.height <= bounds.height / 8 }
            p.copy(
                smallButtons = maxOf(p.smallButtons, small.count { AutomaticSkip.eligibleButton(it, bounds) }),
                smallContainers = maxOf(p.smallContainers, small.count { it.clickable && it.className?.endsWith("Layout") == true }),
                smallLeaves = maxOf(p.smallLeaves, small.count { !it.clickable && it.className == "android.widget.TextView" }),
                smallViews = maxOf(p.smallViews, small.count { it.clickable && it.className == "android.view.View" }),
                compositeHits = maxOf(p.compositeHits, nodes.count { it.skipLabel && AutomaticSkip.isLayout(it.className) }),
                labelHits = maxOf(p.labelHits, nodes.count { it.skipLabel }),
                maxWalkMs = maxOf(p.maxWalkMs, duration),
                incomplete = p.incomplete + if (complete) 0 else 1
            )
        }
    }

    fun onScanReport(report: ScanReport) {
        observe {
            it.copy(
                scans = it.scans + 1,
                firstScanMs = it.firstScanMs ?: report.elapsedMs,
                candidateDecisions = it.candidateDecisions + if (report.candidateCount > 0) 1 else 0,
                lastNodeCount = report.nodeCount,
                lastScanComplete = report.scanComplete,
                lastWindowBoundsValid = report.reason != RejectReason.SCAN_FAILED && report.reason != RejectReason.STALE_WINDOW,
                lastScanReason = report.reason,
                lastScanElapsedMs = report.elapsedMs
            )
        }
    }

    fun onVerification(report: VerificationReport) {
        observe {
            it.copy(
                verifications = it.verifications + 1,
                verificationCandidates = it.verificationCandidates + if (report.candidate) 1 else 0,
                lastNodeCount = report.nodeCount,
                lastVerificationReason = report.reason,
                lastVerificationElapsedMs = report.elapsedMs
            )
        }
    }

    fun onOutcome(outcome: SessionOutcome) {
        observe { current ->
            when (outcome) {
                is SessionOutcome.ActionSubmitted -> current.copy(
                    lastOutcomeKind = ProbeOutcomeKind.ACTION_SUBMITTED,
                    lastOutcomeReason = null,
                    actionsSubmitted = current.actionsSubmitted + 1
                )
                is SessionOutcome.Confirmed -> current.copy(
                    lastOutcomeKind = ProbeOutcomeKind.CONFIRMED,
                    lastOutcomeReason = null,
                    actionsConfirmed = current.actionsConfirmed + 1
                )
                is SessionOutcome.Unconfirmed -> current.copy(
                    lastOutcomeKind = ProbeOutcomeKind.UNCONFIRMED,
                    lastOutcomeReason = outcome.reason,
                    actionsUnconfirmed = current.actionsUnconfirmed + 1,
                    lastUnconfirmedReason = outcome.reason,
                    unconfirmedReasons = current.unconfirmedReasons.increment(outcome.reason)
                )
                is SessionOutcome.Rejected -> current.copy(
                    lastOutcomeKind = ProbeOutcomeKind.REJECTED,
                    lastOutcomeReason = outcome.reason,
                    rejectedOutcomes = current.rejectedOutcomes.increment(outcome.reason)
                )
                is SessionOutcome.Cancelled -> current.copy(
                    lastOutcomeKind = ProbeOutcomeKind.CANCELLED,
                    lastOutcomeReason = outcome.reason,
                    cancelledOutcomes = current.cancelledOutcomes.increment(outcome.reason)
                )
            }
        }
    }

    fun startForTests() {
        testing = BuildConfig.DEBUG
        _state.value = ProbeState()
    }

    private fun Map<RejectReason, Int>.increment(key: RejectReason): Map<RejectReason, Int> =
        this + (key to ((this[key] ?: 0) + 1))
}
