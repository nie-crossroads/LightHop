package com.lighthop.app.core.policy

import com.lighthop.app.core.engine.RecognitionPolicy
import com.lighthop.app.core.matcher.CompiledRule
import com.lighthop.app.core.matcher.PageMarker
import com.lighthop.app.core.matcher.RuleSource
import com.lighthop.app.core.matcher.resolveActivityName
import com.lighthop.app.core.model.AppIdentity
import com.lighthop.app.core.model.ControlType
import com.lighthop.app.core.model.InstalledAppInfo
import com.lighthop.app.core.model.Region
import com.lighthop.app.core.rules.AppPreset
import com.lighthop.app.core.rules.BuiltinCatalog
import com.lighthop.app.core.rules.BuiltinRuleSpec

/** One persisted app selection row. */
data class AppSelection(
    val packageName: String,
    val enabled: Boolean,
    val genericConfirmed: Boolean,
    val confirmedVersionCode: Long?,
    val confirmedSignatureHash: String?
)

/** One persisted rule row (built-in enable state, custom rule or confirmed generic rule). */
data class StoredRule(
    val id: String,
    val packageName: String,
    val name: String,
    val enabled: Boolean,
    val source: RuleSource,
    val activity: String,
    val viewId: String,
    val type: ControlType,
    val regions: Set<Region>,
    val timeoutMs: Int
)

enum class ApprovalKind { BUILTIN, GENERIC }

/** An app approval authorizes specific pages and, for a preview, its exact target. */
data class CustomRuleScope(
    val packageName: String,
    val verifiedActivities: Set<String>,
    val confirmedRule: StoredRule? = null
) {
    fun allows(activity: String, viewId: String, type: ControlType, regions: Set<Region>, timeoutMs: Int): Boolean {
        val page = resolveActivityName(packageName, activity)
        if (page !in verifiedActivities) return false
        val confirmed = confirmedRule ?: return true
        return viewId == confirmed.viewId && type == confirmed.type &&
            (Region.ANY in confirmed.regions || confirmed.regions.containsAll(regions)) &&
            timeoutMs <= confirmed.timeoutMs
    }
}

/** Pure runtime view of one app for lists, detail and policy building. */
data class AppRuntimeInfo(
    val preset: AppPreset,
    val installed: Boolean,
    val selected: Boolean,
    val genericConfirmed: Boolean,
    val approval: ApprovalKind?,
    val hadAuthorization: Boolean,
    val ruleCount: Int,
    val enabledRuleCount: Int,
    val covered: Boolean,
    val customRuleScope: CustomRuleScope?,
    val authorizedRuleIds: Set<String>
) {
    val approved: Boolean get() = approval != null

    /** A previously authorised app whose installed version/signature no longer matches. */
    val needsReverification: Boolean get() = hadAuthorization && approval == null
}

data class BuiltPolicy(
    val policy: RecognitionPolicy,
    val apps: Map<String, AppRuntimeInfo>,
    val coverage: Int,
    val approvedPackages: Set<String>
)

/**
 * Scheme C policy builder.
 *
 * - Built-in verified rules take precedence over custom and confirmed-generic rules.
 * - Custom rules may supplement a built-in app, but can never grant an unapproved app.
 * - An unadapted app becomes executable only after a per-app preview confirmation bound to the
 *   installed identity (version code + signing certificate hash).
 * - No fallback, recursive relaxation or cross-package reuse exists here.
 */
object PolicyBuilder {

