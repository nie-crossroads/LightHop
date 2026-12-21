package com.lighthop.app.core.model

/**
 * Minimal installed-application identity captured when the user confirms a target.
 * Only a version code and a hash of the signing certificate are ever stored; no raw
 * certificate, device id or package-list dump.
 */
data class AppIdentity(
    val versionCode: Long,
    val signatureHash: String
)

/** Result of reading an installed package at runtime; `null` means it could not be resolved. */
data class InstalledAppInfo(
    val packageName: String,
    val versionCode: Long,
    val signatureHash: String,
    val launcher: String? = null
)
