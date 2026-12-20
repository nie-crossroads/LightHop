package com.lighthop.app.core.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import com.lighthop.app.config.DebugTargets
import com.lighthop.app.core.diagnostics.RecognitionProbe
import com.lighthop.app.core.engine.MonotonicClock
import com.lighthop.app.core.engine.RecognitionEngine

/**
 * P2 service. Only the debug build registers it and supplies a guarded clicker.
 */
class LightHopAccessibilityService : AccessibilityService() {

    private var engine: RecognitionEngine? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        engine?.onServiceDisconnected()
        engine = null
        val policy = DebugTargets.buildPolicy()
        if (policy.allowedPackages.isEmpty()) {
            disableSelf()
            return
        }

        // System-level package filter for lower overhead. The callback still re-validates.
        val info = serviceInfo
        if (info != null) {
            info.packageNames = policy.allowedPackages.toTypedArray()
            serviceInfo = info
        }

        val scanner = AndroidNodeScanner(this)
        val created = RecognitionEngine(
            scope = kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate
            ),
            clock = MonotonicClock { SystemClock.elapsedRealtime() },
            scanner = scanner,
            // Debug builds provide the guarded single-click port; release returns an
            // unavailable stub and never registers this service.
            clicker = DebugTargets.createClicker(this),
            onSessionStarted = { _, version -> RecognitionProbe.onSessionStarted(version) },
            onScan = { report -> RecognitionProbe.onScanReport(report) },
            onVerification = { report -> RecognitionProbe.onVerification(report) },
            onOutcome = { outcome -> RecognitionProbe.onOutcome(outcome) }
        )
        created.updatePolicy(policy)
        created.setRunning(true)
        engine = created
        ServiceHandle.active = this
        ServiceStatusStore.markConnected()
        RecognitionProbe.onServiceConnected(policy.version)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val activeEngine = engine ?: return
        if (event == null) return activeEngine.onWindowIdentityLost()
        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) {
            return
        }
        val packageName = event.packageName?.toString()
        if (packageName == null || !DebugTargets.isTargetPackage(packageName)) {
            activeEngine.onWindowIdentityLost()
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
                // A new window-state event on a splash page may open a new session.
                activeEngine.onWindowState(
                    packageName, activityClass.orEmpty(), windowId.toLong(),
                    SystemClock.uptimeMillis() - event.eventTime
                )
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                RecognitionProbe.onTargetContentChange()
                activeEngine.onContentChanged(packageName, event.windowId.toLong())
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
        engine?.onServiceDisconnected()
        engine = null
        if (ServiceHandle.active !== this) return
        ServiceHandle.active = null
        ServiceStatusStore.markDisconnected(interrupted)
        RecognitionProbe.onServiceDisconnected()
    }

    internal fun ownsSession(sessionId: Long, version: Long): Boolean =
        ServiceHandle.active === this && engine?.activeSessionId == sessionId && engine?.policyVersion == version

    internal fun engineForTests(): RecognitionEngine? = engine

}
