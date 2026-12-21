package com.lighthop.app.core.matcher

import com.lighthop.app.core.model.ControlType
import com.lighthop.app.core.model.Region

enum class RuleSource {
    BUILTIN,
    AUTOMATIC;

    /** Built-in rules take precedence when several rules point at the same node. */
    val priority: Int get() = ordinal
}

/** Splash-page evidence: a unique node that must exist on the authorised splash page. */
data class PageMarker(val viewId: String, val className: String)

/**
 * Normalized, already validated rule used by the pure matcher.
 * [activity] is the fully resolved class name.
 */
data class CompiledRule(
    val id: String,
    val packageName: String,
    val activity: String,
    val viewId: String,
    val type: ControlType,
    val regions: Set<Region>,
    val timeoutMs: Int,
    val source: RuleSource,
    val enabled: Boolean = true,
    val marker: PageMarker? = null,
    val byLabel: Boolean = false
)

val ALLOWED_TIMEOUTS_MS: Set<Int> = setOf(3000, 5000, 8000)

/** Resolves ".SplashActivity" / "SplashActivity" against [packageName]; full names stay unchanged. */
fun resolveActivityName(packageName: String, rawActivity: String): String = when {
    rawActivity.startsWith(".") -> packageName + rawActivity
    '.' !in rawActivity -> "$packageName.$rawActivity"
    else -> rawActivity
}
