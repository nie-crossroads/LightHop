package com.lighthop.app.core.rules

import com.lighthop.app.core.matcher.PageMarker
import com.lighthop.app.core.model.ControlType
import com.lighthop.app.core.model.Region
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A preset application shown on the app list (never an enumeration of installed packages). */
data class AppPreset(
    val id: String,
    val name: String,
    val packageName: String,
    val monogram: String,
    val colorHex: String
)

/**
 * Built-in rule definition shipped in application resources. Every rule records the adapted
 * version range, splash page evidence (page marker), button features, post-condition content
 * page and regression sample positions.
 */
data class BuiltinRuleSpec(
    val id: String,
    val packageName: String,
    val appName: String,
    val name: String,
    val activity: String,
    val viewId: String,
    val type: ControlType,
    val regions: Set<Region>,
    val timeoutMs: Int,
    val minVersionCode: Long,
    val maxVersionCode: Long,
    val requireSelfSignature: Boolean,
    val contentActivity: String?,
    val marker: PageMarker?,
    val evidence: String,
    val samples: List<String>,
    val signerSha256: String? = null
)

data class BuiltinCatalog(
    val apps: List<AppPreset>,
    val rules: List<BuiltinRuleSpec>
) {
    fun app(packageName: String): AppPreset? = apps.firstOrNull { it.packageName == packageName }
    fun displayName(packageName: String): String =
        apps.firstOrNull { it.packageName == packageName }?.name ?: packageName

    /** Applies manual user-specified targets on top of the preset catalog. */
    fun withManualApps(manual: List<AppPreset>): BuiltinCatalog {
        val known = apps.map { it.packageName }.toSet()
        return copy(apps = apps + manual.filter { it.packageName !in known })
    }

    fun merge(other: BuiltinCatalog): BuiltinCatalog {
        val knownApps = apps.map { it.packageName }.toMutableSet()
        val knownRules = rules.map { it.id }.toMutableSet()
        return BuiltinCatalog(
            apps = apps + other.apps.filter { knownApps.add(it.packageName) },
            rules = rules + other.rules.filter { knownRules.add(it.id) }
        )
    }
}

@Serializable
internal data class CatalogFile(
    val version: Int = 1,
    val apps: List<PresetFile> = emptyList(),
    val rules: List<CatalogRuleFile> = emptyList()
)

@Serializable
internal data class PresetFile(
    val id: String,
    val name: String,
    val packageName: String,
    val monogram: String,
    val color: String
)

@Serializable
internal data class CatalogRuleFile(
    val id: String,
    val packageName: String,
    val name: String,
    val activity: String,
    val viewId: String,
    val type: String,
    val regions: List<String>,
    val timeoutMs: Int,
    val adapterVersion: VersionFile,
    val requireSelfSignature: Boolean = false,
    val signerSha256: String? = null,
    val postCondition: String? = null,
    val pageMarker: MarkerFile? = null,
    val evidence: String = "",
    val samples: List<SampleFile> = emptyList()
)

@Serializable
internal data class VersionFile(val min: Long, val max: Long)

@Serializable
internal data class MarkerFile(val viewId: String, val type: String)

@Serializable
internal data class SampleFile(val region: String = "", val note: String = "")

object BuiltinCatalogLoader {
    private val json = Json { ignoreUnknownKeys = false }

    /** Parses one catalog JSON asset; malformed entries are dropped instead of weakening rules. */
    fun parse(text: String): BuiltinCatalog {
        val file = try {
            json.decodeFromString(CatalogFile.serializer(), text)
        } catch (_: Exception) {
            return BuiltinCatalog(emptyList(), emptyList())
        }
        val apps = file.apps.map {
            AppPreset(
                id = it.id,
                name = it.name,
                packageName = it.packageName,
                monogram = it.monogram.take(2).ifEmpty { it.name.take(1) },
                colorHex = it.color
            )
        }
        val ruleAppNames = apps.associate { it.packageName to it.name }
        val rules = file.rules.mapNotNull { r ->
            val type = controlType(r.type) ?: return@mapNotNull null
            val regions = r.regions.mapNotNull { regionName -> region(regionName) }.toSet()
            if (regions.isEmpty()) return@mapNotNull null
            if (Region.ANY in regions && regions.size > 1) return@mapNotNull null
            if (r.timeoutMs !in com.lighthop.app.core.matcher.ALLOWED_TIMEOUTS_MS) return@mapNotNull null
            BuiltinRuleSpec(
                id = r.id,
                packageName = r.packageName,
                appName = ruleAppNames[r.packageName] ?: r.packageName,
                name = r.name,
                activity = r.activity,
                viewId = r.viewId,
                type = type,
                regions = regions,
                timeoutMs = r.timeoutMs,
                minVersionCode = r.adapterVersion.min,
                maxVersionCode = r.adapterVersion.max,
                requireSelfSignature = r.requireSelfSignature,
                signerSha256 = r.signerSha256,
                contentActivity = r.postCondition,
                marker = r.pageMarker?.let { marker ->
                    // A present but malformed marker drops the rule: never silently weaken the
                    // splash-page evidence.
                    val prefix = "${r.packageName}:id/"
                    if (marker.viewId.length > 100 || !marker.viewId.startsWith(prefix) ||
                        !RESOURCE_NAME.matches(marker.viewId.removePrefix(prefix))) {
                        return@mapNotNull null
                    }
                    val markerClass = markerClass(marker.type) ?: return@mapNotNull null
                    PageMarker(marker.viewId, markerClass)
                },
                evidence = r.evidence,
                samples = r.samples.map { if (it.region.isNotEmpty()) it.region else it.note }
            )
        }
        return BuiltinCatalog(apps, rules)
    }

    fun controlType(raw: String): ControlType? = when (raw) {
        "Button", "BUTTON" -> ControlType.BUTTON
        "ImageButton", "IMAGE_BUTTON" -> ControlType.IMAGE_BUTTON
        "TextView", "TEXT_VIEW" -> ControlType.TEXT_VIEW
        else -> null
    }

    /**
     * Marker classes are page evidence only, not click targets, so framework container classes
     * (for example RelativeLayout) are allowed in addition to the three clickable control types.
     */
    fun markerClass(raw: String): String? = controlType(raw)?.className
        ?: raw.takeIf { it.length <= 80 && FRAMEWORK_VIEW_CLASS.matches(it) }

    private val RESOURCE_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")
    private val FRAMEWORK_VIEW_CLASS = Regex("android\\.(widget|view)\\.[A-Za-z_][A-Za-z0-9_]*")

    private fun region(raw: String): Region? = Region.entries.firstOrNull { it.name == raw }
}
