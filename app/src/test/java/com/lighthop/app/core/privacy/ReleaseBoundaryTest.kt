package com.lighthop.app.core.privacy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P5 T37/T38 static guard on the shipped sources. Device-side tests exercise the runtime
 * behavior; this unit test keeps the source/manifest boundary from regressing unnoticed.
 */
class ReleaseBoundaryTest {

    private val mainManifest = File("src/main/AndroidManifest.xml").readText()
    private val productionDirs = listOf(File("src/main/java"), File("src/release/java"))
        .flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
    private val allProductCode = productionDirs.joinToString("\n") { it.readText() }

    @Test
    fun manifestRequestsNoNetworkAndDisablesBackupAndFragileData() {
        assertFalse(mainManifest.contains("INTERNET"))
        assertFalse(mainManifest.contains("ACCESS_NETWORK_STATE"))
        assertFalse(mainManifest.contains("<uses-permission"))
        assertTrue(mainManifest.contains("android:allowBackup=\"false\""))
        assertTrue(mainManifest.contains("android:hasFragileUserData=\"false\""))
        assertTrue(mainManifest.contains("android:fullBackupContent=\"@xml/backup_rules\""))
        assertTrue(mainManifest.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""))
    }

    @Test
    fun backupAndExtractionRulesExcludeEverySupportedDomain() {
        val domains = listOf(
            "root", "file", "database", "sharedpref", "external",
            "device_root", "device_file", "device_database", "device_sharedpref"
        )
        val fullBackup = File("src/main/res/xml/backup_rules.xml").readText()
        val extraction = File("src/main/res/xml/data_extraction_rules.xml").readText()
        for (domain in domains) {
            assertTrue("full backup must exclude $domain", fullBackup.contains("<exclude domain=\"$domain\" path=\".\" />"))
        }
        val cloud = extraction.substringAfter("<cloud-backup>").substringBefore("</cloud-backup>")
        val transfer = extraction.substringAfter("<device-transfer>").substringBefore("</device-transfer>")
        for (domain in domains) {
            assertTrue("cloud backup must exclude $domain", cloud.contains("<exclude domain=\"$domain\" path=\".\" />"))
            assertTrue("device transfer must exclude $domain", transfer.contains("<exclude domain=\"$domain\" path=\".\" />"))
        }
    }

    @Test
    fun productionSourcesContainNoNetworkLoggingOrExternalStorageApi() {
        val banned = listOf(
            "android.util.Log", "println(", "printStackTrace(", "System.out", "System.err",
            "HttpURLConnection", "java.net.", "OkHttp", "Retrofit", "WebView",
            "getExternalFilesDir", "getExternalCacheDir", "getExternalStorage",
            "openFileOutput", "MediaStore", "ClipboardManager", "getClipboardManager",
            "dispatchGesture", "GestureDescription", "takeScreenshot", "captureScreen"
        )
        banned.forEach { token ->
            assertFalse("production source must not use $token", allProductCode.contains(token))
        }
    }

    @Test
    fun shippedSourcesAndDependenciesExcludeTestFixturesAndNetworkSdks() {
        assertFalse(allProductCode.contains("com.lighthop.testapp"))
        assertFalse(allProductCode.contains("builtin_rules_debug"))
        assertFalse(File("src/main/assets/builtin_rules.json").readText().contains("testapp"))
        val gradleAndCatalog = listOf(
            File("build.gradle.kts"), File("../gradle/libs.versions.toml")
        ).joinToString("\n") { it.readText() }
        listOf("okhttp", "retrofit", "volley", "ktor-client", "firebase", "crashlytics",
            "sentry", "bugsnag", "play-services-ads").forEach { sdk ->
            assertFalse("build files must not declare $sdk", gradleAndCatalog.contains(sdk, ignoreCase = true))
        }
    }
}
