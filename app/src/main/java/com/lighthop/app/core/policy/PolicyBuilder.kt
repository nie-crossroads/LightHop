package com.lighthop.app.core.policy

import com.lighthop.app.core.engine.RecognitionPolicy
import com.lighthop.app.core.matcher.CompiledRule
import com.lighthop.app.core.matcher.RuleSource
import com.lighthop.app.core.matcher.resolveActivityName
import com.lighthop.app.core.model.AppIdentity
import com.lighthop.app.core.model.InstalledAppInfo
import com.lighthop.app.core.rules.AutomaticSkip
import com.lighthop.app.core.rules.AppPreset
import com.lighthop.app.core.rules.BuiltinCatalog

/** One persisted app selection row. */
data class AppSelection(
    val packageName: String,
    val enabled: Boolean,
    val genericConfirmed: Boolean,
    val confirmedVersionCode: Long?,
    val confirmedSignatureHash: String?,
    val automaticLauncher: String? = null
)

data class StoredRule(val id: String, val packageName: String, val enabled: Boolean)

enum class ApprovalKind { BUILTIN }

/** Pure runtime view of one app for lists, detail and policy building. */
data class AppRuntimeInfo(
    val preset: AppPreset,
    val installed: Boolean,
    val selected: Boolean,
    val approval: ApprovalKind?,
    val hadAuthorization: Boolean,
    val ruleCount: Int,
    val enabledRuleCount: Int,
    val covered: Boolean,
    val canDetectAutomatically: Boolean = false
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

/** Verified built-ins and explicitly bound automatic detection only. */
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
                val expectedSigner = if (spec.requireSelfSignature) selfSignatureHash else spec.signerSha256
                info.versionCode in spec.minVersionCode..spec.maxVersionCode &&
                    !expectedSigner.isNullOrBlank() && info.signatureHash == expectedSigner
            }
            val builtinApproval = applicableSpecs.isNotEmpty()
            val approval = if (builtinApproval) ApprovalKind.BUILTIN else null
            val hadAuthorization = specs.isNotEmpty() || selection?.genericConfirmed == true
            val automatic = !hadAuthorization && info != null && AutomaticSkip.supports(info)
            val bound = automatic && selection?.enabled == true && info != null &&
                selection.automaticLauncher == info.launcher &&
                selection.confirmedVersionCode == info.versionCode &&
                selection.confirmedSignatureHash == info.signatureHash
            val enabledRules: List<CompiledRule>
            if (bound && info != null) {
                enabledRules = AutomaticSkip.rules(info)
            } else {
                val storedById = stored.associateBy { it.id }
                enabledRules = applicableSpecs.mapNotNull { spec ->
                    if (storedById[spec.id]?.enabled == false) return@mapNotNull null
                    val resolvedActivity = resolveActivityName(pkg, spec.activity)
                    CompiledRule(
                        id = spec.id,
                        packageName = pkg,
                        activity = resolvedActivity,
                        viewId = spec.viewId,
                        type = spec.type,
                        regions = spec.regions,
                        timeoutMs = spec.timeoutMs,
                        source = RuleSource.BUILTIN,
                        marker = spec.marker
                    )
                }
            }

            val enabledCount = if (bound) 1 else enabledRules.size
            val selected = selection?.enabled == true && (bound || selection.automaticLauncher == null)
            val covered = (approval != null || bound) && selected && enabledCount > 0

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
                approval = approval,
                hadAuthorization = hadAuthorization,
                ruleCount = applicableSpecs.size,
                enabledRuleCount = enabledCount,
                covered = covered,
                canDetectAutomatically = automatic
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

}
