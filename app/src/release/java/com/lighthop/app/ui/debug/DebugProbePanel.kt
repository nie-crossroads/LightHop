package com.lighthop.app.ui.debug

import androidx.compose.runtime.Composable
import com.lighthop.app.core.diagnostics.ProbeState

/** Release builds expose no debug observation panel. */
@Composable
@Suppress("UNUSED_PARAMETER")
fun DebugProbePanel(probe: ProbeState) {
    // Intentionally empty.
}
