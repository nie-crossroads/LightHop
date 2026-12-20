package com.lighthop.app.debug

import com.lighthop.app.core.accessibility.ServiceHandle
import com.lighthop.app.data.repository.ConfigRepository
import com.lighthop.app.data.repository.DiagnosticsStore
import com.lighthop.app.data.repository.InstallGuard
import com.lighthop.app.data.repository.PolicyRuntime
import com.lighthop.app.data.repository.PreviewController
import com.lighthop.app.data.repository.SettingsRepository
import com.lighthop.app.data.repository.StatsRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import android.content.Context

/** Debug-only Hilt accessors for instrumented tests. Absent from release builds. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface DebugTestEntryPoint {
    fun settings(): SettingsRepository
    fun config(): ConfigRepository
    fun runtime(): PolicyRuntime
    fun stats(): StatsRepository
    fun preview(): PreviewController
    fun diagnostics(): DiagnosticsStore
    fun installGuard(): InstallGuard
}

object TestGraph {
    fun of(context: Context): DebugTestEntryPoint =
        EntryPointAccessors.fromApplication(context.applicationContext, DebugTestEntryPoint::class.java)

    fun enginePolicyVersion(): Long? = ServiceHandle.active?.engineForTests()?.policyVersion
}
