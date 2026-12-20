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

    private fun custom(
        id: String, pkg: String, enabled: Boolean = true,
        viewId: String = "$pkg:id/skip_btn", activity: String = ".SplashActivity"
    ) = StoredRule(
        id = id, packageName = pkg, name = "自定义", enabled = enabled, source = RuleSource.CUSTOM,
        activity = activity, viewId = viewId, type = ControlType.BUTTON,
        regions = setOf(Region.ANY), timeoutMs = 5000
    )

    private fun selection(pkg: String, enabled: Boolean = true, generic: Boolean = false, version: Long? = 1, hash: String? = selfHash) =
        AppSelection(pkg, enabled, generic, version, hash)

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
    fun builtinPriority_customSupplements_andGenericIgnoredWhenBuiltinApplies() {
        val rules = listOf(
            custom("custom_1", "com.a", enabled = true, viewId = "com.a:id/alt_btn"),
            StoredRule("generic_a", "com.a", "通用", true, RuleSource.CONFIRMED_GENERIC, ".SplashActivity", "com.a:id/skip", ControlType.BUTTON, setOf(Region.ANY), 5000)
        )
        val result = PolicyBuilder.build(
            1, catalog,
            listOf(selection("com.a", generic = true, version = 1, hash = selfHash)),
            rules, mapOf("com.a" to installed("com.a")), selfHash
        )
        assertEquals(ApprovalKind.BUILTIN, result.apps.getValue("com.a").approval)
        val ids = result.policy.rules.map { it.id }.toSet()
        assertEquals(setOf("builtin_com.a", "custom_1"), ids)
        // Custom rule inherits the built-in splash marker for that page.
        val custom = result.policy.rules.first { it.id == "custom_1" }
        assertEquals("com.a:id/splash_ticker", custom.marker?.viewId)
        assertEquals(RuleSource.CUSTOM, custom.source)
    }

    @Test
    fun genericOnly_appliesAfterConfirmationBoundToIdentity_andNeverCrossesPackages() {
        val genericRule = StoredRule(
            "generic_b", "com.b", "通用识别", true, RuleSource.CONFIRMED_GENERIC,
            ".SplashActivity", "com.b:id/skip_btn", ControlType.BUTTON, setOf(Region.ANY), 5000
        )
        val installedMap = mapOf(
            "com.a" to installed("com.a"),
            "com.b" to installed("com.b"),
            "com.c" to installed("com.c")
        )
        // Confirmation for C does not authorize B, and a rule alone grants nothing.
        val cross = PolicyBuilder.build(
            1, catalog,
            listOf(selection("com.b"), selection("com.c", generic = true, version = 1, hash = selfHash)),
            listOf(genericRule), installedMap, selfHash
        )
        assertTrue(cross.policy.allowedPackages.isEmpty())
        assertNull(cross.apps.getValue("com.b").approval)

        val confirmedB = PolicyBuilder.build(
            1, catalog,
            listOf(selection("com.b", generic = true, version = 1, hash = selfHash)),
            listOf(genericRule), installedMap, selfHash
        )
        assertEquals(setOf("com.b"), confirmedB.policy.allowedPackages)
        assertEquals(ApprovalKind.GENERIC, confirmedB.apps.getValue("com.b").approval)
        // No reliable post-condition page for generic rules: no confirmation entry.
        assertNull(confirmedB.policy.confirmedContentActivities["com.b"])
        assertEquals(RuleSource.CONFIRMED_GENERIC, confirmedB.policy.rules.single().source)

        // Version change revokes the confirmed generic app.
        val changed = PolicyBuilder.build(
            1, catalog,
            listOf(selection("com.b", generic = true, version = 1, hash = selfHash)),
            listOf(genericRule), mapOf("com.b" to installed("com.b", version = 2)), selfHash
        )
        assertTrue(changed.policy.allowedPackages.isEmpty())
        assertTrue(changed.apps.getValue("com.b").needsReverification)
    }

    @Test
    fun customRuleCannotGrantUnapprovedApp_andDisabledRulesOrAppsAreExcluded() {
        val rules = listOf(custom("custom_b", "com.b", enabled = true))
        val unapproved = PolicyBuilder.build(
            1, catalog, listOf(selection("com.b")), rules,
            mapOf("com.b" to installed("com.b")), selfHash
        )
        assertTrue(unapproved.policy.allowedPackages.isEmpty())
        assertFalse(unapproved.apps.getValue("com.b").covered)
        assertEquals(0, unapproved.apps.getValue("com.b").ruleCount)

        val appOff = PolicyBuilder.build(
            1, catalog, listOf(selection("com.a", enabled = false)), emptyList(),
            mapOf("com.a" to installed("com.a")), selfHash
        )
        assertTrue(appOff.policy.allowedPackages.isEmpty())
        assertEquals(0, appOff.coverage)

        val ruleOff = StoredRule(
            "builtin_com.a", "com.a", "开屏跳过", false, RuleSource.BUILTIN,
            ".SplashActivity", "com.a:id/skip_btn", ControlType.BUTTON, setOf(Region.ANY), 5000
        )
        val noEnabled = PolicyBuilder.build(
            1, catalog, listOf(selection("com.a")), listOf(ruleOff),
            mapOf("com.a" to installed("com.a")), selfHash
        )
        assertTrue(noEnabled.policy.allowedPackages.isEmpty())
        val info = noEnabled.apps.getValue("com.a")
        assertEquals(1, info.ruleCount)
        assertEquals(0, info.enabledRuleCount)
        assertTrue(info.approved)
        assertFalse(info.covered)
    }

    @Test
    fun customRulesCannotExpandVerifiedPageOrPreviewTarget() {
        val generic = custom("generic_b", "com.b").copy(source = RuleSource.CONFIRMED_GENERIC, enabled = false)
        val result = PolicyBuilder.build(
            1, catalog, listOf(selection("com.a"), selection("com.b", generic = true)),
            listOf(
                custom("other_page", "com.a", activity = ".ContentActivity"),
                generic,
                custom("unconfirmed_page", "com.b", activity = ".ContentActivity"),
                custom("unconfirmed_button", "com.b", viewId = "com.b:id/other_btn"),
                custom("bounded_custom", "com.b").copy(regions = setOf(Region.TOP_RIGHT), timeoutMs = 3000)
            ),
            mapOf("com.a" to installed("com.a"), "com.b" to installed("com.b")), selfHash
        )
        assertEquals(setOf("builtin_com.a", "bounded_custom"), result.policy.rules.map { it.id }.toSet())
        assertEquals(setOf("builtin_com.a"), result.apps.getValue("com.a").authorizedRuleIds)
        assertEquals(setOf("generic_b", "bounded_custom"), result.apps.getValue("com.b").authorizedRuleIds)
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
