package com.lighthop.app.core.scan

import com.lighthop.app.core.model.NodeSnapshot
import com.lighthop.app.core.model.RectI

/**
 * Read-only view of a single node. Implementations must expose only these fields.
 * The interface deliberately has no text, description, hint or input-value accessor.
 */
interface NodeView {
    val viewIdResource: String?
    val bounds: RectI
    val viewClassName: String?
    val clickable: Boolean
    val childCount: Int
    fun child(index: Int): NodeView?
}

data class ProjectionResult(
    val nodes: List<NodeSnapshot>,
    val complete: Boolean
)

/**
 * Projects a bounded subtree into the four allowed node fields.
 * Any truncation (node count or depth) marks the round incomplete so uniqueness cannot be assumed.
 */
class NodeProjector(
    private val maxNodes: Int = DEFAULT_MAX_NODES,
    private val maxDepth: Int = DEFAULT_MAX_DEPTH
) {
    fun project(
        root: NodeView?,
        stopOnGap: Boolean = false,
        expired: () -> Boolean = { false },
        matches: ((NodeView, NodeSnapshot, List<NodeView>) -> Boolean)? = null
    ): ProjectionResult {
        if (root == null) return ProjectionResult(emptyList(), complete = false)
        val nodes = ArrayList<NodeSnapshot>(minOf(maxNodes, 64))
        val stack = ArrayDeque<Pair<NodeView, Int>>()
        stack.addLast(root to 0)
        // Reserve one slot for the root. Even an unsuccessful getChild() costs a lookup.
        var remainingLookups = maxNodes - 1
        var complete = true
        while (stack.isNotEmpty()) {
            if (nodes.size >= maxNodes || expired()) {
                complete = false
                break
            }
            val (node, depth) = stack.removeLast()
            val snapshot = NodeSnapshot(
                viewId = node.viewIdResource?.takeIf { it.isNotEmpty() },
                bounds = node.bounds,
                className = node.viewClassName,
                clickable = node.clickable
            )
            val children = node.childCount
            val direct = if (matches != null && snapshot.clickable && children in 1..2) ArrayList<NodeView>(children) else null
            if (children > 0) {
                if (depth >= maxDepth) {
                    complete = false
                } else {
                    val allowed = minOf(children, remainingLookups)
                    if (allowed < children && stopOnGap) return ProjectionResult(nodes, false)
                    if (allowed < children) complete = false
                    remainingLookups -= allowed
                    for (index in allowed - 1 downTo 0) {
                        if (expired()) return ProjectionResult(nodes, false)
                        val child = node.child(index)
                        if (child == null) {
                            if (stopOnGap) return ProjectionResult(nodes, false)
                            // A missing child means the subtree cannot be fully verified.
                            complete = false
                            continue
                        }
                        direct?.add(child)
                        stack.addLast(child to depth + 1)
                    }
                }
            }
            if (!complete && stopOnGap) return ProjectionResult(nodes, false)
            nodes += if (matches?.invoke(node, snapshot, direct.orEmpty()) == true)
                snapshot.copy(skipLabel = true) else snapshot
        }
        return ProjectionResult(nodes, complete)
    }

    companion object {
        const val DEFAULT_MAX_NODES = 200
        const val DEFAULT_MAX_DEPTH = 20
        const val AUTOMATIC_MAX_NODES = 512
        const val AUTOMATIC_MAX_DEPTH = 40
    }
}
