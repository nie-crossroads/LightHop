package com.lighthop.app

import android.app.UiAutomation
import android.content.ComponentName
import androidx.test.platform.app.InstrumentationRegistry
import java.io.FileInputStream

/** Shell + waiting helpers shared by instrumented tests. */
object DeviceTestSupport {
    const val SERVICE_COMPONENT =
        BuildConfig.APPLICATION_ID + "/com.lighthop.app.core.accessibility.LightHopAccessibilityService"

    /**
     * By default the test UiAutomation suppresses other accessibility services (the system
     * refuses to bind them), which would make our own service impossible to connect during
     * instrumentation. Ask for the non-suppressing variant before UiAutomation is first created.
     */
    private val automation: UiAutomation by lazy {
        InstrumentationRegistry.getInstrumentation()
            .getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    }

    fun shell(command: String): String {
        val descriptor = automation.executeShellCommand(command)
        val output = FileInputStream(descriptor.fileDescriptor).bufferedReader().use { it.readText() }
        descriptor.close()
        return output
    }

    // These tests change secure settings. Only run on an isolated test profile, and
    // check again before each write in case another service was enabled mid-test.
    private fun checkIsolated(services: String) {
        check(services == "null" || services.isEmpty() ||
            ComponentName.unflattenFromString(services)?.flattenToString() == SERVICE_COMPONENT) {
            "Use a dedicated test profile without other accessibility services"
        }
    }

    fun enableAccessibilityService() {
        val alreadyEnabled = currentEnabledServices() == SERVICE_COMPONENT &&
            currentAccessibilityEnabled() == "1"
        if (!alreadyEnabled) {
            shell("settings put secure enabled_accessibility_services $SERVICE_COMPONENT")
            // Writing only the component list can leave accessibility_enabled at 0 after an
            // earlier disable, so the system never binds the service. Set both values.
            shell("settings put secure accessibility_enabled 1")
        }
    }

    fun disableAccessibilityService() {
        val services = currentEnabledServices()
        if (!services.isEmpty() && services != "null") {
            // UiAutomation passes quotes literally. Delete the isolated test entry instead.
            shell("settings delete secure enabled_accessibility_services")
        }
        if (currentAccessibilityEnabled() != "0") {
            shell("settings put secure accessibility_enabled 0")
        }
    }

    /**
     * Instrumentation start/stop force-stops the target app. If its accessibility service was
     * bound in that process, ColorOS keeps a crashed-service mark even after the same settings
     * values are written again. Removing the isolated entry and re-adding it clears that mark.
     * Only call this when no connection exists or a test explicitly expects a disconnect.
     */
    fun rebindAccessibilityService() {
        if (currentEnabledServices() == SERVICE_COMPONENT) {
            disableAccessibilityService()
            android.os.SystemClock.sleep(500)
        }
        enableAccessibilityService()
    }

    fun currentEnabledServices(): String =
        shell("settings get secure enabled_accessibility_services").trim().also(::checkIsolated)

    fun currentAccessibilityEnabled(): String = shell("settings get secure accessibility_enabled").trim()

    fun restoreAccessibilitySettings(services: String) {
        checkIsolated(services)
        if (currentEnabledServices() == services) return
        if (services.isEmpty() || services == "null") {
            disableAccessibilityService()
        } else {
            shell("settings put secure enabled_accessibility_services $services")
            shell("settings put secure accessibility_enabled 1")
        }
    }

    fun isConnected(): Boolean =
        com.lighthop.app.core.accessibility.ServiceStatusStore.state.value ==
            com.lighthop.app.core.accessibility.ServiceConnectionState.CONNECTED

    fun waitUntil(timeoutMs: Long, stepMs: Long = 50, condition: () -> Boolean): Boolean {
        val deadline = android.os.SystemClock.uptimeMillis() + timeoutMs
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            if (condition()) return true
            android.os.SystemClock.sleep(stepMs)
        }
        return condition()
    }
}
