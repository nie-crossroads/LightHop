package com.lighthop.app.core.accessibility

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ServiceConnectionState { DISCONNECTED, CONNECTED }

/** Actual service binding state, driven only by accessibility service callbacks (never persisted). */
object ServiceStatusStore {
    private val _state = MutableStateFlow(ServiceConnectionState.DISCONNECTED)
    val state: StateFlow<ServiceConnectionState> = _state.asStateFlow()

    private val _interruptions = MutableStateFlow(0)
    val interruptions: StateFlow<Int> = _interruptions.asStateFlow()

    fun markConnected() {
        _state.value = ServiceConnectionState.CONNECTED
    }

    fun markDisconnected(interrupted: Boolean) {
        if (interrupted) _interruptions.value += 1
        _state.value = ServiceConnectionState.DISCONNECTED
    }
}

/** Reads whether the user has enabled this app's accessibility service in system settings. */
object AccessibilityPermission {
    fun componentName(context: Context): ComponentName =
        ComponentName(context.applicationContext, LightHopAccessibilityService::class.java)

    fun isEnabledInSettings(context: Context): Boolean {
        val resolver = context.applicationContext.contentResolver
        val enabled = Settings.Secure.getInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0)
        if (enabled != 1) return false
        val services = Settings.Secure.getString(
            resolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val component = componentName(context)
        val full = component.flattenToString()
        val short = component.flattenToShortString()
        return services.split(':').any {
            it.equals(full, ignoreCase = true) || it.equals(short, ignoreCase = true)
        }
    }
}

/** Holds the currently bound service instance for debug-only test hooks. No business state lives here. */
object ServiceHandle {
    @Volatile
    var active: LightHopAccessibilityService? = null
}
