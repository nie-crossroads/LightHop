package com.lighthop.app.debug

import com.lighthop.app.core.accessibility.ServiceHandle
import com.lighthop.app.core.diagnostics.RecognitionProbe

/**
 * Debug-only hooks for instrumented tests. Compiled out of release builds (release counterpart
 * is a no-op).
 */
object RecognitionTestHooks {
    fun resetSessionAndProbe() {
        ServiceHandle.active?.engineForTests()?.resetSessionState()
        RecognitionProbe.resetForTests()
    }
}
