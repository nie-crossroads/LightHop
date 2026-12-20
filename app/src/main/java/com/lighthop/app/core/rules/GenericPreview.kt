package com.lighthop.app.core.rules

import com.lighthop.app.core.matcher.RejectReason
import com.lighthop.app.core.model.NodeSnapshot
import com.lighthop.app.core.model.RectI
import com.lighthop.app.core.model.Region

/** Four-field metadata captured by a read-only generic preview. Never persisted until confirmed. */
data class PreviewCandidate(
    val viewId: String,
    val className: String,
    val bounds: RectI,
    val normalizedX: Double,
    val normalizedY: Double,
    val detectedRegion: Region?
)

/**
 * Local, reviewed candidate list of skip-button resource names used only for read-only preview
 * of an unadapted app. No page text, description or wildcard matching is ever involved.
 */
object GenericPreviewMatcher {
    val CANDIDATE_RESOURCE_NAMES: Set<String> = setOf(
        "skip",
        "skip_btn",
        "skip_button",
        "skip_ad",
        "skip_view",
        "skip_text",
        "splash_skip"
    )

    private val ALLOWED_CLASSES = setOf(
        "android.widget.Button",
        "android.widget.ImageButton",
        "android.widget.TextView"
    )

    sealed interface Decision {
        data class Candidate(val candidate: PreviewCandidate) : Decision
        data class Retry(val reason: RejectReason) : Decision
        data class Failed(val reason: RejectReason) : Decision
    }

    fun decide(
        packageName: String,
        nodes: List<NodeSnapshot>,
        complete: Boolean,
        windowBounds: RectI,
        allowedResourceNames: Set<String> = CANDIDATE_RESOURCE_NAMES
    ): Decision {
        if (!complete) return Decision.Failed(RejectReason.INCOMPLETE_SCAN)
        if (!windowBounds.isValid) return Decision.Failed(RejectReason.INVALID_BOUNDS)

        val prefix = "$packageName:id/"
        val matches = ArrayList<NodeSnapshot>()
        for (node in nodes) {
            val id = node.viewId ?: continue
            if (!id.startsWith(prefix)) continue
            val resName = id.removePrefix(prefix)
            if (resName.contains(':') || resName !in allowedResourceNames) continue
            if (node.className !in ALLOWED_CLASSES) continue
            if (!node.clickable) continue
            if (!node.bounds.isValid || !windowBounds.contains(node.bounds)) continue
            matches += node
        }
        return when (matches.size) {
            0 -> Decision.Retry(RejectReason.NO_MATCH)
            1 -> {
                val node = matches.first()
                val center = node.normalizedCenter(windowBounds)
                    ?: return Decision.Retry(RejectReason.INVALID_BOUNDS)
                Decision.Candidate(
                    PreviewCandidate(
                        viewId = requireNotNull(node.viewId),
                        className = requireNotNull(node.className),
                        bounds = node.bounds,
                        normalizedX = center.first,
                        normalizedY = center.second,
                        detectedRegion = Region.entries.firstOrNull {
                            it != Region.ANY && it.contains(center.first, center.second)
                        }
                    )
                )
            }
            else -> Decision.Failed(RejectReason.AMBIGUOUS)
        }
    }
}
