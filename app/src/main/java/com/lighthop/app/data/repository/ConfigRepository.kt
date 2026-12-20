package com.lighthop.app.data.repository

import androidx.room.withTransaction
import com.lighthop.app.core.matcher.RuleSource
import com.lighthop.app.core.model.AppIdentity
import com.lighthop.app.core.model.ControlType
import com.lighthop.app.core.model.Region
import com.lighthop.app.core.policy.AppSelection
import com.lighthop.app.core.policy.StoredRule
import com.lighthop.app.core.rules.AppPreset
import com.lighthop.app.core.rules.BuiltinCatalog
import com.lighthop.app.core.rules.RuleDraft
import com.lighthop.app.core.time.AppClock
import com.lighthop.app.data.local.AppPolicyDao
import com.lighthop.app.data.local.AppPolicyEntity
import com.lighthop.app.data.local.LightHopDatabase
import com.lighthop.app.data.local.ManualAppDao
import com.lighthop.app.data.local.ManualAppEntity
import com.lighthop.app.data.local.RuleDao
import com.lighthop.app.data.local.RuleEntity
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

sealed interface SaveRuleResult {
    data object Saved : SaveRuleResult
    data class Rejected(val message: String) : SaveRuleResult
}

sealed interface ImportCommitResult {
    data object Imported : ImportCommitResult
    data class Rejected(val message: String) : ImportCommitResult
}

