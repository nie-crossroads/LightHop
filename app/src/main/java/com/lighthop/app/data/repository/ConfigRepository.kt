package com.lighthop.app.data.repository

import androidx.room.withTransaction
import com.lighthop.app.core.matcher.RuleSource
import com.lighthop.app.core.model.Region
import com.lighthop.app.core.policy.AppSelection
import com.lighthop.app.core.policy.StoredRule
import com.lighthop.app.core.rules.AppPreset
import com.lighthop.app.core.rules.BuiltinCatalog
import com.lighthop.app.core.time.AppClock
import com.lighthop.app.data.local.AppPolicyDao
import com.lighthop.app.data.local.AppPolicyEntity
import com.lighthop.app.data.local.LightHopDatabase
import com.lighthop.app.data.local.ManualAppDao
import com.lighthop.app.data.local.ManualAppEntity
import com.lighthop.app.data.local.RuleDao
import com.lighthop.app.data.local.RuleEntity
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

sealed interface AddTargetResult {
    data object Added : AddTargetResult
    data class Rejected(val message: String) : AddTargetResult
}

/**
 * Persistence boundary for app selections, rule rows and user-specified target apps.
 * All writes are transactional; editing or importing never widens what the user confirmed.
 */
@Singleton
class ConfigRepository @Inject constructor(
    private val db: LightHopDatabase,
    private val policyDao: AppPolicyDao,
    private val ruleDao: RuleDao,
    private val manualDao: ManualAppDao,
    private val catalog: BuiltinCatalog,
    private val clock: AppClock
) {
    val rulesFlow: Flow<List<RuleEntity>> = ruleDao.observeAll()
    val selectionsFlow: Flow<List<AppPolicyEntity>> = policyDao.observeAll()
    val manualAppsFlow: Flow<List<ManualAppEntity>> = manualDao.observeAll()

    /** Seeds missing built-in rule rows and refreshes their definition while preserving enable state. */
    suspend fun seedBuiltinRules() {
        db.withTransaction {
            for (spec in catalog.rules) {
                val existing = ruleDao.get(spec.id)
                val created = RuleEntity(
                    id = spec.id,
                    packageName = spec.packageName,
                    name = spec.name,
                    source = RuleSource.BUILTIN.name,
                    enabled = true,
                    activity = spec.activity,
                    viewId = spec.viewId,
                    controlType = spec.type.name,
                    regions = encodeRegions(spec.regions),
                    timeoutMs = spec.timeoutMs,
                    formatVersion = 1,
                    createdAtMs = clock.wallMs()
                )
                when {
                    existing == null -> ruleDao.insert(created)
                    existing.source == RuleSource.BUILTIN.name -> ruleDao.update(
                        created.copy(enabled = existing.enabled, createdAtMs = existing.createdAtMs)
                    )
                }
            }
        }
    }

    suspend fun getSelections(): List<AppSelection> = policyDao.getAll().map {
        AppSelection(
            packageName = it.packageName,
            enabled = it.enabled,
            genericConfirmed = it.genericConfirmed,
            confirmedVersionCode = it.confirmedVersionCode,
            confirmedSignatureHash = it.confirmedSignatureHash,
            automaticLauncher = it.automaticLauncher
        )
    }

    suspend fun getStoredRules(): List<StoredRule> = ruleDao.getAll().filter { it.source == RuleSource.BUILTIN.name }.map { it.toStoredRule() }

    suspend fun setAppEnabled(packageName: String, enabled: Boolean) {
        db.withTransaction {
            val existing = policyDao.get(packageName)
            val row = (existing ?: AppPolicyEntity(packageName = packageName)).copy(
                enabled = enabled,
                updatedAtMs = clock.wallMs()
            )
            policyDao.upsert(row)
        }
    }

    /** A direct switch-on binds this installation and entry point, never an observed node. */
    suspend fun enableAutomatic(info: com.lighthop.app.core.model.InstalledAppInfo) {
        require(com.lighthop.app.core.rules.AutomaticSkip.supports(info))
        db.withTransaction {
            policyDao.upsert(AppPolicyEntity(
                packageName = info.packageName, enabled = true,
                confirmedVersionCode = info.versionCode, confirmedSignatureHash = info.signatureHash,
                automaticLauncher = info.launcher, updatedAtMs = clock.wallMs()
            ))
        }
    }

    /** Old confirmations could enable automation implicitly. Require explicit approval again. */
    suspend fun revokeLegacyGenericApprovals() {
        db.withTransaction {
            for (selection in policyDao.getAll()) {
                if (!selection.genericConfirmed || selection.automaticLauncher != null) continue
                policyDao.upsert(selection.copy(
                    enabled = false,
                    genericConfirmed = false,
                    confirmedVersionCode = null,
                    confirmedSignatureHash = null
                ))
            }
            ruleDao.getAll().filter { it.source == "CONFIRMED_GENERIC" && it.enabled }.forEach { rule ->
                ruleDao.update(rule.copy(enabled = false))
            }
        }
    }

    suspend fun addManualApp(packageName: String, rawName: String, activate: com.lighthop.app.core.model.InstalledAppInfo? = null): AddTargetResult {
        val trimmedName = rawName.trim()
        if (trimmedName.length !in 1..24) return AddTargetResult.Rejected("应用名称需为 1–24 个字符")
        if (packageName.length > 100 || !PACKAGE_NAME.matches(packageName)) {
            return AddTargetResult.Rejected("包名格式有误，例如 com.example.app")
        }
        if (catalog.apps.any { it.packageName == packageName }) {
            return AddTargetResult.Rejected("该应用已在列表中")
        }
        return try {
            db.withTransaction {
                if (manualDao.getAll().any { it.packageName == packageName }) {
                    return@withTransaction AddTargetResult.Rejected("该应用已在列表中")
                }
                manualDao.insert(ManualAppEntity(packageName, trimmedName, clock.wallMs()))
                if (activate != null) {
                    require(activate.packageName == packageName)
                    enableAutomatic(activate)
                }
                AddTargetResult.Added
            }
        } catch (_: Exception) {
            AddTargetResult.Rejected("未能添加，请重试")
        }
    }

    companion object {
        private val PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

        fun encodeRegions(regions: Set<Region>): String =
            if (regions.isEmpty() || Region.ANY in regions) Region.ANY.name
            else Region.entries.filter { it in regions }.joinToString(",") { it.name }

    }

    fun manualPresets(rows: List<ManualAppEntity>): List<AppPreset> = rows.map { row ->
        AppPreset(
            id = "manual_${row.packageName.replace(Regex("[^A-Za-z0-9]"), "_")}",
            name = row.name,
            packageName = row.packageName,
            monogram = row.name.take(1),
            colorHex = "#FF9D72"
        )
    }
}

internal fun RuleEntity.toStoredRule() = StoredRule(id, packageName, enabled)
