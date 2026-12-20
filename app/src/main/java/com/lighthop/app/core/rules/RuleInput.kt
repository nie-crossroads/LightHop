package com.lighthop.app.core.rules

import com.lighthop.app.core.matcher.CompiledRule
import com.lighthop.app.core.matcher.RuleSource
import com.lighthop.app.core.matcher.resolveActivityName
import com.lighthop.app.core.model.ControlType
import com.lighthop.app.core.model.Region
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/** User-editable rule draft shared by the editor, JSON import and the repository. */
data class RuleDraft(
    val id: String,
    val packageName: String,
    val name: String,
    val activity: String,
    val viewId: String,
    val type: ControlType,
    val regions: Set<Region>,
    val timeoutMs: Int,
    val enabled: Boolean = false
)

fun Region.label(): String = when (this) {
    Region.ANY -> "不限位置"
    Region.TOP_LEFT -> "左上角"
    Region.TOP_RIGHT -> "右上角"
    Region.LEFT_LOW -> "左侧靠下"
    Region.RIGHT_LOW -> "右下角"
}

fun regionSummary(regions: Set<Region>): String = when {
    regions.isEmpty() || Region.ANY in regions -> "不限位置"
    regions.size == 1 -> regions.first().label()
    else -> "已选 ${regions.size} 个区域"
}

fun RuleDraft.toCompiledRule(source: RuleSource, marker: com.lighthop.app.core.matcher.PageMarker? = null): CompiledRule =
    CompiledRule(
        id = id,
        packageName = packageName,
        activity = resolveActivityName(packageName, activity),
        viewId = viewId,
        type = type,
        regions = regions,
        timeoutMs = timeoutMs,
        source = source,
        enabled = enabled,
        marker = marker
    )

sealed interface RuleValidation {
    data class Valid(val draft: RuleDraft) : RuleValidation
    data class Invalid(val message: String) : RuleValidation
}

data class ImportPreview(
    val ruleCount: Int,
    val appNames: List<String>,
    val rules: List<RuleDraft>
)

sealed interface ImportResult {
    data class Ready(val preview: ImportPreview) : ImportResult
    data class Rejected(val message: String) : ImportResult
}

/**
 * Fixed rule protocol v1. Only these fields and these actions exist; legacy text rules,
 * description fields, scripts or arbitrary targets are rejected as a whole batch.
 */
object RuleInputValidator {
    const val MAX_JSON_BYTES = 65_536
    const val MAX_RULES_PER_IMPORT = 50
    val TIMEOUTS_MS = setOf(3000, 5000, 8000)
    val ALLOWED_TYPES = setOf(ControlType.BUTTON, ControlType.IMAGE_BUTTON, ControlType.TEXT_VIEW)
    val NAMED_REGIONS = listOf(Region.TOP_LEFT, Region.TOP_RIGHT, Region.LEFT_LOW, Region.RIGHT_LOW)

    private val ID = Regex("^[A-Za-z0-9_]{1,48}$")
    private val ACTIVITY = Regex("^\\.[A-Za-z][A-Za-z0-9_.$]*$")
    private val RES_NAME = Regex("^[a-z][a-z0-9_]*$")
    private val ROOT_KEYS = setOf("version", "rules")
    private val RULE_KEYS = setOf("id", "packageName", "name", "enabled", "activity", "match", "timeoutMs", "action")
    private val MATCH_KEYS = setOf("viewId", "type", "region")

    /** Validates one editor draft. Never calls any click or grants authorization. */
    fun validateDraft(draft: RuleDraft, allowedPackages: Set<String>): RuleValidation {
        if (!ID.matches(draft.id)) return RuleValidation.Invalid("规则 ID 只能包含 1–48 位字母、数字或下划线")
        if (draft.packageName.isEmpty()) return RuleValidation.Invalid("请选择目标应用")
        if (draft.packageName !in allowedPackages) {
            return RuleValidation.Invalid("目标应用未在轻跃中确认，请先在应用管理中预览并确认")
        }
        val name = normalizeName(draft.name)
        if (name == null) return RuleValidation.Invalid("规则名称需为 1–24 个字符")
        if (!ACTIVITY.matches(draft.activity) || draft.activity.length > 120) {
            return RuleValidation.Invalid("启动页需为以点开头的相对类名（例如 .SplashActivity），最多 120 字符")
        }
        val viewIdError = viewIdError(draft.packageName, draft.viewId)
        if (viewIdError != null) return RuleValidation.Invalid(viewIdError)
        if (draft.type !in ALLOWED_TYPES) return RuleValidation.Invalid("控件类型仅支持 Button、ImageButton、TextView")
        if (!validRegions(draft.regions)) {
            return RuleValidation.Invalid("位置仅支持不限位置（ANY）或 1–4 个不重复区域，不能混用 ANY")
        }
        if (draft.timeoutMs !in TIMEOUTS_MS) return RuleValidation.Invalid("检测时长仅支持 3000、5000 或 8000 毫秒")
        return RuleValidation.Valid(draft.copy(name = name, enabled = false))
    }

