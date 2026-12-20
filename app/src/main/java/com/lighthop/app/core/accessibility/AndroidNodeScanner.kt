package com.lighthop.app.core.accessibility

import android.app.KeyguardManager
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.lighthop.app.core.model.AppIdentity
import com.lighthop.app.core.model.RectI
import com.lighthop.app.core.scan.NodeProjector
import com.lighthop.app.core.scan.NodeScanner
import com.lighthop.app.core.scan.NodeView
import com.lighthop.app.core.scan.ScanOutcome
import com.lighthop.app.data.AndroidAppInfoProvider

/**
 * Adapts one AccessibilityNodeInfo to the four allowed fields only:
 * viewIdResourceName, boundsInScreen, className, isClickable (+ structural navigation).
 *
 * Never add text, contentDescription, hint, input value, state description or other attributes.
 */
internal class AndroidNodeView(private val info: AccessibilityNodeInfo) : NodeView {
    override val viewIdResource: String?
        get() = info.viewIdResourceName

    override val bounds: RectI
        get() {
            val rect = Rect()
            info.getBoundsInScreen(rect)
            return RectI(rect.left, rect.top, rect.right, rect.bottom)
        }

    override val viewClassName: String?
        get() = info.className?.toString()

    override val clickable: Boolean
        get() = info.isClickable

    override val childCount: Int
        get() = info.childCount

    override fun child(index: Int): NodeView? = info.getChild(index)?.let(::AndroidNodeView)
}

/**
 * Reads the active window at scan time. Returns a failed/stale outcome instead of guessing when
 * the active window is missing or belongs to another package/window. Policy membership and
 * installed-identity verification happen before a session can start and again at the click point.
 */
internal class AndroidNodeScanner(
    private val service: LightHopAccessibilityService,
    private val projector: NodeProjector = NodeProjector(),
    private val appInfo: AndroidAppInfoProvider = AndroidAppInfoProvider(service)
) : NodeScanner {

    override fun scan(packageName: String, windowId: Long, expectedIdentity: AppIdentity?): ScanOutcome {
        if (windowId < 0 ||
            service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false
        ) {
            return ScanOutcome(emptyList(), complete = false, staleWindow = true)
        }
        if (expectedIdentity == null || !appInfo.matches(packageName, expectedIdentity)) {
            return ScanOutcome(emptyList(), complete = false, staleWindow = true)
        }
        val root = service.rootInActiveWindow
            ?: return ScanOutcome(emptyList(), complete = false, failed = true)
        val rootPackage = root.packageName?.toString()
        if (rootPackage != packageName) {
            return ScanOutcome(emptyList(), complete = false, staleWindow = true)
        }
        val rootWindowId = root.windowId
        if (rootWindowId.toLong() != windowId) {
            return ScanOutcome(emptyList(), complete = false, staleWindow = true)
        }
        val rootView = AndroidNodeView(root)
        val windowBounds = rootView.bounds
        if (!windowBounds.isValid) {
            return ScanOutcome(emptyList(), complete = false, failed = true)
        }
        val projected = projector.project(rootView)
        return ScanOutcome(
            nodes = projected.nodes,
            complete = projected.complete,
            windowBounds = windowBounds
        )
    }
}
