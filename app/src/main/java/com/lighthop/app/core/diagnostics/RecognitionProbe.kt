package com.lighthop.app.core.diagnostics

import com.lighthop.app.core.engine.ScanReport
import com.lighthop.app.core.engine.SessionOutcome
import com.lighthop.app.core.matcher.RejectReason
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class ProbeOutcomeKind { CANDIDATE, REJECTED, CANCELLED }

/**
 * In-memory debug observation for the recognition pipeline.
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
    val candidateDecisions: Int = 0,
    val lastNodeCount: Int = 0,
    val lastScanComplete: Boolean? = null,
    val lastWindowBoundsValid: Boolean? = null,
    val lastScanReason: RejectReason? = null,
    val lastOutcomeKind: ProbeOutcomeKind? = null,
    val lastOutcomeReason: RejectReason? = null,
    val rejectedOutcomes: Map<RejectReason, Int> = emptyMap(),
    val cancelledOutcomes: Map<RejectReason, Int> = emptyMap(),
    val lastPolicyVersion: Long? = null
)

object RecognitionProbe {
    private val _state = MutableStateFlow(ProbeState())
    val state: StateFlow<ProbeState> = _state.asStateFlow()

    fun onServiceConnected(policyVersion: Long) {
        _state.update {
            it.copy(
                serviceConnections = it.serviceConnections + 1,
                lastPolicyVersion = policyVersion
            )
        }
    }

    fun onServiceDisconnected() {
        _state.update { it.copy(serviceDisconnects = it.serviceDisconnects + 1) }
    }

    fun onTargetEvent() {
        _state.update { it.copy(targetPackageEvents = it.targetPackageEvents + 1) }
    }

    fun onTargetWindowState(pageIdentity: Boolean, windowIdentity: Boolean) {
        _state.update {
            it.copy(
                windowStateEvents = it.windowStateEvents + 1,
                pageIdentityObserved = it.pageIdentityObserved || pageIdentity,
                windowIdentityObserved = it.windowIdentityObserved || windowIdentity
            )
        }
    }

    fun onTargetContentChange() {
        _state.update { it.copy(contentChangeEvents = it.contentChangeEvents + 1) }
    }

    fun onMissingWindowIdentity() {
        _state.update { it.copy(missingWindowIdentityEvents = it.missingWindowIdentityEvents + 1) }
    }

    fun onSessionStarted(policyVersion: Long) {
        _state.update {
            it.copy(sessionsStarted = it.sessionsStarted + 1, lastPolicyVersion = policyVersion)
        }
    }

    fun onScanReport(report: ScanReport) {
        _state.update {
            it.copy(
                scans = it.scans + 1,
                candidateDecisions = it.candidateDecisions + if (report.candidateCount > 0) 1 else 0,
                lastNodeCount = report.nodeCount,
                lastScanComplete = report.scanComplete,
                lastWindowBoundsValid = report.reason != RejectReason.SCAN_FAILED && report.reason != RejectReason.STALE_WINDOW,
                lastScanReason = report.reason
            )
        }
    }

    fun onOutcome(outcome: SessionOutcome) {
        _state.update { current ->
            when (outcome) {
                is SessionOutcome.CandidateFound -> current.copy(
                    lastOutcomeKind = ProbeOutcomeKind.CANDIDATE,
                    lastOutcomeReason = null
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

    fun resetForTests() {
        _state.value = ProbeState()
    }

    private fun Map<RejectReason, Int>.increment(key: RejectReason): Map<RejectReason, Int> =
        this + (key to ((this[key] ?: 0) + 1))
}
