package com.lighthop.app.config

import android.content.Context
import com.lighthop.app.core.engine.RecognitionPolicy
import com.lighthop.app.core.matcher.CompiledRule
import com.lighthop.app.core.matcher.PageMarker
import com.lighthop.app.core.matcher.RuleSource
import com.lighthop.app.core.matcher.resolveActivityName
import com.lighthop.app.core.model.AppIdentity
import com.lighthop.app.core.model.ControlType
import com.lighthop.app.core.model.Region
import com.lighthop.app.data.AndroidAppInfoProvider

/**
 * Debug-only test-target constants and a static test policy helper used by instrumented tests
 * to inject rule-scope variants into a live engine. Product policy comes from PolicyRuntime and
 * the built-in catalog asset; this source set never ships in release.
 */
object DebugTargets {
    const val TEST_PACKAGE = "com.lighthop.testapp"
    private const val CONFIRMED_CONTENT_ACTIVITY = ".ContentActivity"
    private const val SPLASH_MARKER = "$TEST_PACKAGE:id/splash_ticker"

    fun isTargetPackage(packageName: String): Boolean =
        TEST_PACKAGE.isNotEmpty() && packageName == TEST_PACKAGE

    @Suppress("DEPRECATION")
    fun isVerifiedTarget(context: Context, packageName: String): Boolean {
        if (!isTargetPackage(packageName)) return false
        val pm = context.packageManager
        return try {
            pm.checkSignatures(context.packageName, packageName) ==
                android.content.pm.PackageManager.SIGNATURE_MATCH &&
                androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(pm.getPackageInfo(packageName, 0)) == 1L
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
            false
        }
    }

    /** Static policy matching the debug catalog for testapp (version 2 for injected test variants). */
    fun buildPolicy(context: Context): RecognitionPolicy {
        val installed = AndroidAppInfoProvider(context.applicationContext).read(TEST_PACKAGE)
        val identity = installed?.let { AppIdentity(it.versionCode, it.signatureHash) }
        val marker = PageMarker(SPLASH_MARKER, ControlType.TEXT_VIEW.className)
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
                enabled = true,
                marker = marker
            ),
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
            version = 2L,
            allowedPackages = setOf(TEST_PACKAGE),
            rules = rules,
            confirmedContentActivities = mapOf(TEST_PACKAGE to resolveActivityName(TEST_PACKAGE, CONFIRMED_CONTENT_ACTIVITY)),
            verifiedApps = identity?.let { mapOf(TEST_PACKAGE to it) } ?: emptyMap()
        )
    }
}
