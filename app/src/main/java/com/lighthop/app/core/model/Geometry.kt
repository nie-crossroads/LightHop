package com.lighthop.app.core.model

/**
 * Screen-space rectangle in pixels. Only used for region validation, never for gesture injection.
 */
data class RectI(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Double get() = (left + right) / 2.0
    val centerY: Double get() = (top + bottom) / 2.0
    val isValid: Boolean get() = right > left && bottom > top

    fun contains(other: RectI): Boolean =
        other.left >= left && other.top >= top && other.right <= right && other.bottom <= bottom
}
