package com.lighthop.app.core.rules

import com.lighthop.app.core.model.ControlType
import com.lighthop.app.core.model.Region
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltinCatalogTest {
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
    fun catalogParser_acceptsFrameworkMarkerClasses_andDropsRulesWithBadMarkers() {
        val text = """
        {
          "version": 1,
          "apps": [{"id":"t","name":"测试","packageName":"com.t","monogram":"测","color":"#4DE3AD"}],
          "rules": [
            {
              "id":"good_container_marker","packageName":"com.t","name":"容器标记","activity":".SplashActivity",
              "viewId":"com.t:id/skip_btn","type":"TextView","regions":["TOP_RIGHT"],"timeoutMs":5000,
              "adapterVersion":{"min":1,"max":1},
              "pageMarker":{"viewId":"com.t:id/launch_ad_layout","type":"android.widget.RelativeLayout"}
            },
            {
              "id":"bad_marker_class","packageName":"com.t","name":"非框架标记","activity":".SplashActivity",
              "viewId":"com.t:id/skip_btn","type":"TextView","regions":["TOP_RIGHT"],"timeoutMs":5000,
              "adapterVersion":{"min":1,"max":1},
              "pageMarker":{"viewId":"com.t:id/launch_ad_layout","type":"com.evil.CustomView"}
            },
            {
              "id":"bad_marker_view","packageName":"com.t","name":"缺少资源 ID","activity":".SplashActivity",
              "viewId":"com.t:id/skip_btn","type":"TextView","regions":["TOP_RIGHT"],"timeoutMs":5000,
              "adapterVersion":{"min":1,"max":1},
              "pageMarker":{"viewId":"","type":"android.widget.RelativeLayout"}
            }
          ]
        }
        """.trimIndent()
        val catalog = BuiltinCatalogLoader.parse(text)
        val rule = catalog.rules.single()
        assertEquals("good_container_marker", rule.id)
        assertEquals("com.t:id/launch_ad_layout", rule.marker?.viewId)
        assertEquals("android.widget.RelativeLayout", rule.marker?.className)
        assertEquals(ControlType.TEXT_VIEW, rule.type)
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

}
