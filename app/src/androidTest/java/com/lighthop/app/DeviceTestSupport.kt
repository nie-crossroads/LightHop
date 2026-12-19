package com.lighthop.app

import android.app.UiAutomation
import android.content.ComponentName
import androidx.test.platform.app.InstrumentationRegistry
import java.io.FileInputStream

/** Shell + waiting helpers shared by instrumented tests. */
object DeviceTestSupport {
    const val SERVICE_COMPONENT =
        "com.lighthop.app/com.lighthop.app.core.accessibility.LightHopAccessibilityService"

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
        if (currentEnabledServices() == SERVICE_COMPONENT) return
        shell("settings put secure enabled_accessibility_services $SERVICE_COMPONENT")
    }

    fun disableAccessibilityService() {
        val services = currentEnabledServices()
        if (services.isEmpty() || services == "null") return
        // UiAutomation passes quotes literally. Delete the isolated test entry instead.
        shell("settings delete secure enabled_accessibility_services")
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
