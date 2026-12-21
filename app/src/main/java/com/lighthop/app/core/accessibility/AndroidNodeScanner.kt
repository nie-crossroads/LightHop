package com.lighthop.app.core.accessibility

import android.app.KeyguardManager
import android.graphics.Rect
import android.os.SystemClock
import android.os.Build
import com.lighthop.app.core.rules.AutomaticSkip
import com.lighthop.app.core.model.NodeSnapshot
import android.view.accessibility.AccessibilityNodeInfo
import com.lighthop.app.core.model.AppIdentity
import com.lighthop.app.core.model.RectI
import com.lighthop.app.core.scan.NodeProjector
import com.lighthop.app.core.scan.NodeScanner
import com.lighthop.app.core.scan.NodeView
import com.lighthop.app.core.scan.ScanOutcome
import com.lighthop.app.data.AndroidAppInfoProvider

@androidx.annotation.RequiresApi(33)
private const val PREFETCH = AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_DEPTH_FIRST or
    AccessibilityNodeInfo.FLAG_PREFETCH_UNINTERRUPTIBLE

internal fun LightHopAccessibilityService.readRoot(automatic: Boolean): AccessibilityNodeInfo? =
    if (automatic && Build.VERSION.SDK_INT >= 33) getRootInActiveWindow(PREFETCH) else rootInActiveWindow

internal class AndroidNodeView(val info: AccessibilityNodeInfo, private val automatic: Boolean = false) : NodeView {
    private fun sameWindow(pkg: String, id: Long) =
        info.windowId.toLong() == id && info.packageName?.toString() == pkg

    private fun part(expires: Long) =
        if (SystemClock.elapsedRealtime() >= expires) AutomaticSkip.Part.OTHER else
            AutomaticSkip.classify(info.text)

    fun matchesSkip(pkg: String, windowId: Long, expires: Long, snapshot: NodeSnapshot, window: RectI,
                    direct: List<NodeView>): Boolean {
        if (!AutomaticSkip.eligibleButton(snapshot, window) || !sameWindow(pkg, windowId)) return false
        if (!AutomaticSkip.isLayout(snapshot.className)) return part(expires) == AutomaticSkip.Part.SKIP
        if (direct.isEmpty() || direct.size != childCount) return false
        val children = direct.map { it as AndroidNodeView }
        if (children.any { it.childCount != 0 || !it.sameWindow(pkg, windowId) }) return false
        return AutomaticSkip.composite(snapshot, window, children.map {
            NodeSnapshot(null, it.bounds, it.viewClassName, it.clickable)
        }) { children[it].part(expires) }
    }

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

    override fun child(index: Int): NodeView? {
        val child = if (automatic && Build.VERSION.SDK_INT >= 33) info.getChild(index, PREFETCH)
            else info.getChild(index)
        return child?.let { AndroidNodeView(it, automatic) }
    }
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

    private val automaticProjector = NodeProjector(NodeProjector.AUTOMATIC_MAX_NODES, NodeProjector.AUTOMATIC_MAX_DEPTH)

    override fun scan(packageName: String, windowId: Long, expectedIdentity: AppIdentity?): ScanOutcome =
        scanAutomatic(packageName, windowId, expectedIdentity, 0)

    override fun scanAutomatic(packageName: String, windowId: Long, expectedIdentity: AppIdentity?, expires: Long): ScanOutcome {
        if (windowId < 0 ||
            service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false
        ) {
            return ScanOutcome(emptyList(), complete = false, staleWindow = true)
        }
        if (expectedIdentity == null || !appInfo.matches(packageName, expectedIdentity)) {
            return ScanOutcome(emptyList(), complete = false, staleWindow = true)
        }
        val started = SystemClock.elapsedRealtime()
        val root = service.readRoot(expires > 0)
            ?: return ScanOutcome(emptyList(), complete = false, failed = true)
        val rootPackage = root.packageName?.toString()
        if (rootPackage != packageName) {
            return ScanOutcome(emptyList(), complete = false, staleWindow = true)
        }
        val rootWindowId = root.windowId
        if (rootWindowId.toLong() != windowId) {
            return ScanOutcome(emptyList(), complete = false, staleWindow = true)
        }
        val rootView = AndroidNodeView(root, expires > 0)
        val windowBounds = rootView.bounds
        if (!windowBounds.isValid) {
            return ScanOutcome(emptyList(), complete = false, failed = true)
        }
        val projected = if (expires <= 0) projector.project(rootView) else
            automaticProjector.project(rootView, stopOnGap = true, expired = { SystemClock.elapsedRealtime() >= expires }) { view, snapshot, children ->
                (view as AndroidNodeView).matchesSkip(packageName, windowId, expires, snapshot, windowBounds, children)
            }
        if (expires > 0) com.lighthop.app.core.diagnostics.RecognitionProbe.onWalk(
            projected.nodes, windowBounds, SystemClock.elapsedRealtime() - started, projected.complete)
        return ScanOutcome(
            nodes = projected.nodes,
            complete = projected.complete,
            windowBounds = windowBounds
        )
    }
}
