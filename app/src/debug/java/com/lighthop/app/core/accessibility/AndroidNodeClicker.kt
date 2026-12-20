package com.lighthop.app.core.accessibility

import android.app.KeyguardManager
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import com.lighthop.app.config.DebugTargets
import com.lighthop.app.core.engine.ClickRequest
import com.lighthop.app.core.engine.ClickResult
import com.lighthop.app.core.engine.NodeClicker
import com.lighthop.app.core.matcher.RejectReason
import com.lighthop.app.core.model.RectI
import com.lighthop.app.core.scan.NodeProjector

/**
 * Debug-only guarded node click. Lives in the debug source set so release builds contain no
 * `performAction` call site and no click path at all.
 *
 * Contract:
 * - synchronous on the engine (main) thread; invoked only after the engine claimed the single
 *   attempt of a session;
 * - re-reads the active window and re-verifies package identity, keyguard, window id, window
 *   bounds and the exact four-field match of the target node;
 * - invokes `performAction(ACTION_CLICK)` at most once and never retries;
 * - never reads text, contentDescription, hint or any other node attribute; never uses
 *   coordinates, gestures or parent containers.
 */
internal class AndroidNodeClicker(private val service: LightHopAccessibilityService) : NodeClicker {

    override fun click(request: ClickRequest): ClickResult {
        // The ambiguity fixture is recognition-only, even if a button disappears.
        if (request.activity != "${DebugTargets.TEST_PACKAGE}.SplashActivity" ||
            request.viewId != "${DebugTargets.TEST_PACKAGE}:id/skip_btn" ||
            request.className != "android.widget.Button"
        ) return ClickResult.NotActionable(RejectReason.NOT_SPLASH_PAGE)
        if (!DebugTargets.isVerifiedTarget(service, request.packageName)) {
            return ClickResult.NotActionable(RejectReason.PACKAGE_NOT_ALLOWED)
        }
        if (service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false) {
            return ClickResult.NotActionable(RejectReason.STALE_WINDOW)
        }
        return try {
            val root = service.rootInActiveWindow
                ?: return ClickResult.NotActionable(RejectReason.STALE_WINDOW)
            if (root.packageName?.toString() != request.packageName ||
                root.windowId.toLong() != request.windowId
            ) {
                return ClickResult.NotActionable(RejectReason.STALE_WINDOW)
            }
            val windowBounds = nodeBounds(root)
            if (!windowBounds.isValid || windowBounds != request.windowBounds) {
                // Rotation, resize or window replacement between verification and action.
                return ClickResult.NotActionable(RejectReason.STALE_WINDOW)
            }
            val target = when (val located = locate(root, request, windowBounds)) {
                is LocateResult.Found -> located.node
                is LocateResult.Failed -> return ClickResult.NotActionable(located.reason)
            }
            // The walk may span multiple binder calls. Recheck the live window,
            // lock state, session and selected rule deadline at the action boundary.
            val latest = service.rootInActiveWindow
            if (latest == null || latest.windowId.toLong() != request.windowId ||
                latest.packageName?.toString() != request.packageName ||
                nodeBounds(latest) != windowBounds ||
                service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false
            ) return ClickResult.NotActionable(RejectReason.STALE_WINDOW)
            if (!service.ownsSession(request.sessionId, request.policyVersion)) {
                return ClickResult.NotActionable(RejectReason.POLICY_CHANGED)
            }
            if (SystemClock.elapsedRealtime() >= request.expiresAtMs) {
                return ClickResult.NotActionable(RejectReason.EXPIRED)
            }
            val accepted = try {
                target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            } catch (_: Exception) {
                return ClickResult.Failed
            }
            if (accepted) ClickResult.Accepted else ClickResult.Refused
        } catch (_: Exception) {
            ClickResult.Failed
        }
    }

    private sealed interface LocateResult {
        data class Found(val node: AccessibilityNodeInfo) : LocateResult
        data class Failed(val reason: RejectReason) : LocateResult
    }

    /**
     * Bounded structural walk for a unique node whose four allowed fields equal the verified
     * locator. Truncation or duplicate matches abort the click instead of guessing.
     */
    private fun locate(root: AccessibilityNodeInfo, request: ClickRequest, windowBounds: RectI): LocateResult {
        var match: AccessibilityNodeInfo? = null
        var splashMarkers = 0
        val markerId = "${DebugTargets.TEST_PACKAGE}:id/splash_ticker"
        var complete = true
        var visited = 0
        var remainingLookups = NodeProjector.DEFAULT_MAX_NODES - 1
        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        stack.addLast(root to 0)
        while (stack.isNotEmpty()) {
            if (visited >= NodeProjector.DEFAULT_MAX_NODES) {
                complete = false
                break
            }
            val (node, depth) = stack.removeLast()
            visited += 1
            val id = node.viewIdResourceName
            if (id == markerId && node.className?.toString() == "android.widget.TextView") {
                splashMarkers++
            }
            if (id == request.viewId) {
                // Never use location or clickability to disambiguate duplicated IDs.
                if (match != null) return LocateResult.Failed(RejectReason.AMBIGUOUS)
                match = node
            }
            val children = node.childCount
            if (children > 0) {
                if (depth >= NodeProjector.DEFAULT_MAX_DEPTH) {
                    complete = false
                } else {
                    val allowed = minOf(children, remainingLookups)
                    if (allowed < children) complete = false
                    remainingLookups -= allowed
                    for (index in allowed - 1 downTo 0) {
                        val child = node.getChild(index)
                        if (child == null) {
                            complete = false
                            continue
                        }
                        stack.addLast(child to depth + 1)
                    }
                }
            }
        }
        if (!complete) return LocateResult.Failed(RejectReason.INCOMPLETE_SCAN)
        if (splashMarkers != 1) return LocateResult.Failed(RejectReason.NOT_SPLASH_PAGE)
        val found = match ?: return LocateResult.Failed(RejectReason.STALE_WINDOW)
        if (found.className?.toString() != request.className || !found.isClickable ||
            nodeBounds(found) != request.bounds
        ) return LocateResult.Failed(RejectReason.STALE_WINDOW)
        if (!request.bounds.isValid || !windowBounds.contains(request.bounds)) {
            return LocateResult.Failed(RejectReason.INVALID_BOUNDS)
        }
        return LocateResult.Found(found)
    }

    private fun nodeBounds(node: AccessibilityNodeInfo): RectI {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        return RectI(rect.left, rect.top, rect.right, rect.bottom)
    }
}