    fun build(
        version: Long,
        catalog: BuiltinCatalog,
        selections: List<AppSelection>,
        storedRules: List<StoredRule>,
        installed: Map<String, InstalledAppInfo?>,
        selfSignatureHash: String?
    ): BuiltPolicy {
        val selectionByPkg = selections.associateBy { it.packageName }
        val rulesByPkg = storedRules.groupBy { it.packageName }
        val specsByPkg = catalog.rules.groupBy { it.packageName }

        val allowedPackages = LinkedHashSet<String>()
        val verifiedApps = LinkedHashMap<String, AppIdentity>()
        val confirmedContent = LinkedHashMap<String, String>()
        val compiled = ArrayList<CompiledRule>()
        val appInfos = LinkedHashMap<String, AppRuntimeInfo>()
        var coverage = 0

        for (app in catalog.apps) {
            val pkg = app.packageName
            val selection = selectionByPkg[pkg]
            val info = installed[pkg]
            val specs = specsByPkg[pkg].orEmpty()
            val stored = rulesByPkg[pkg].orEmpty()

            val applicableSpecs = if (info == null) emptyList() else specs.filter { spec ->
                info.versionCode in spec.minVersionCode..spec.maxVersionCode &&
                    (!spec.requireSelfSignature || (selfSignatureHash != null && info.signatureHash == selfSignatureHash))
            }
            val builtinApproval = applicableSpecs.isNotEmpty()
            val confirmedRule = stored.singleOrNull { it.source == RuleSource.CONFIRMED_GENERIC }
            val genericValid = confirmedRule != null && selection?.genericConfirmed == true && info != null &&
                selection.confirmedVersionCode == info.versionCode &&
                selection.confirmedSignatureHash == info.signatureHash
            val approval: ApprovalKind? = when {
                builtinApproval -> ApprovalKind.BUILTIN
                genericValid -> ApprovalKind.GENERIC
                else -> null
            }
            val hadAuthorization = specs.isNotEmpty() || selection?.genericConfirmed == true ||
                stored.any { it.source == RuleSource.CONFIRMED_GENERIC }
            val scope = when (approval) {
                ApprovalKind.BUILTIN -> CustomRuleScope(
                    pkg, applicableSpecs.map { resolveActivityName(pkg, it.activity) }.toSet()
                )
                ApprovalKind.GENERIC -> {
                    val confirmed = checkNotNull(confirmedRule)
                    CustomRuleScope(pkg, setOf(resolveActivityName(pkg, confirmed.activity)), confirmed)
                }
                null -> null
            }

            // Rule view for the UI (built-in rows seeded in storage keep their enable state).
            val storedById = stored.associateBy { it.id }
            val authorizedRuleIds: Set<String>
            val enabledRules: List<CompiledRule>
            if (approval == null || info == null) {
                authorizedRuleIds = emptySet()
                enabledRules = emptyList()
            } else {
                val pageMarkers: Map<String, PageMarker> = applicableSpecs
                    .mapNotNull { spec -> spec.marker?.let { resolveActivityName(pkg, spec.activity) to it } }
                    .toMap()
                val activeSpecs = if (approval == ApprovalKind.BUILTIN) applicableSpecs else emptyList()
                val candidates = ArrayList<Pair<CompiledRule, Boolean>>()
                for (spec in activeSpecs) {
                    val row = storedById[spec.id]
                    val enabled = row?.enabled ?: true
                    val resolvedActivity = resolveActivityName(pkg, spec.activity)
                    candidates += CompiledRule(
                        id = spec.id,
                        packageName = pkg,
                        activity = resolvedActivity,
                        viewId = spec.viewId,
                        type = spec.type,
                        regions = spec.regions,
                        timeoutMs = spec.timeoutMs,
                        source = RuleSource.BUILTIN,
                        enabled = enabled,
                        marker = spec.marker
                    ) to enabled
                }
                for (row in stored) {
                    val source = row.source
                    if (source == RuleSource.BUILTIN) continue
                    if (source == RuleSource.CONFIRMED_GENERIC && (approval != ApprovalKind.GENERIC || row != confirmedRule)) continue
                    if (source == RuleSource.CUSTOM &&
                        scope?.allows(row.activity, row.viewId, row.type, row.regions, row.timeoutMs) != true
                    ) continue
                    val resolvedActivity = resolveActivityName(pkg, row.activity)
                    candidates += CompiledRule(
                        id = row.id,
                        packageName = pkg,
                        activity = resolvedActivity,
                        viewId = row.viewId,
                        type = row.type,
                        regions = row.regions,
                        timeoutMs = row.timeoutMs,
                        source = source,
                        enabled = row.enabled,
                        marker = if (approval == ApprovalKind.BUILTIN) pageMarkers[resolvedActivity] else null
                    ) to row.enabled
                }
                authorizedRuleIds = candidates.map { it.first.id }.toSet()
                enabledRules = candidates.filter { it.second }.map { it.first }
            }

            val enabledCount = enabledRules.size
            val selected = selection?.enabled == true
            val covered = approval != null && selected && enabledCount > 0

            if (covered && info != null) {
                coverage += 1
                allowedPackages += pkg
                verifiedApps[pkg] = AppIdentity(info.versionCode, info.signatureHash)
                compiled += enabledRules
                if (approval == ApprovalKind.BUILTIN) {
                    applicableSpecs.firstNotNullOfOrNull { it.contentActivity }?.let { content ->
                        confirmedContent[pkg] = resolveActivityName(pkg, content)
                    }
                }
            }
            appInfos[pkg] = AppRuntimeInfo(
                preset = app,
                installed = info != null,
                selected = selected,
                genericConfirmed = selection?.genericConfirmed == true,
                approval = approval,
                hadAuthorization = hadAuthorization,
                ruleCount = authorizedRuleIds.size,
                enabledRuleCount = enabledCount,
                covered = covered,
                customRuleScope = scope,
                authorizedRuleIds = authorizedRuleIds
            )
        }

        return BuiltPolicy(
            policy = RecognitionPolicy(
                version = version,
                allowedPackages = allowedPackages,
                rules = compiled,
                confirmedContentActivities = confirmedContent,
                verifiedApps = verifiedApps
            ),
            apps = appInfos,
            coverage = coverage,
            approvedPackages = appInfos.filterValues { it.approval != null }.keys
        )
    }

    /**
     * Whether a rule may be turned on for [packageName]. Rules require an approved app; adding or
     * editing a rule never widens the authorisation scope.
     */
    fun canEnableRule(info: AppRuntimeInfo?): Boolean = info?.approval != null

    fun specsForApp(catalog: BuiltinCatalog, packageName: String): List<BuiltinRuleSpec> =
        catalog.rules.filter { it.packageName == packageName }
}
