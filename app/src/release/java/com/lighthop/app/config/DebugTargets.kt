package com.lighthop.app.config

import android.content.Context
import com.lighthop.app.core.engine.RecognitionPolicy
import com.lighthop.app.core.matcher.CompiledRule

/**
 * Release configuration: no test targets and no rules yet (P1 ships no production targets).
 * The test application package name is intentionally absent from this source set.
 */
object DebugTargets {
    const val TEST_PACKAGE = ""

    fun isTargetPackage(packageName: String): Boolean = false

    fun isVerifiedTarget(context: Context, packageName: String): Boolean = false

    fun buildPolicy(): RecognitionPolicy = RecognitionPolicy(
        version = 1L,
        allowedPackages = emptySet(),
        rules = emptyList<CompiledRule>()
    )
}
