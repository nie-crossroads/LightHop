package com.lighthop.app.data.repository

import com.lighthop.app.core.engine.RecognitionPolicy
import com.lighthop.app.core.policy.AppSelection
import com.lighthop.app.core.policy.AppRuntimeInfo
import com.lighthop.app.core.policy.PolicyBuilder
import com.lighthop.app.core.rules.BuiltinCatalog
import com.lighthop.app.core.time.AppClock
import com.lighthop.app.data.AndroidAppInfoProvider
import com.lighthop.app.data.local.AppPolicyEntity
import com.lighthop.app.data.local.ManualAppEntity
import com.lighthop.app.data.local.RuleEntity
import com.lighthop.app.di.ApplicationScope
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class RuntimeSnapshot(
    val policy: RecognitionPolicy = RecognitionPolicy(0, emptySet(), emptyList()),
    val apps: Map<String, AppRuntimeInfo> = emptyMap(),
    val coverage: Int = 0,
    val masterEnabled: Boolean = false,
    val recordingEnabled: Boolean = false,
    val guideSeen: Boolean = false,
    val catalog: BuiltinCatalog = BuiltinCatalog(emptyList(), emptyList()),
    val loaded: Boolean = false
)

/**
 * Single source of truth that turns persisted settings, selections and rules into the immutable
 * recognition policy snapshot consumed by the service. The version only advances when the
 * policy content actually changes, so toggling recording never cancels an active session.
 */
@Singleton
class PolicyRuntime @Inject constructor(
    private val config: ConfigRepository,
    private val settings: SettingsRepository,
    private val appInfo: AndroidAppInfoProvider,
    private val baseCatalog: BuiltinCatalog,
    private val clock: AppClock,
    @ApplicationScope private val scope: CoroutineScope
) {
    private val refreshTrigger = MutableStateFlow(0L)
    private var version = 0L
    private var lastSignature: String? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    val snapshot: StateFlow<RuntimeSnapshot> = combine(
        settings.flow,
        config.selectionsFlow,
        config.rulesFlow,
        config.manualAppsFlow,
        refreshTrigger
    ) { appSettings, selections, rules, manual, _ ->
        Inputs(appSettings, selections, rules, manual)
    }.mapLatest { inputs ->
        withContext(Dispatchers.IO) { compute(inputs) }
    }.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = RuntimeSnapshot(catalog = baseCatalog)
    )

    fun refreshInstalled() {
        refreshTrigger.value = refreshTrigger.value + 1
    }

    suspend fun addAndEnable(pkg: String, name: String): Boolean = withContext(Dispatchers.IO) {
        val current = snapshot.value.apps[pkg]
        if (current != null) return@withContext current.covered ||
            ((current.canDetectAutomatically || current.enabledRuleCount > 0) && setDetection(pkg, true))
        val info = appInfo.readTarget(pkg) ?: return@withContext false
        if (!com.lighthop.app.core.rules.AutomaticSkip.supports(info)) return@withContext false
        val added = config.addManualApp(pkg, name, info) is AddTargetResult.Added
        if (added) refreshInstalled()
        added
    }

    suspend fun setDetection(pkg: String, enabled: Boolean): Boolean = withContext(Dispatchers.IO) {
        if (!enabled) {
            config.setAppEnabled(pkg, false)
            return@withContext true
        }
        val current = snapshot.value.apps[pkg] ?: return@withContext false
        val installed = appInfo.readTarget(pkg) ?: return@withContext false
        if (current.approved) {
            config.setAppEnabled(pkg, true)
        } else {
            if (!current.canDetectAutomatically ||
                !com.lighthop.app.core.rules.AutomaticSkip.supports(installed)) return@withContext false
            config.enableAutomatic(installed)
        }
        refreshInstalled()
        true
    }

    fun onServiceConnected() {
        refreshInstalled()
    }

    /**
     * The system binding ended. If the user also turned the service off in system settings, the
     * persisted master switch is cleared so a later manual re-enable never auto-resumes.
     */
    fun onServiceStopped(permissionStillEnabled: Boolean) {
        if (!permissionStillEnabled) {
            scope.launch { settings.setMasterEnabled(false) }
        }
    }

    private data class Inputs(
        val settings: AppSettings,
        val selections: List<AppPolicyEntity>,
        val rules: List<RuleEntity>,
        val manual: List<ManualAppEntity>
    )

    private fun compute(inputs: Inputs): RuntimeSnapshot {
        val catalog = baseCatalog.withManualApps(config.manualPresets(inputs.manual))
        val installed = HashMap<String, com.lighthop.app.core.model.InstalledAppInfo?>()
        for (app in catalog.apps) {
            installed[app.packageName] = appInfo.readTarget(app.packageName)
        }
        val selfHash = appInfo.selfSignatureHash()
        val selections = inputs.selections.map {
            AppSelection(
                packageName = it.packageName,
                enabled = it.enabled,
                genericConfirmed = it.genericConfirmed,
                confirmedVersionCode = it.confirmedVersionCode,
                confirmedSignatureHash = it.confirmedSignatureHash,
                automaticLauncher = it.automaticLauncher
            )
        }
        val rules = inputs.rules.map { it.toStoredRule() }
        val built = PolicyBuilder.build(0, catalog, selections, rules, installed, selfHash)
        val signature = signatureOf(built)
        val assignedVersion = synchronized(this) {
            if (signature != lastSignature) {
                lastSignature = signature
                version += 1
            }
            version
        }
        return RuntimeSnapshot(
            policy = built.policy.copy(version = assignedVersion),
            apps = built.apps,
            coverage = built.coverage,
            masterEnabled = inputs.settings.masterEnabled,
            recordingEnabled = inputs.settings.recordingEnabled,
            guideSeen = inputs.settings.guideSeenVersion >= SettingsRepository.GUIDE_VERSION,
            catalog = catalog,
            loaded = true
        )
    }

    private fun signatureOf(built: com.lighthop.app.core.policy.BuiltPolicy): String = buildString {
        append(built.policy.allowedPackages.sorted()).append('|')
        for ((pkg, activity) in built.policy.confirmedContentActivities.toSortedMap()) append(pkg).append('=').append(activity).append(';')
        for ((pkg, id) in built.policy.verifiedApps.toSortedMap()) append(pkg).append('=').append(id.versionCode).append(':').append(id.signatureHash).append(';')
        append('|')
        for (rule in built.policy.rules.sortedWith(compareBy({ it.source.priority }, { it.id }))) {
            append(rule.id).append(',').append(rule.packageName).append(',').append(rule.activity).append(',')
                .append(rule.viewId).append(',').append(rule.type.name).append(',').append(rule.regions.sorted()).append(',')
                .append(rule.timeoutMs).append(',').append(rule.source.name).append(',').append(rule.marker).append(';')
        }
    }
}
