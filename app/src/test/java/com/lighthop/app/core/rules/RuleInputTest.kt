package com.lighthop.app.core.rules

import com.lighthop.app.core.model.ControlType
import com.lighthop.app.core.model.Region
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** T15–T18, T22: fixed rule JSON v1 validation, batch rejection and preview cancel semantics. */
class RuleInputTest {

    private val allowed = setOf("com.example.app", "tv.example.video")
    private val names = mapOf("com.example.app" to "示例应用", "tv.example.video" to "视频")

    private fun validRule(
        id: String = "demo_example",
        packageName: String = "com.example.app",
        region: String = "\"TOP_RIGHT\"",
        name: String = "示例跳过",
        enabled: String = "false",
        viewId: String = "$packageName:id/skip",
        activity: String = ".SplashActivity",
        type: String = "Button",
        timeoutMs: Int = 5000,
        action: String = "CLICK"
    ): String = """
        {
          "id": "$id",
          "packageName": "$packageName",
          "name": "$name",
          "enabled": $enabled,
          "activity": "$activity",
          "match": { "viewId": "$viewId", "type": "$type", "region": $region },
          "timeoutMs": $timeoutMs,
          "action": "$action"
        }
    """.trimIndent()

    private fun wrap(vararg rules: String, version: Int = 1): String =
        """{"version":$version,"rules":[${rules.joinToString(",")}]}"""

    @Test
    fun t15_validDocument_parsesIntoDisabledDraftWithWholePreview() {
        val result = RuleInputValidator.parseImport(
            wrap(validRule(id = "first_rule"), validRule(id = "second_rule", region = "[\"TOP_RIGHT\",\"LEFT_LOW\"]")),
            allowed, emptySet(), names
        )
        assertTrue(result is ImportResult.Ready)
        val preview = (result as ImportResult.Ready).preview
        assertEquals(2, preview.ruleCount)
        assertEquals(listOf("示例应用"), preview.appNames)
        assertTrue(preview.rules.all { !it.enabled })
        assertEquals(setOf(Region.TOP_RIGHT, Region.LEFT_LOW), preview.rules[1].regions)
        assertEquals(ControlType.BUTTON, preview.rules[0].type)
    }

    @Test
    fun t15_enabledTrueInInput_stillArrivesDisabled() {
        val ready = RuleInputValidator.parseImport(
            wrap(validRule(enabled = "true")), allowed, emptySet(), names
        ) as ImportResult.Ready
        assertFalse(ready.preview.rules.single().enabled)
    }

    @Test
    fun t16_duplicateIdAgainstExistingOrWithinBatch_rejectsWholeBatch() {
        val dupExisting = RuleInputValidator.parseImport(
            wrap(validRule(id = "a"), validRule(id = "builtin_one")), allowed,
            existingIds = setOf("builtin_one"), displayNames = names
        )
        assertTrue(dupExisting is ImportResult.Rejected)
        assertTrue((dupExisting as ImportResult.Rejected).message.contains("重复"))

        val dupInBatch = RuleInputValidator.parseImport(
            wrap(validRule(id = "a"), validRule(id = "a")), allowed, emptySet(), names
        )
        assertTrue(dupInBatch is ImportResult.Rejected)
    }

