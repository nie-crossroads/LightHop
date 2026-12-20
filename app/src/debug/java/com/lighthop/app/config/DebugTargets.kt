package com.lighthop.app.config

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.pm.PackageInfoCompat
import com.lighthop.app.core.accessibility.AndroidNodeClicker
import com.lighthop.app.core.accessibility.LightHopAccessibilityService
import com.lighthop.app.core.engine.NodeClicker
import com.lighthop.app.core.engine.RecognitionPolicy
import com.lighthop.app.core.matcher.CompiledRule
import com.lighthop.app.core.matcher.RuleSource
import com.lighthop.app.core.matcher.resolveActivityName
import com.lighthop.app.core.model.ControlType
import com.lighthop.app.core.model.Region

/**
 * Debug-only target configuration. The test app package name and its sample rules exist only in
 * this debug source set and are never compiled into a release build.
 */
object DebugTargets {
    const val TEST_PACKAGE = "com.lighthop.testapp"
    private const val POLICY_VERSION = 2L
    private const val CONFIRMED_CONTENT_ACTIVITY = ".ContentActivity"

    /** Debug-only guarded click port. Release has no click implementation at all. */
    fun createClicker(service: LightHopAccessibilityService): NodeClicker = AndroidNodeClicker(service)

    fun isTargetPackage(packageName: String): Boolean =
        TEST_PACKAGE.isNotEmpty() && packageName == TEST_PACKAGE

    // Both APKs are built together with the same local debug signing key.
    @Suppress("DEPRECATION")
    fun isVerifiedTarget(context: Context, packageName: String): Boolean {
        if (!isTargetPackage(packageName)) return false
        val pm = context.packageManager
        return try {
            pm.checkSignatures(context.packageName, packageName) == PackageManager.SIGNATURE_MATCH &&
                PackageInfoCompat.getLongVersionCode(pm.getPackageInfo(packageName, 0)) == 1L
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    fun buildPolicy(): RecognitionPolicy {
        val rules = listOf(
            CompiledRule(
                id = "testapp_splash_skip_any",
                packageName = TEST_PACKAGE,
                activity = resolveActivityName(TEST_PACKAGE, ".SplashActivity"),
                viewId = "$TEST_PACKAGE:id/skip_btn",
                type = ControlType.BUTTON,
                regions = setOf(Region.ANY),
                timeoutMs = 5000,
                source = RuleSource.BUILTIN,
                enabled = true
            ),
            // Controlled ambiguity page: two clickable buttons share the same stable ID, so the
            // page is scanned and must be rejected as AMBIGUOUS (never a candidate).
            CompiledRule(
                id = "testapp_ambiguous_skip_any",
                packageName = TEST_PACKAGE,
                activity = resolveActivityName(TEST_PACKAGE, ".AmbiguousActivity"),
                viewId = "$TEST_PACKAGE:id/skip_btn",
                type = ControlType.BUTTON,
                regions = setOf(Region.ANY),
                timeoutMs = 5000,
                source = RuleSource.BUILTIN,
                enabled = true
            )
        )
        return RecognitionPolicy(
            version = POLICY_VERSION,
            allowedPackages = setOf(TEST_PACKAGE),
            rules = rules,
            // P2: a skip counts as confirmed only when the controlled app switches to its known
            // content activity in a new window inside the 1s observation window.
            confirmedContentActivities = mapOf(
                TEST_PACKAGE to resolveActivityName(TEST_PACKAGE, CONFIRMED_CONTENT_ACTIVITY)
            )
        )
    }
}