sealed interface RuleToggleResult {
    data object Changed : RuleToggleResult
    data class Refused(val message: String) : RuleToggleResult
}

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
            confirmedSignatureHash = it.confirmedSignatureHash
        )
    }

    suspend fun getStoredRules(): List<StoredRule> = ruleDao.getAll().map { it.toStoredRule() }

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

    suspend fun setRuleEnabled(
        id: String,
        enabled: Boolean,
        isRuleAuthorized: (RuleEntity) -> Boolean
    ): RuleToggleResult {
        val row = ruleDao.get(id) ?: return RuleToggleResult.Refused("规则不存在")
        if (enabled) {
            if (!isRuleAuthorized(row)) {
                return RuleToggleResult.Refused("这条规则超出当前确认范围，请核对目标应用和启动页")
            }
        }
        ruleDao.setEnabled(id, enabled)
        return RuleToggleResult.Changed
    }

    /**
     * Creates or edits a custom rule. Saving always leaves the rule disabled; editing a built-in
     * or confirmed-generic rule is refused. Returning without calling this method changes nothing.
     */
    suspend fun saveCustomRule(draft: RuleDraft, editingId: String?): SaveRuleResult {
        val entity = RuleEntity(
            id = draft.id,
            packageName = draft.packageName,
            name = draft.name,
            source = RuleSource.CUSTOM.name,
            enabled = false,
            activity = draft.activity,
            viewId = draft.viewId,
            controlType = draft.type.name,
            regions = encodeRegions(draft.regions),
            timeoutMs = draft.timeoutMs,
            formatVersion = 1,
            createdAtMs = clock.wallMs()
        )
        return try {
            db.withTransaction {
                if (editingId == null) {
                    if (ruleDao.get(draft.id) != null) throw IllegalStateException("规则 ID 已存在")
                    ruleDao.insert(entity)
                } else {
                    val existing = ruleDao.get(editingId) ?: throw IllegalStateException("规则不存在或已删除")
                    if (existing.source != RuleSource.CUSTOM.name) {
                        throw IllegalStateException("内置或已确认的规则不可改写")
                    }
                    ruleDao.update(entity.copy(enabled = false, createdAtMs = existing.createdAtMs))
                }
            }
            SaveRuleResult.Saved
        } catch (e: IllegalStateException) {
            SaveRuleResult.Rejected(e.message ?: "保存失败")
        } catch (_: Exception) {
            SaveRuleResult.Rejected("保存失败，原配置未改变")
        }
    }

    suspend fun deleteCustomRule(id: String): Boolean = try {
        db.withTransaction {
            val existing = ruleDao.get(id) ?: return@withTransaction false
            if (existing.source != RuleSource.CUSTOM.name) return@withTransaction false
            ruleDao.deleteById(id) > 0
        }
    } catch (_: Exception) {
        false
    }

    /** Inserts the whole validated batch disabled; any conflict rejects the entire batch. */
    suspend fun importRules(rules: List<RuleDraft>): ImportCommitResult {
        if (rules.isEmpty()) return ImportCommitResult.Rejected("没有可导入的规则")
        val now = clock.wallMs()
        val entities = rules.map { draft ->
            RuleEntity(
                id = draft.id,
                packageName = draft.packageName,
                name = draft.name,
                source = RuleSource.CUSTOM.name,
                enabled = false,
                activity = draft.activity,
                viewId = draft.viewId,
                controlType = draft.type.name,
                regions = encodeRegions(draft.regions),
                timeoutMs = draft.timeoutMs,
                formatVersion = 1,
                createdAtMs = now
            )
        }
        return try {
            db.withTransaction {
                for (entity in entities) {
                    if (ruleDao.get(entity.id) != null) throw IllegalStateException("规则 ID 已存在：${entity.id}")
                }
                ruleDao.insertAll(entities)
            }
            ImportCommitResult.Imported
        } catch (e: IllegalStateException) {
            ImportCommitResult.Rejected(e.message ?: "导入失败")
        } catch (_: Exception) {
            ImportCommitResult.Rejected("导入失败，原配置未改变")
        }
    }

    /**
     * Persists a preview-confirmed generic rule bound to the installed identity. The rule is
     * saved disabled, and the user must explicitly enable both the rule and app.
     */
    suspend fun confirmGeneric(
        packageName: String,
        activityRaw: String,
        candidateViewId: String,
        candidateClassName: String,
        identity: AppIdentity
    ): Boolean {
        val type = ControlType.entries.firstOrNull { it.className == candidateClassName } ?: return false
        if (!candidateViewId.startsWith("$packageName:id/")) return false
        return try {
            db.withTransaction {
                // A new confirmation replaces the old target, including after an identity change.
                val previous = ruleDao.getAll().filter { it.packageName == packageName }
                for (row in previous) {
                    when (row.source) {
                        RuleSource.CONFIRMED_GENERIC.name -> ruleDao.deleteById(row.id)
                        RuleSource.CUSTOM.name -> ruleDao.setEnabled(row.id, false)
                    }
                }
                val base = "generic_" + packageName.map { ch ->
                    if (ch.isLetterOrDigit()) ch.toString().lowercase(Locale.ROOT) else "_"
                }.joinToString("").take(30)
                var id = base
                var suffix = 1
                while (ruleDao.get(id) != null) {
                    suffix += 1
                    id = "${base.take(40)}_$suffix"
                }
                val now = clock.wallMs()
                ruleDao.insert(
                    RuleEntity(
                        id = id,
                        packageName = packageName,
                        name = "通用识别",
                        source = RuleSource.CONFIRMED_GENERIC.name,
                        enabled = false,
                        activity = activityRaw,
                        viewId = candidateViewId,
                        controlType = type.name,
                        regions = encodeRegions(setOf(Region.ANY)),
                        timeoutMs = 5000,
                        formatVersion = GENERIC_APPROVAL_FORMAT,
                        createdAtMs = now
                    )
                )
                val existing = policyDao.get(packageName)
                policyDao.upsert(
                    (existing ?: AppPolicyEntity(packageName = packageName)).copy(
                        enabled = false,
                        genericConfirmed = true,
                        confirmedVersionCode = identity.versionCode,
                        confirmedSignatureHash = identity.signatureHash,
                        updatedAtMs = now
                    )
                )
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Old confirmations could enable automation implicitly. Require explicit approval again. */
    suspend fun revokeLegacyGenericApprovals() {
        db.withTransaction {
            val legacy = ruleDao.getAll().filter {
                it.source == RuleSource.CONFIRMED_GENERIC.name && it.formatVersion < GENERIC_APPROVAL_FORMAT
            }
            for (packageName in legacy.map { it.packageName }.toSet()) {
                val selection = policyDao.get(packageName) ?: continue
                policyDao.upsert(selection.copy(
                    enabled = false,
                    genericConfirmed = false,
                    confirmedVersionCode = null,
                    confirmedSignatureHash = null
                ))
            }
            legacy.forEach { rule ->
                ruleDao.update(rule.copy(enabled = false, formatVersion = GENERIC_APPROVAL_FORMAT))
            }
        }
    }

    suspend fun addManualApp(packageName: String, rawName: String): AddTargetResult {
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
                AddTargetResult.Added
            }
        } catch (_: Exception) {
            AddTargetResult.Rejected("未能添加，请重试")
        }
    }

    companion object {
        private const val GENERIC_APPROVAL_FORMAT = 2
        private val PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

        fun encodeRegions(regions: Set<Region>): String =
            if (regions.isEmpty() || Region.ANY in regions) Region.ANY.name
            else Region.entries.filter { it in regions }.joinToString(",") { it.name }

        fun decodeRegions(raw: String): Set<Region> {
            if (raw == Region.ANY.name || raw.isBlank()) return setOf(Region.ANY)
            val parsed = raw.split(',').mapNotNull { name -> Region.entries.firstOrNull { it.name == name && it != Region.ANY } }
            return if (parsed.isEmpty()) setOf(Region.ANY) else parsed.toSet()
        }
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

internal fun RuleEntity.toStoredRule(): StoredRule = StoredRule(
    id = id,
    packageName = packageName,
    name = name,
    enabled = enabled,
    source = RuleSource.entries.firstOrNull { it.name == source } ?: RuleSource.CUSTOM,
    activity = activity,
    viewId = viewId,
    type = ControlType.entries.firstOrNull { it.name == controlType } ?: ControlType.BUTTON,
    regions = ConfigRepository.decodeRegions(regions),
    timeoutMs = timeoutMs
)
