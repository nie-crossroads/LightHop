package com.lighthop.app.core.scan

import com.lighthop.app.core.model.RectI
import com.lighthop.app.core.model.NodeSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NodeProjectorTest {

    private class FakeNodeView(
        override val viewIdResource: String?,
        override val bounds: RectI = RectI(0, 0, 100, 100),
        override val viewClassName: String? = "android.widget.FrameLayout",
        override val clickable: Boolean = false,
        private val children: List<FakeNodeView> = emptyList(),
        private val brokenChild: Boolean = false
    ) : NodeView {
        var forbiddenAccessCount: Int = 0
            private set

        // Simulated sensitive attributes. Any access is a test failure.
        val text: String
            get() {
                forbiddenAccessCount++
                throw AssertionError("node text must never be accessed")
            }
        val contentDescription: String
            get() {
                forbiddenAccessCount++
                throw AssertionError("content description must never be accessed")
            }
        val hintText: String
            get() {
                forbiddenAccessCount++
                throw AssertionError("hint text must never be accessed")
            }

        override val childCount: Int get() = children.size
        override fun child(index: Int): NodeView? = if (brokenChild) null else children.getOrNull(index)
    }

    @Test
    fun projectsOnlyFourAllowedFields_andNeverTouchesForbiddenOnes() {
        val sensitive = "SENSITIVE-隐私内容-123"
        val root = FakeNodeView(
            viewIdResource = "com.lighthop.testapp:id/root",
            bounds = RectI(0, 0, 1080, 2400),
            viewClassName = "android.widget.FrameLayout",
            children = listOf(
                FakeNodeView(
                    viewIdResource = "com.lighthop.testapp:id/skip_btn",
                    bounds = RectI(820, 150, 1040, 270),
                    viewClassName = "android.widget.Button",
                    clickable = true
                ),
                FakeNodeView(
                    viewIdResource = null,
                    bounds = RectI(0, 0, 10, 10),
                    viewClassName = "android.view.View"
                )
            )
        )

        val result = NodeProjector().project(root)

        assertTrue(result.complete)
        assertEquals(3, result.nodes.size)
        assertEquals("com.lighthop.testapp:id/root", result.nodes[0].viewId)
        assertEquals(RectI(820, 150, 1040, 270), result.nodes[1].bounds)
        assertEquals("android.widget.Button", result.nodes[1].className)
        assertTrue(result.nodes[1].clickable)
        assertEquals(null, result.nodes[2].viewId)
        assertFalse(result.nodes[2].clickable)
        assertEquals(0, root.forbiddenAccessCount)
        assertFalse(result.nodes.toString().contains(sensitive))
        assertFalse(result.toString().contains(sensitive))
    }

    @Test
    fun nodeSnapshotAddsOnlyBooleanLabelDecision() {
        val names = NodeSnapshotProperties.names()
        assertEquals(setOf("viewId", "bounds", "className", "clickable", "skipLabel"), names)
        assertEquals(Boolean::class.javaPrimitiveType, NodeSnapshot::class.java.getDeclaredField("skipLabel").type)
    }

    @Test fun directChildrenAreReusedAndNeverFlattenDescendants() {
        val child = FakeNodeView("id/label", children = listOf(FakeNodeView("id/nested")))
        val root = FakeNodeView("id/root", clickable = true, children = listOf(child))
        var count = 0
        val result = NodeProjector().project(root, stopOnGap = true) { view, _, direct ->
            if (view === root) {
                count++
                assertEquals(listOf(child), direct)
            }
            false
        }
        assertTrue(result.complete)
        assertEquals(1, count)
        assertFalse(NodeProjector().project(root, expired = { true }).complete)
        val gap = FakeNodeView("id/missing", children = listOf(child), brokenChild = true)
        assertFalse(NodeProjector().project(gap, stopOnGap = true).complete)
    }

    @Test
    fun nullRoot_isIncomplete() {
        val result = NodeProjector().project(null)
        assertTrue(result.nodes.isEmpty())
        assertFalse(result.complete)
    }

    @Test
    fun exactlyMaxNodes_isComplete() {
        val children = (1 until 200).map { FakeNodeView("id/$it") }
        val root = FakeNodeView("id/0", children = children)
        val result = NodeProjector(maxNodes = 200).project(root)
        assertEquals(200, result.nodes.size)
        assertTrue(result.complete)
    }

    @Test
    fun moreThanMaxNodes_isIncompleteAndTruncated() {
        val children = (1..200).map { FakeNodeView("id/$it") }
        val root = FakeNodeView("id/0", children = children)
        val result = NodeProjector(maxNodes = 200).project(root)
        assertEquals(200, result.nodes.size)
        assertFalse(result.complete)
    }

    @Test
    fun wideTree_limitsActualChildLookupsIncludingMissingChildren() {
        for (missing in listOf(false, true)) {
            var lookups = 0
            val root = object : NodeView by FakeNodeView("id/root") {
                override val childCount = 10_000
                override fun child(index: Int): NodeView? {
                    lookups++
                    return if (missing) null else FakeNodeView("id/$index")
                }
            }
            val result = NodeProjector(maxNodes = 5).project(root)
            assertFalse(result.complete)
            assertTrue("lookups=$lookups", lookups <= 4)
        }
    }

    @Test
    fun deepTree_isBoundedByMaxDepth() {
        // Chain with 21 levels (depth 0..20) is fully covered.
        val exact = chain(levels = 21)
        val exactResult = NodeProjector(maxDepth = 20).project(exact)
        assertEquals(21, exactResult.nodes.size)
        assertTrue(exactResult.complete)

        // 22 levels: node at depth 21 cannot be visited -> incomplete.
        val deeper = chain(levels = 22)
        val deeperResult = NodeProjector(maxDepth = 20).project(deeper)
        assertEquals(21, deeperResult.nodes.size)
        assertFalse(deeperResult.complete)
    }

    @Test
    fun missingChild_marksProjectionIncomplete() {
        val root = FakeNodeView("id/root", children = listOf(FakeNodeView("id/a")), brokenChild = true)
        val result = NodeProjector().project(root)
        assertEquals(1, result.nodes.size)
        assertFalse(result.complete)
    }

    @Test
    fun forbiddenNodeAttributes_areNotReferencedByAccessibilitySources() {
        val dir = File("src/main/java/com/lighthop/app/core/accessibility")
        assertTrue("expected accessibility sources at ${dir.absolutePath}", dir.isDirectory)
        val forbiddenTokens = listOf(
            "findAccessibilityNodeInfosByText",
            "getText(",
            ".text",
            "contentDescription",
            "hintText",
            "dispatchGesture",
            "GestureDescription",
            "performGlobalAction"
        )
        dir.listFiles { file -> file.extension == "kt" }.orEmpty().forEach { file ->
            val codeOnly = file.readLines()
                .map { it.trim() }
                .filterNot { it.startsWith("*") || it.startsWith("//") || it.startsWith("/*") }
                .joinToString("\n")
            val checked = if (file.name == "AndroidNodeScanner.kt") {
                assertEquals(1, codeOnly.lines().count { it.trim() == "AutomaticSkip.classify(info.text)" })
                codeOnly.replace("AutomaticSkip.classify(info.text)", "")
            } else codeOnly
            forbiddenTokens.forEach { token ->
                assertFalse(
                    "${file.name} must not reference forbidden token '$token'",
                    checked.contains(token)
                )
            }
            // Only the single guarded clicker may call performAction, and exactly once.
            if (file.name == "AndroidNodeClicker.kt") {
                assertEquals(1, Regex("performAction\\s*\\(").findAll(codeOnly).count())
                assertTrue(codeOnly.contains("performAction(AccessibilityNodeInfo.ACTION_CLICK)"))
            } else {
                assertFalse("${file.name} must not contain a click call", codeOnly.contains("performAction"))
                assertFalse("${file.name} must not contain a gesture call", codeOnly.contains("performAction"))
            }
        }
    }

    @Test
    fun clicker_isTheOnlyClickCallSite_andReadsOnlyFourFields() {
        val file = File("src/main/java/com/lighthop/app/core/accessibility/AndroidNodeClicker.kt")
        assertTrue("expected guarded clicker at ${file.absolutePath}", file.isFile)
        val codeOnly = file.readLines()
            .map { it.trim() }
            .filterNot { it.startsWith("*") || it.startsWith("//") || it.startsWith("/*") }
            .joinToString("\n")
        // Exactly one ACTION_CLICK call site, no gesture/coordinate/text fallbacks.
        assertEquals(1, Regex("performAction\\s*\\(").findAll(codeOnly).count())
        assertTrue(codeOnly.contains("performAction(AccessibilityNodeInfo.ACTION_CLICK)"))
        listOf(
            "findAccessibilityNodeInfosByText",
            "getText(",
            ".text",
            "contentDescription",
            "hintText",
            "dispatchGesture",
            "GestureDescription",
            "performGlobalAction"
        ).forEach { token ->
            assertFalse("clicker must not reference '$token'", codeOnly.contains(token))
        }
        // The clicker resolves the node using only the four allowed node fields.
        listOf(
            "viewIdResourceName", "getBoundsInScreen", "className", "isClickable"
        ).forEach { token ->
            assertTrue("clicker must use allowed field '$token'", codeOnly.contains(token))
        }
    }

    private fun chain(levels: Int): FakeNodeView {
        var node = FakeNodeView("id/${levels - 1}")
        for (depth in levels - 2 downTo 0) {
            node = FakeNodeView("id/$depth", children = listOf(node))
        }
        return node
    }

    private object NodeSnapshotProperties {
        fun names(): Set<String> =
            com.lighthop.app.core.model.NodeSnapshot::class.java.declaredFields
                .filterNot { it.isSynthetic || java.lang.reflect.Modifier.isStatic(it.modifiers) }
                .map { it.name }
                .toSet()
    }
}