    @Test
    fun t17_unknownFieldsTypesSizeAndLegacyTextRules_areRejected() {
        val withText = validRule().replace(
            "\"match\": {",
            "\"text\": \"跳过\", \"match\": {"
        )
        assertRejected(wrap(withText), "不支持")

        val unknownMatch = validRule().replace(
            "\"type\": \"Button\"",
            "\"type\": \"Button\", \"description\": \"x\""
        )
        assertRejected(wrap(unknownMatch), "不支持")

        assertRejected(wrap(validRule(action = "GESTURE")), "CLICK")
        assertRejected(wrap(validRule(action = "BACK")), "CLICK")
        assertRejected(wrap(validRule(type = "View")), "控件类型")
        assertRejected(wrap(validRule(timeoutMs = 1234)), "检测时长")
        assertRejected(wrap(validRule(enabled = "\"false\"")), "布尔")
        assertRejected(wrap(validRule(activity = "SplashActivity")), "启动页")
        assertRejected(wrap(validRule(viewId = "other.pkg:id/skip")), "同包")
        assertRejected(wrap(validRule(viewId = "com.example.app:id/Skip-Button")), "资源名")
        assertRejected(wrap(validRule(id = "has-dash")), "id")
        assertRejected(wrap(validRule(name = "  ")), "名称")
        assertRejected(wrap(validRule(name = "一二三四五六七八九十一二三四五六七八九十一二三四五")), "名称")
        assertRejected(wrap(validRule(), version = 2), "版本 1")
        assertRejected("""{"version":1,"rules":[],"extra":1}""", "不支持")
        assertRejected("""{"version":1,"rules":[]}""", "1–50")
        assertRejected("not json", "格式")
        assertRejected(wrap(validRule(), version = 1).replace("com.example.app", "com.unknown.app"), "未在轻跃中确认")

        val tooMany = (1..51).joinToString(",") { validRule(id = "rule_$it") }
        assertRejected("""{"version":1,"rules":[$tooMany]}""", "1–50")

        val huge = " ".repeat(RuleInputValidator.MAX_JSON_BYTES + 1) + wrap(validRule())
        assertRejected(huge, "64 KiB")
    }

    @Test
    fun t22_singleRegionStringKeepsRestriction_andInvalidRegionArraysAreRejected() {
        val legacy = RuleInputValidator.parseImport(
            wrap(validRule(id = "legacy_single", region = "\"TOP_RIGHT\"")), allowed, emptySet(), names
        ) as ImportResult.Ready
        assertEquals(setOf(Region.TOP_RIGHT), legacy.preview.rules.single().regions)

        assertRejected(wrap(validRule(region = "[]")), "位置")
        assertRejected(wrap(validRule(region = "[\"ANY\",\"TOP_LEFT\"]")), "位置")
        assertRejected(wrap(validRule(region = "[\"ANY\"]")), "位置")
        assertRejected(wrap(validRule(region = "[\"TOP_LEFT\",\"TOP_LEFT\"]")), "位置")
        assertRejected(wrap(validRule(region = "[\"TOP_LEFT\",\"TOP_RIGHT\",\"LEFT_LOW\",\"RIGHT_LOW\",\"TOP_LEFT\"]")), "位置")
        assertRejected(wrap(validRule(region = "\"CENTER\"")), "位置")
        assertRejected(wrap(validRule(region = "[\"TOP_LEFT\",\"CENTER\"]")), "位置")

        val any = RuleInputValidator.parseImport(wrap(validRule(region = "\"ANY\"")), allowed, emptySet(), names) as ImportResult.Ready
        assertEquals(setOf(Region.ANY), any.preview.rules.single().regions)
    }

    @Test
    fun t33_editorDraftValidation_keepsRestrictionAndNeverEnablesOnSave() {
        val valid = RuleDraft(
            id = "custom_1", packageName = "com.example.app", name = " 我的规则 ",
            activity = ".SplashActivity", viewId = "com.example.app:id/skip_btn",
            type = ControlType.BUTTON, regions = setOf(Region.LEFT_LOW), timeoutMs = 3000,
            enabled = true
        )
        val result = RuleInputValidator.validateDraft(valid, allowed)
        assertTrue(result is RuleValidation.Valid)
        val normalized = (result as RuleValidation.Valid).draft
        assertEquals("我的规则", normalized.name)
        assertFalse("saving always leaves the rule disabled", normalized.enabled)
        assertEquals(setOf(Region.LEFT_LOW), normalized.regions)

        val unapproved = valid.copy(packageName = "com.not.allowed")
        assertTrue(RuleInputValidator.validateDraft(unapproved, allowed) is RuleValidation.Invalid)
    }

    @Test
    fun t18_cancelPreviewHasNoSideEffectOnValidator() {
        // Parsing is pure: the preview can be discarded without touching any existing rule set.
        val existing = setOf("builtin_1")
        val ready = RuleInputValidator.parseImport(wrap(validRule(id = "new_rule")), allowed, existing, names) as ImportResult.Ready
        assertEquals(1, ready.preview.rules.size)
        assertEquals(setOf("builtin_1"), existing)
    }

