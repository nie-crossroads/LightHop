package com.lighthop.app.config

/**
 * Release builds carry no test targets and no test-only policy helpers. Production policy is
 * assembled from the shipped built-in catalog and user confirmations only.
 */
object DebugTargets {
    const val TEST_PACKAGE = ""

    fun isTargetPackage(packageName: String): Boolean = false

    fun isVerifiedTarget(context: android.content.Context, packageName: String): Boolean = false
}
