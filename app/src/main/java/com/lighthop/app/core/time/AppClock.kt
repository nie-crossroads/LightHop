package com.lighthop.app.core.time

/** Wall and monotonic clocks, injectable for tests. */
interface AppClock {
    fun wallMs(): Long
    fun elapsedRealtimeMs(): Long
}
