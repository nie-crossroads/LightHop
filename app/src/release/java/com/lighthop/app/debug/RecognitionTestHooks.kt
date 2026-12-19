package com.lighthop.app.debug

/** Release builds contain no test hooks. */
object RecognitionTestHooks {
    @Suppress("UNUSED_PARAMETER")
    fun resetSessionAndProbe() {
        // Intentionally empty.
    }
}
