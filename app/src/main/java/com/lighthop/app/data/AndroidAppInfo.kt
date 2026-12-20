package com.lighthop.app.data

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import com.lighthop.app.core.model.AppIdentity
import com.lighthop.app.core.model.InstalledAppInfo
import com.lighthop.app.core.time.AppClock
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SystemAppClock @Inject constructor() : AppClock {
    override fun wallMs(): Long = System.currentTimeMillis()
    override fun elapsedRealtimeMs(): Long = SystemClock.elapsedRealtime()
}

/**
 * Reads the installed identity of a single user-specified package. Never enumerates the
 * installed package list; unresolved packages return null instead of guessing.
 */
@Singleton
class AndroidAppInfoProvider @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun read(packageName: String): InstalledAppInfo? {
        if (packageName.isBlank()) return null
        val pm = context.packageManager
        return try {
            @Suppress("DEPRECATION")
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            val info = pm.getPackageInfo(packageName, flags)
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            val hash = signatureHash(info) ?: return null
            InstalledAppInfo(packageName = packageName, versionCode = versionCode, signatureHash = hash)
        } catch (_: Exception) {
            null
        }
    }

    fun selfSignatureHash(): String? = read(context.packageName)?.signatureHash

    fun matches(packageName: String, expected: AppIdentity): Boolean {
        val installed = read(packageName) ?: return false
        return installed.versionCode == expected.versionCode && installed.signatureHash == expected.signatureHash
    }

    private fun signatureHash(info: PackageInfo): String? {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        } ?: return null
        if (signatures.isEmpty()) return null
        // Match the current signer set. Keep the existing representation for single signers.
        val digest = MessageDigest.getInstance("SHA-256")
        return signatures.map { signature ->
            digest.digest(signature.toByteArray()).joinToString("") { "%02x".format(it) }
        }.sorted().joinToString(":")
    }
}
