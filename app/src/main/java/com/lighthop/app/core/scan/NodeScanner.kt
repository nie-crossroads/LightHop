package com.lighthop.app.core.scan

import com.lighthop.app.core.model.AppIdentity
import com.lighthop.app.core.model.NodeSnapshot
import com.lighthop.app.core.model.RectI

data class ScanOutcome(
    val nodes: List<NodeSnapshot>,
    val complete: Boolean,
    val windowBounds: RectI? = null,
    val staleWindow: Boolean = false,
    val failed: Boolean = false
)

/** Reads the current active window at scan time. Implementations must not cache nodes. */
fun interface NodeScanner {
    fun scan(packageName: String, windowId: Long, expectedIdentity: AppIdentity?): ScanOutcome
    fun scanAutomatic(packageName: String, windowId: Long, expectedIdentity: AppIdentity?, expires: Long): ScanOutcome =
        scan(packageName, windowId, expectedIdentity)
}
