package com.lighthop.app.core.model

/**
 * Four structural fields plus a transient boolean for the automatic button match.
 * No text, content description, hint, input value or other attribute is part of this model.
 */
data class NodeSnapshot(
    val viewId: String?,
    val bounds: RectI,
    val className: String?,
    val clickable: Boolean,
    val skipLabel: Boolean = false
) {
    fun normalizedCenter(window: RectI): Pair<Double, Double>? {
        if (!window.isValid) return null
        return ((bounds.centerX - window.left) / window.width) to ((bounds.centerY - window.top) / window.height)
    }
}

/** Layouts are only eligible for strict composite label matching, never ID-based rules. */
enum class ControlType(val className: String) {
    BUTTON("android.widget.Button"),
    IMAGE_BUTTON("android.widget.ImageButton"),
    TEXT_VIEW("android.widget.TextView"),
    FRAME("android.widget.FrameLayout"),
    LINEAR("android.widget.LinearLayout"),
    RELATIVE("android.widget.RelativeLayout"),
    GROUP("android.view.ViewGroup")
}

/** Normalized button regions. Coordinates are relative to the current app window (0..1). */
enum class Region {
    ANY,
    LEFT_LOW,
    TOP_LEFT,
    TOP_RIGHT,
    RIGHT_LOW;

    fun contains(normalizedX: Double, normalizedY: Double): Boolean = when (this) {
        ANY -> true
        TOP_LEFT -> normalizedX <= ONE_THIRD + EPS && normalizedY <= ONE_THIRD + EPS
        TOP_RIGHT -> normalizedX >= TWO_THIRDS - EPS && normalizedY <= ONE_THIRD + EPS
        LEFT_LOW -> normalizedX <= ONE_THIRD + EPS && normalizedY >= HALF - EPS
        RIGHT_LOW -> normalizedX >= TWO_THIRDS - EPS && normalizedY >= TWO_THIRDS - EPS
    }

    companion object {
        private const val EPS = 1e-9
        private const val ONE_THIRD = 1.0 / 3.0
        private const val TWO_THIRDS = 2.0 / 3.0
        private const val HALF = 0.5
    }
}
