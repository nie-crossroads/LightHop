package com.lighthop.app.core.rules

import com.lighthop.app.core.matcher.RejectReason
import com.lighthop.app.core.model.NodeSnapshot
import com.lighthop.app.core.model.RectI
import com.lighthop.app.core.model.Region
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GenericPreviewMatcherTest {

    private val pkg = "com.example.app"
    private val window = RectI(0, 0, 1080, 2400)

    private fun node(
        id: String?,
        className: String = "android.widget.Button",
        clickable: Boolean = true,
        bounds: RectI = RectI(800, 200, 1040, 320)
    ) = NodeSnapshot(id, bounds, className, clickable)

    @Test
    fun uniqueReviewedSkipControl_isCapturedWithFourFieldsAndDetectedRegion() {
        val decision = GenericPreviewMatcher.decide(
            pkg,
            listOf(
                node("$pkg:id/enter_content"),
                node("$pkg:id/skip_btn"),
                node("$pkg:id/splash_ticker", className = "android.widget.TextView", clickable = false)
            ),
            complete = true,
            windowBounds = window
        )
        val candidate = (decision as GenericPreviewMatcher.Decision.Candidate).candidate
        assertEquals("$pkg:id/skip_btn", candidate.viewId)
        assertEquals("android.widget.Button", candidate.className)
        assertEquals(RectI(800, 200, 1040, 320), candidate.bounds)
        assertTrue(candidate.normalizedX > 2.0 / 3.0)
        assertTrue(candidate.normalizedY < 1.0 / 3.0)
        assertEquals(Region.TOP_RIGHT, candidate.detectedRegion)
    }

    @Test
    fun t34_ambiguousOrTruncatedOrForeignId_previewNeverProducesCandidate() {
        val twoSkip = GenericPreviewMatcher.decide(
            pkg,
            listOf(
                node("$pkg:id/skip", bounds = RectI(0, 0, 100, 100)),
                node("$pkg:id/skip_btn", bounds = RectI(200, 200, 300, 300))
            ),
            complete = true, windowBounds = window
        )
        assertEquals(GenericPreviewMatcher.Decision.Failed(RejectReason.AMBIGUOUS), twoSkip)

        val truncated = GenericPreviewMatcher.decide(
            pkg, listOf(node("$pkg:id/skip_btn")), complete = false, windowBounds = window
        )
        assertEquals(GenericPreviewMatcher.Decision.Failed(RejectReason.INCOMPLETE_SCAN), truncated)

        // Same resource name in another package is never a candidate.
        val foreign = GenericPreviewMatcher.decide(
            pkg, listOf(node("other.pkg:id/skip_btn")), complete = true, windowBounds = window
        )
        assertEquals(GenericPreviewMatcher.Decision.Retry(RejectReason.NO_MATCH), foreign)

        // Unreviewed IDs, non-clickable or wrong type are ignored (no text fallback).
        val ignored = GenericPreviewMatcher.decide(
            pkg,
            listOf(
                node("$pkg:id/splash_ad_skip_unknown"),
                node("$pkg:id/skip_btn", clickable = false),
                node("$pkg:id/skip_ad", className = "com.example.CustomView"),
                node("$pkg:id/skip_view", bounds = RectI(2000, 2000, 2200, 2200))
            ),
            complete = true, windowBounds = window
        )
        assertEquals(GenericPreviewMatcher.Decision.Retry(RejectReason.NO_MATCH), ignored)
    }

    @Test
    fun candidateDetectedRegionIsNullWhenCentered() {
        val decision = GenericPreviewMatcher.decide(
            pkg,
            listOf(node("$pkg:id/skip", bounds = RectI(440, 1140, 640, 1260))),
            complete = true, windowBounds = window
        ) as GenericPreviewMatcher.Decision.Candidate
        assertEquals(null, decision.candidate.detectedRegion)
        assertTrue(decision.candidate.normalizedX in 0.45..0.55)
    }
}
