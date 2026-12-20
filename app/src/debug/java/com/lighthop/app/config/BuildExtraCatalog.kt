package com.lighthop.app.config

import android.content.Context
import com.lighthop.app.core.rules.BuiltinCatalog
import com.lighthop.app.core.rules.BuiltinCatalogLoader

/**
 * Debug-only catalog additions (the controlled test application and its fixture rules) read
 * from a debug asset. Never compiled into a release build.
 */
object BuildExtraCatalog {
    fun extra(context: Context): BuiltinCatalog = try {
        val text = context.assets.open("builtin_rules_debug.json").bufferedReader().use { it.readText() }
        BuiltinCatalogLoader.parse(text)
    } catch (_: Exception) {
        BuiltinCatalog(emptyList(), emptyList())
    }
}
