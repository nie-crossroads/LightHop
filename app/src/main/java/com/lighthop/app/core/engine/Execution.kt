package com.lighthop.app.core.engine

import com.lighthop.app.core.matcher.PageMarker
import com.lighthop.app.core.matcher.RejectReason
import com.lighthop.app.core.model.AppIdentity
import com.lighthop.app.core.model.RectI

/**
 * Request to re-locate and click the single verified target of one session.
 * It only carries recognition-scope data (package/page/window identifiers, rule id and the
 * four allowed node fields). It is never persisted or logged.
 */
data class ClickRequest(
    val sessionId: Long,
    val policyVersion: Long,
    val packageName: String,
    val activity: String,
    val windowId: Long,
    val ruleId: String,
    val expiresAtMs: Long,
    val viewId: String,
    val className: String,
    val bounds: RectI,
    val windowBounds: RectI,
    /** Installed identity captured when the policy was verified; re-checked at the click point. */
    val expectedIdentity: AppIdentity? = null,
    val marker: PageMarker? = null,
    val automatic: Boolean = false,
    val byLabel: Boolean = false
)

/** Result of the one synchronous guarded click attempt. */
sealed interface ClickResult {
    /** `performAction(ACTION_CLICK)` returned true: request accepted, never proof of a skip. */
    data object Accepted : ClickResult

    /** `performAction(ACTION_CLICK)` returned false. */
    data object Refused : ClickResult

    /**
     * Re-verification at the click point failed (page/window changed, node vanished, ambiguous
     * or not actionable). No system action was invoked.
     */
    data class NotActionable(val reason: RejectReason) : ClickResult

    /** Unexpected exception while re-reading the window or invoking the action. */
    data object Failed : ClickResult
}

/**
 * Port for the one guarded node action of the debug build. Implementations must be synchronous
 * on the engine thread, may call `performAction(ACTION_CLICK)` at most once, never retry, never
 * use coordinates/gestures, and may read only the four allowed node fields.
 */
fun interface NodeClicker {
    fun click(request: ClickRequest): ClickResult
}
