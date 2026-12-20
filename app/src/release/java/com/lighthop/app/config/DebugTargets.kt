package com.lighthop.app.config

import android.content.Context
import com.lighthop.app.core.accessibility.LightHopAccessibilityService
import com.lighthop.app.core.engine.ClickResult
import com.lighthop.app.core.engine.NodeClicker
import com.lighthop.app.core.engine.RecognitionPolicy
import com.lighthop.app.core.matcher.CompiledRule
import com.lighthop.app.core.matcher.RejectReason

/**
 * Release configuration: no test targets, no rules and no click port (P2 ships no production
 * targets). The test application package name and any click implementation are absent from
 * this source set.
 */
object DebugTargets {
    const val TEST_PACKAGE = ""

    fun isTargetPackage(packageName: String): Boolean = false

    fun isVerifiedTarget(context: Context, packageName: String): Boolean = false

    @Suppress("UNUSED_PARAMETER")
    fun createClicker(service: LightHopAccessibilityService): NodeClicker =
        NodeClicker { ClickResult.NotActionable(RejectReason.ACTION_UNAVAILABLE) }

    fun buildPolicy(): RecognitionPolicy = RecognitionPolicy(
        version = 1L,
        allowedPackages = emptySet(),
        rules = emptyList<CompiledRule>()
    )
}
