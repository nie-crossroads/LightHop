package com.lighthop.app.core.policy

import com.lighthop.app.core.matcher.PageMarker
import com.lighthop.app.core.matcher.RuleSource
import com.lighthop.app.core.model.ControlType
import com.lighthop.app.core.model.InstalledAppInfo
import com.lighthop.app.core.model.Region
import com.lighthop.app.core.rules.AppPreset
import com.lighthop.app.core.rules.BuiltinCatalog
import com.lighthop.app.core.rules.BuiltinRuleSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyBuilderTest {

    private val presetA = AppPreset("a", "应用A", "com.a", "A", "#111111")
    private val presetB = AppPreset("b", "应用B", "com.b", "B", "#222222")
    private val presetC = AppPreset("c", "应用C", "com.c", "C", "#333333")
    private val selfHash = "self-hash"

    private fun spec(
        pkg: String,
        id: String = "builtin_$pkg",
        activity: String = ".SplashActivity",
        viewId: String = "$pkg:id/skip_btn",
        min: Long = 1,
        max: Long = 1,
        content: String? = ".ContentActivity",
        marker: PageMarker? = PageMarker("$pkg:id/splash_ticker", "android.widget.TextView")
    ) = BuiltinRuleSpec(
        id = id, packageName = pkg, appName = pkg, name = "开屏跳过", activity = activity,
        viewId = viewId, type = ControlType.BUTTON, regions = setOf(Region.ANY), timeoutMs = 5000,
        minVersionCode = min, maxVersionCode = max, requireSelfSignature = true,
        contentActivity = content, marker = marker, evidence = "fixture", samples = listOf("LEFT_LOW")
    )

    private val catalog = BuiltinCatalog(
        apps = listOf(presetA, presetB, presetC),
        rules = listOf(spec("com.a"))
    )

    private fun installed(pkg: String, version: Long = 1, hash: String = selfHash) =
        InstalledAppInfo(pkg, version, hash)

    private fun selection(pkg: String, enabled: Boolean = true, generic: Boolean = false, version: Long? = 1, hash: String? = selfHash) =
        AppSelection(pkg, enabled, generic, version, hash)

    @Test
    fun disabledBuiltinDoesNotFallBackToAutomaticDetection() {
        val pkg = presetA.packageName
        val result = PolicyBuilder.build(1, catalog, listOf(selection(pkg)),
            listOf(StoredRule(spec(pkg).id, pkg, false)),
            mapOf(pkg to InstalledAppInfo(pkg, 1, selfHash, "$pkg.MainActivity")), selfHash)
        assertFalse(result.apps.getValue(pkg).covered)
        assertTrue(result.policy.allowedPackages.isEmpty())
        assertTrue(result.policy.rules.isEmpty())
    }

    @Test
    fun onlyCatalogIdsCanActivateBuiltinTargets() {
        val pkg = presetA.packageName
        val result = PolicyBuilder.build(1, catalog, listOf(selection(pkg)),
            listOf(StoredRule("obsolete", pkg, true)), mapOf(pkg to installed(pkg)), selfHash)
        assertEquals(spec(pkg).id, result.policy.rules.single().id)
    }

    @Test
    fun unselectedOrUnapprovedApps_neverEnterPolicy() {
        val none = PolicyBuilder.build(1, catalog, emptyList(), emptyList(), mapOf("com.a" to installed("com.a")), selfHash)
        assertTrue(none.policy.allowedPackages.isEmpty())
        assertTrue(none.policy.rules.isEmpty())
        assertEquals(0, none.coverage)

        val bOnly = PolicyBuilder.build(
            1, catalog, listOf(selection("com.b")), emptyList(),
            mapOf("com.a" to installed("com.a"), "com.b" to installed("com.b")), selfHash
        )
        assertTrue(bOnly.policy.allowedPackages.isEmpty())
        assertEquals(0, bOnly.coverage)
        assertNull(bOnly.apps.getValue("com.b").approval)
        assertEquals(0, bOnly.apps.getValue("com.b").ruleCount)
    }

    @Test
    fun verifiedBuiltin_andSelected_isCoveredWithMarkerContentAndIdentity() {
        val result = PolicyBuilder.build(
            7, catalog, listOf(selection("com.a")), emptyList(),
            mapOf("com.a" to installed("com.a")), selfHash
        )
        assertEquals(1, result.coverage)
        assertEquals(setOf("com.a"), result.policy.allowedPackages)
        val rule = result.policy.rules.single()
        assertEquals(RuleSource.BUILTIN, rule.source)
        assertEquals("com.a:id/splash_ticker", rule.marker?.viewId)
        assertEquals("com.a.ContentActivity", result.policy.confirmedContentActivities["com.a"])
        assertEquals(1L, result.policy.verifiedApps.getValue("com.a").versionCode)
        assertTrue(result.apps.getValue("com.a").covered)
    }

    @Test
    fun thirdPartyBuiltin_requiresTheTestedSignerEvenOnMatchingVersion() {
        fun allowed(pin: String?, signer: String): Boolean {
            val rule = spec("com.a").copy(requireSelfSignature = false, signerSha256 = pin)
            return PolicyBuilder.build(
                1, catalog.copy(rules = listOf(rule)), listOf(selection("com.a")), emptyList(),
                mapOf("com.a" to installed("com.a", hash = signer)), selfHash
            ).policy.allowedPackages.contains("com.a")
        }
        assertTrue(allowed("tested", "tested"))
        assertFalse(allowed("tested", "other"))
        assertFalse(allowed(null, "other"))
    }

    @Test
    fun versionOrSignatureMismatch_disablesBuiltin() {
        val wrongVersion = PolicyBuilder.build(
            1, catalog, listOf(selection("com.a")), emptyList(),
            mapOf("com.a" to installed("com.a", version = 2)), selfHash
        )
        assertTrue(wrongVersion.policy.allowedPackages.isEmpty())
        val info = wrongVersion.apps.getValue("com.a")
        assertTrue(info.needsReverification)
        assertEquals(0, info.ruleCount)

        val wrongSigner = PolicyBuilder.build(
            1, catalog, listOf(selection("com.a")), emptyList(),
            mapOf("com.a" to installed("com.a", hash = "other-signer")), selfHash
        )
        assertTrue(wrongSigner.policy.allowedPackages.isEmpty())
    }

    @Test
    fun notInstalledApp_cannotBeApproved() {
        val result = PolicyBuilder.build(
            1, catalog, listOf(selection("com.a")), emptyList(), emptyMap(), selfHash
        )
        assertTrue(result.policy.allowedPackages.isEmpty())
        assertFalse(result.apps.getValue("com.a").installed)
        assertNotNull(result.apps.getValue("com.a"))
        assertNull(result.apps.getValue("com.a").approval)
    }
}
