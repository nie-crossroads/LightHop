package com.lighthop.app.config

import android.content.Context
import com.lighthop.app.core.rules.BuiltinCatalog

/** Release builds ship no extra targets: only the main built-in catalog asset is used. */
object BuildExtraCatalog {
    fun extra(context: Context): BuiltinCatalog = BuiltinCatalog(emptyList(), emptyList())
}