    /**
     * Parses a user-pasted rules document. The import is always disabled (enabled=false) and
     * nothing is written here; [existingIds] must contain every built-in, custom and confirmed
     * rule id already present so duplicates reject the whole batch.
     */
    fun parseImport(
        raw: String,
        allowedPackages: Set<String>,
        existingIds: Set<String>,
        displayNames: Map<String, String> = emptyMap()
    ): ImportResult {
        if (raw.toByteArray(Charsets.UTF_8).size > MAX_JSON_BYTES) {
            return ImportResult.Rejected("输入不能超过 64 KiB")
        }
        val root: JsonElement = try {
            Json.parseToJsonElement(raw)
        } catch (_: Exception) {
            return ImportResult.Rejected("JSON 格式有误")
        }
        val obj = root as? JsonObject ?: return ImportResult.Rejected("根对象必须包含 version 与 rules")
        unknownKeys(obj, ROOT_KEYS)?.let { return ImportResult.Rejected("不支持的字段：$it") }
        val version = (obj["version"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
        if (version != 1) return ImportResult.Rejected("仅支持版本 1 的规则文件")
        val rulesArr = obj["rules"] as? JsonArray
            ?: return ImportResult.Rejected("rules 必须为数组")
        if (rulesArr.size !in 1..MAX_RULES_PER_IMPORT) {
            return ImportResult.Rejected("每次导入需包含 1–50 条规则")
        }
        val seen = existingIds.toMutableSet()
        val drafts = ArrayList<RuleDraft>(rulesArr.size)
        for ((index, element) in rulesArr.withIndex()) {
            val label = "第 ${index + 1} 条规则"
            val ruleObj = element as? JsonObject
                ?: return ImportResult.Rejected("$label 必须为对象")
            unknownKeys(ruleObj, RULE_KEYS)?.let {
                return ImportResult.Rejected("$label 包含不支持的字段：$it（仅允许固定字段，禁止文字或脚本）")
            }
            val missing = RULE_KEYS.firstOrNull { it !in ruleObj.keys }
            if (missing != null) return ImportResult.Rejected("$label 缺少必填字段：$missing")

            val id = ruleObj.string("id")
                ?: return ImportResult.Rejected("$label 的 id 必须为字符串")
            if (!ID.matches(id)) return ImportResult.Rejected("$label 的 id 只能包含 1–48 位字母、数字或下划线")

            val enabled = (ruleObj["enabled"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
                ?: return ImportResult.Rejected("$label 的 enabled 必须为布尔值")

            val packageName = ruleObj.string("packageName")
                ?: return ImportResult.Rejected("$label 的 packageName 必须为字符串")
            if (packageName !in allowedPackages) {
                return ImportResult.Rejected("$label 的目标应用未在轻跃中确认，整批未导入")
            }

            val rawName = ruleObj.string("name") ?: return ImportResult.Rejected("$label 的 name 必须为字符串")
            val name = normalizeName(rawName) ?: return ImportResult.Rejected("$label 的名称需为 1–24 个字符")

            val activity = ruleObj.string("activity") ?: return ImportResult.Rejected("$label 的 activity 必须为字符串")
            if (!ACTIVITY.matches(activity) || activity.length > 120) {
                return ImportResult.Rejected("$label 的启动页需为以点开头的相对类名，最多 120 字符")
            }

            val match = ruleObj["match"] as? JsonObject ?: return ImportResult.Rejected("$label 的 match 必须为对象")
            unknownKeys(match, MATCH_KEYS)?.let {
                return ImportResult.Rejected("$label 的 match 包含不支持的字段：$it")
            }
            val missingMatch = MATCH_KEYS.firstOrNull { it !in match.keys }
            if (missingMatch != null) return ImportResult.Rejected("$label 的 match 缺少必填字段：$missingMatch")

            val viewId = match.string("viewId") ?: return ImportResult.Rejected("$label 的 viewId 必须为字符串")
            viewIdError(packageName, viewId)?.let { return ImportResult.Rejected("$label 的$it") }

            val typeName = match.string("type") ?: return ImportResult.Rejected("$label 的控件类型必须为字符串")
            val type = ALLOWED_TYPES.firstOrNull { it.className == "android.widget.${typeName}" || it.name == typeName }
                ?: return ImportResult.Rejected("$label 的控件类型仅支持 Button、ImageButton、TextView")

            val regions = parseRegions(match["region"])
                ?: return ImportResult.Rejected("$label 的位置仅支持 ANY、单个区域或 1–4 个不重复区域，不能混用 ANY")

            val timeoutMs = (ruleObj["timeoutMs"] as? JsonPrimitive)
                ?.takeIf { !it.isString }?.intOrNull
                ?: return ImportResult.Rejected("$label 的 timeoutMs 必须为数字")
            if (timeoutMs !in TIMEOUTS_MS) return ImportResult.Rejected("$label 的检测时长仅支持 3000、5000 或 8000 毫秒")

            val action = ruleObj.string("action") ?: return ImportResult.Rejected("$label 的 action 必须为字符串")
            if (action != "CLICK") return ImportResult.Rejected("$label 的动作仅支持 CLICK，禁止脚本、手势或其他操作")

            if (!seen.add(id)) return ImportResult.Rejected("发现重复规则 ID：$id，整批未导入")

            // `enabled` must be present and boolean, but imports always arrive disabled.
            @Suppress("UNUSED_VARIABLE")
            val declaredEnabled = enabled
            drafts += RuleDraft(
                id = id,
                packageName = packageName,
                name = name,
                activity = activity,
                viewId = viewId,
                type = type,
                regions = regions,
                timeoutMs = timeoutMs,
                enabled = false
            )
        }
        val appNames = drafts.map { it.packageName }.distinct().map { displayNames[it] ?: it }
        return ImportResult.Ready(ImportPreview(ruleCount = drafts.size, appNames = appNames, rules = drafts))
    }

    fun validRegions(regions: Set<Region>): Boolean {
        if (regions.isEmpty()) return false
        if (Region.ANY in regions) return regions.size == 1
        return regions.size <= 4 && regions.all { it in NAMED_REGIONS }
    }

    fun parseRegions(element: JsonElement?): Set<Region>? {
        if (element == null || element !is JsonPrimitive || !element.isString) {
            if (element is JsonArray) {
                if (element.isEmpty() || element.size > 4) return null
                val regions = LinkedHashSet<Region>()
                for (item in element) {
                    val name = (item as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
                    if (name == Region.ANY.name) return null
                    val region = NAMED_REGIONS.firstOrNull { it.name == name } ?: return null
                    if (!regions.add(region)) return null
                }
                return regions
            }
            return null
        }
        val name = element.content
        if (name == Region.ANY.name) return setOf(Region.ANY)
        val single = NAMED_REGIONS.firstOrNull { it.name == name } ?: return null
        return setOf(single)
    }

    private fun JsonObject.string(key: String): String? {
        val p = this[key] as? JsonPrimitive ?: return null
        return if (p.isString) p.content else null
    }

    private fun unknownKeys(obj: JsonObject, allowed: Set<String>): String? =
        obj.keys.firstOrNull { it !in allowed }

    private fun normalizeName(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.length !in 1..24) return null
        if (trimmed.any { it.code < 0x20 || it.code == 0x7F }) return null
        return trimmed
    }

    private fun viewIdError(packageName: String, viewId: String): String? {
        if (viewId.length > 100) return "控件 ID 最多 100 字符"
        val prefix = "$packageName:id/"
        if (!viewId.startsWith(prefix)) return "控件 ID 必须是同包资源 ID（$prefix…）"
        val resName = viewId.removePrefix(prefix)
        if (resName.contains(':') || !RES_NAME.matches(resName)) {
            return "控件 ID 的资源名只能包含小写字母、数字与下划线，并以小写字母开头"
        }
        return null
    }
}