    @Test
    fun catalogParser_keepsVersionEvidencePostConditionAndSamples() {
        val text = """
        {
          "version": 1,
          "apps": [{"id":"t","name":"测试","packageName":"com.t","monogram":"测","color":"#4DE3AD"}],
          "rules": [{
            "id":"r1","packageName":"com.t","name":"开屏跳过","activity":".SplashActivity",
            "viewId":"com.t:id/skip_btn","type":"Button","regions":["ANY"],"timeoutMs":5000,
            "adapterVersion":{"min":1,"max":1},"requireSelfSignature":true,
            "postCondition":".ContentActivity",
            "pageMarker":{"viewId":"com.t:id/splash_ticker","type":"TextView"},
            "evidence":"fixture splash","samples":[{"region":"LEFT_LOW"},{"region":"TOP_RIGHT"}]
          }]
        }
        """.trimIndent()
        val catalog = BuiltinCatalogLoader.parse(text)
        val rule = catalog.rules.single()
        assertEquals(1L, rule.minVersionCode)
        assertEquals(1L, rule.maxVersionCode)
        assertTrue(rule.requireSelfSignature)
        assertEquals(".ContentActivity", rule.contentActivity)
        assertEquals("com.t:id/splash_ticker", rule.marker?.viewId)
        assertEquals(listOf("LEFT_LOW", "TOP_RIGHT"), rule.samples)
        assertEquals("fixture splash", rule.evidence)
        assertEquals(ControlType.BUTTON, rule.type)
        assertEquals(setOf(Region.ANY), rule.regions)
    }

    @Test
    fun catalogParser_dropsDamagedEntries_insteadOfWeakeningRules() {
        // A fully malformed asset yields an empty catalog: nothing is guessed or enabled.
        val broken = BuiltinCatalogLoader.parse("{ not json")
        assertTrue(broken.apps.isEmpty())
        assertTrue(broken.rules.isEmpty())

        val partial = BuiltinCatalogLoader.parse(
            """
            {
              "version": 1,
              "apps": [{"id":"a","name":"应用","packageName":"com.a","monogram":"应","color":"#4DE3AD"}],
              "rules": [
                {"id":"good","packageName":"com.a","name":"有效规则","activity":".SplashActivity","viewId":"com.a:id/skip","type":"Button","regions":["TOP_RIGHT"],"timeoutMs":5000,"adapterVersion":{"min":1,"max":2}},
                {"id":"bad_type","packageName":"com.a","name":"自定义控件","activity":".SplashActivity","viewId":"com.a:id/skip","type":"View","regions":["ANY"],"timeoutMs":5000,"adapterVersion":{"min":1,"max":2}},
                {"id":"mixed_any","packageName":"com.a","name":"混合区域","activity":".SplashActivity","viewId":"com.a:id/skip","type":"Button","regions":["ANY","TOP_RIGHT"],"timeoutMs":5000,"adapterVersion":{"min":1,"max":2}},
                {"id":"bad_timeout","packageName":"com.a","name":"超长超时","activity":".SplashActivity","viewId":"com.a:id/skip","type":"Button","regions":["ANY"],"timeoutMs":60000,"adapterVersion":{"min":1,"max":2}},
                {"id":"bad_region","packageName":"com.a","name":"未知区域","activity":".SplashActivity","viewId":"com.a:id/skip","type":"Button","regions":["MIDDLE"],"timeoutMs":5000,"adapterVersion":{"min":1,"max":2}}
              ]
            }
            """.trimIndent()
        )
        assertEquals(listOf("good"), partial.rules.map { it.id })
        assertEquals(setOf(Region.TOP_RIGHT), partial.rules.single().regions)
    }

    private fun assertRejected(raw: String, messagePart: String) {
        val result = RuleInputValidator.parseImport(raw, allowed, emptySet(), names)
        assertTrue("expected rejection for ${raw.take(80)}", result is ImportResult.Rejected)
        assertTrue(
            "message was '${(result as ImportResult.Rejected).message}'",
            result.message.contains(messagePart)
        )
    }
}
