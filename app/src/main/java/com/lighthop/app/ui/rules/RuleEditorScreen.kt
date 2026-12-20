@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.lighthop.app.ui.rules

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.LaunchedEffect
import com.lighthop.app.data.repository.RuntimeSnapshot
import com.lighthop.app.ui.apps.InstalledAppDialog
import com.lighthop.app.ui.components.PreviewDialog

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lighthop.app.core.matcher.RuleSource
import com.lighthop.app.core.model.ControlType
import com.lighthop.app.core.model.Region
import com.lighthop.app.core.rules.RuleDraft
import com.lighthop.app.core.rules.RuleInputValidator
import com.lighthop.app.core.rules.RuleSimulator
import com.lighthop.app.core.rules.RuleValidation
import com.lighthop.app.core.rules.label
import com.lighthop.app.core.rules.regionSummary
import com.lighthop.app.data.repository.SaveRuleResult
import com.lighthop.app.ui.AppViewModel
import com.lighthop.app.ui.components.ChoiceRow
import com.lighthop.app.ui.components.ConfirmDialog
import com.lighthop.app.ui.components.DialogBody
import com.lighthop.app.ui.components.DialogTitle
import com.lighthop.app.ui.components.FieldLabel
import com.lighthop.app.ui.components.LhChip
import com.lighthop.app.ui.components.LhDialog
import com.lighthop.app.ui.components.LhField
import com.lighthop.app.ui.components.LhTopBar
import com.lighthop.app.ui.components.NoticeBanner
import com.lighthop.app.ui.components.PrimaryButton
import com.lighthop.app.ui.components.SecondaryButton
import com.lighthop.app.ui.components.SectionHeader
import com.lighthop.app.ui.regionSet
import com.lighthop.app.ui.theme.LightHopPalette
import com.lighthop.app.ui.typeLabel

private data class RuleTarget(
    val activity: String,
    val viewId: String,
    val type: ControlType,
    val regions: Set<Region>,
    val timeoutMs: Int
)

private fun RuntimeSnapshot.verifiedTarget(pkg: String): RuleTarget? {
    val info = apps[pkg] ?: return null
    info.customRuleScope?.confirmedRule?.let {
        return RuleTarget(it.activity, it.viewId, it.type, it.regions, it.timeoutMs)
    }
    return catalog.rules.singleOrNull {
        it.packageName == pkg && it.id in info.authorizedRuleIds && it.samples.isNotEmpty()
    }?.let { RuleTarget(it.activity, it.viewId, it.type, it.regions, it.timeoutMs) }
}

private data class DraftSnapshot(
    val packageName: String,
    val name: String,
    val activity: String,
    val typeName: String,
    val regionsCsv: String,
    val viewId: String,
    val timeoutMs: Int
)

private fun encodeRegionsCsv(regions: Set<Region>): String =
    if (Region.ANY in regions) Region.ANY.name else Region.entries.filter { it in regions }.joinToString(",") { it.name }

private fun decodeRegionsCsv(raw: String): Set<Region> {
    if (raw == Region.ANY.name || raw.isBlank()) return setOf(Region.ANY)
    val parsed = raw.split(',').mapNotNull { name -> Region.entries.firstOrNull { it.name == name && it != Region.ANY } }
    return if (parsed.isEmpty()) setOf(Region.ANY) else parsed.toSet()
}

@Composable
fun RuleEditorRoute(
    vm: AppViewModel,
    ruleId: String?,
    packageNameArg: String?,
    onBack: () -> Unit
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val rules by vm.rules.collectAsStateWithLifecycle()

    val trimmedRuleId = ruleId?.takeIf { it.isNotBlank() }
    val entity = trimmedRuleId?.let { id -> rules.firstOrNull { it.id == id } }
    val spec = if (trimmedRuleId != null && entity == null) {
        snapshot.catalog.rules.firstOrNull { it.id == trimmedRuleId }
    } else {
        null
    }

    if (trimmedRuleId != null && entity == null && spec == null) {
        if (rules.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightHopPalette.Background)
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                LhTopBar(title = "规则", onBack = onBack)
                NoticeBanner(
                    text = "正在读取规则…",
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightHopPalette.Background)
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                LhTopBar(title = "规则", onBack = onBack)
                NoticeBanner(
                    text = "此规则已删除，请返回规则列表。",
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                )
            }
        }
        return
    }

    if (!snapshot.loaded) {
        NoticeBanner("正在读取应用信息…")
        return
    }
    val initialPkg = entity?.packageName
        ?: spec?.packageName
        ?: packageNameArg?.takeIf { it.isNotBlank() && snapshot.apps.containsKey(it) }
        ?: snapshot.apps.values.firstOrNull { it.approval != null }?.preset?.packageName
        ?: ""
    val initialTarget = snapshot.verifiedTarget(initialPkg)
    val initialName = entity?.name ?: spec?.name ?: ""
    val initialActivity = entity?.activity ?: spec?.activity ?: initialTarget?.activity.orEmpty()
    val initialType = entity?.controlType?.let { name -> ControlType.entries.firstOrNull { it.name == name } }
        ?: spec?.type ?: initialTarget?.type
        ?: ControlType.BUTTON
    val initialRegions = entity?.regionSet() ?: spec?.regions ?: initialTarget?.regions ?: setOf(Region.ANY)
    val initialViewId = entity?.viewId ?: spec?.viewId ?: initialTarget?.viewId.orEmpty()
    val initialTimeout = entity?.timeoutMs ?: spec?.timeoutMs ?: initialTarget?.timeoutMs ?: 5000
    val locked = (entity != null && entity.source != RuleSource.CUSTOM.name) || (entity == null && spec != null)
    val editing = entity != null || spec != null

    val newId = rememberSaveable { if (editing) "" else vm.nextRuleId() }
    val initialCsv = encodeRegionsCsv(initialRegions)

    var packageName by rememberSaveable { mutableStateOf(initialPkg) }
    var name by rememberSaveable { mutableStateOf(initialName) }
    var activity by rememberSaveable { mutableStateOf(initialActivity) }
    var typeName by rememberSaveable { mutableStateOf(initialType.name) }
    var regionsCsv by rememberSaveable { mutableStateOf(initialCsv) }
    var viewId by rememberSaveable { mutableStateOf(initialViewId) }
    var timeoutMs by rememberSaveable { mutableIntStateOf(initialTimeout) }

    val initialSnapshot = remember(trimmedRuleId, entity?.id, spec?.id) {
        DraftSnapshot(initialPkg, initialName, initialActivity, initialType.name, initialCsv, initialViewId, initialTimeout)
    }
    val currentSnapshot = DraftSnapshot(packageName, name, activity, typeName, regionsCsv, viewId, timeoutMs)
    var saved by remember { mutableStateOf(false) }
    val dirty = !locked && !saved && currentSnapshot != initialSnapshot

    var error by remember { mutableStateOf<String?>(null) }
    var showLocations by remember { mutableStateOf(false) }
    var showTest by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var showLeave by remember { mutableStateOf(false) }
    var showAppPicker by rememberSaveable { mutableStateOf(false) }
    var showInstalled by rememberSaveable { mutableStateOf(false) }
    var showPreview by rememberSaveable { mutableStateOf(false) }
    var advanced by rememberSaveable { mutableStateOf(locked) }
    var awaitingConfirmation by rememberSaveable { mutableStateOf(false) }
    var detected by rememberSaveable { mutableStateOf(false) }
    val info = snapshot.apps[packageName]
    val suggestion = snapshot.verifiedTarget(packageName)

    fun applyTarget(target: RuleTarget?) {
        activity = target?.activity.orEmpty()
        viewId = target?.viewId.orEmpty()
        typeName = (target?.type ?: ControlType.BUTTON).name
        regionsCsv = encodeRegionsCsv(target?.regions ?: setOf(Region.ANY))
        timeoutMs = target?.timeoutMs ?: 5000
        detected = false
        error = null
    }

    fun selectApp(pkg: String) {
        if (packageName != pkg) {
            packageName = pkg
            awaitingConfirmation = false
            applyTarget(snapshot.verifiedTarget(pkg))
        }
        showAppPicker = false
        showInstalled = false
    }

    LaunchedEffect(awaitingConfirmation, suggestion) {
        if (awaitingConfirmation && suggestion != null) {
            applyTarget(suggestion)
            awaitingConfirmation = false
        }
    }
    var scenarioKey by rememberSaveable { mutableStateOf("TOP_RIGHT") }

    fun buildDraft(): RuleDraft = RuleDraft(
        id = entity?.id ?: spec?.id ?: newId,
        packageName = packageName,
        name = name.trim(),
        activity = activity.trim(),
        viewId = viewId.trim(),
        type = ControlType.entries.firstOrNull { it.name == typeName } ?: ControlType.BUTTON,
        regions = decodeRegionsCsv(regionsCsv),
        timeoutMs = timeoutMs
    )

    val requestBack: () -> Unit = {
        if (dirty) showLeave = true else onBack()
    }
    BackHandler(enabled = dirty && !showLeave && !showTest && !showLocations && !showDelete && !showAppPicker) {
        showLeave = true
    }

    val regions = decodeRegionsCsv(regionsCsv)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LightHopPalette.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        LhTopBar(
            title = when {
                locked && entity?.source == RuleSource.CONFIRMED_GENERIC.name -> "通用识别规则"
                locked -> "内置规则"
                entity != null -> "编辑规则"
                else -> "新增规则"
            },
            onBack = requestBack,
            actions = {
                if (entity != null && entity.source == RuleSource.CUSTOM.name) {
                    IconButton(onClick = { showDelete = true }) {
                        Icon(Icons.Filled.Delete, contentDescription = "删除规则", tint = LightHopPalette.Muted)
                    }
                }
            }
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(6.dp))

            if (locked) {
                NoticeBanner(
                    text = "此规则为只读定义，不能在此改写或删除；可在规则管理中启停。",
                    modifier = Modifier.padding(bottom = 12.dp)
                )
            }

            FieldLabel("目标应用")
            val appLabel = if (packageName.isBlank()) "请选择应用" else snapshot.catalog.displayName(packageName)
            SelectorField(
                text = appLabel,
                enabled = !locked,
                onClick = { showAppPicker = true }
            )
            Spacer(Modifier.height(12.dp))

            FieldLabel("规则名称")
            LhField(
                value = name,
                onValueChange = { name = it; error = null },
                placeholder = "最多 24 个字符",
                enabled = !locked,
                testTag = "rule_name"
            )
            Spacer(Modifier.height(12.dp))

            FieldLabel("跳过按钮")
            val guidance = when {
                packageName.isBlank() -> "请先选择目标应用。"
                info?.installed == false -> "当前找不到此应用，请确认安装状态。"
                info?.approved != true -> "先只读检测并确认通用规则，再为这款应用补充自定义规则。"
                viewId.isBlank() -> "请检测跳过按钮。只在找到唯一目标时填入。"
                detected -> "已从启动页检测到跳过按钮。"
                !editing && suggestion?.viewId == viewId && suggestion.activity == activity &&
                    suggestion.type.name == typeName -> "已从验证过的规则填入跳过按钮。"
                else -> "已设置跳过按钮，可在高级设置中核对。"
            }
            Text(guidance, color = LightHopPalette.Muted, fontSize = 13.sp, lineHeight = 20.sp)
            if (!locked && info?.installed == true) {
                Spacer(Modifier.height(8.dp))
                SecondaryButton(
                    text = if (viewId.isBlank() || !info.approved) "检测跳过按钮" else "重新检测",
                    onClick = { showPreview = true }
                )
            }
            Spacer(Modifier.height(12.dp))

            FieldLabel("按钮位置")
            SelectorField(
                text = regionSummary(regions),
                enabled = !locked,
                onClick = { showLocations = true }
            )
            Spacer(Modifier.height(12.dp))

            FieldLabel("启动后检测时长")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(3000 to "3 秒", 5000 to "5 秒", 8000 to "8 秒").forEach { (ms, label) ->
                    LhChip(
                        text = label,
                        selected = timeoutMs == ms,
                        enabled = !locked,
                        onClick = { timeoutMs = ms; error = null }
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            if (!locked) {
                SecondaryButton(
                    text = if (advanced) "收起高级设置" else "高级设置",
                    onClick = { advanced = !advanced }
                )
            }
            if (advanced) {
                Spacer(Modifier.height(12.dp))
                FieldLabel("控件 ID")
                Text(
                    "应用给跳过按钮分配的资源标识，通常由轻跃自动填入。",
                    color = LightHopPalette.Muted, fontSize = 12.sp, lineHeight = 18.sp
                )
                Spacer(Modifier.height(6.dp))
                LhField(
                    value = viewId,
                    onValueChange = { viewId = it; detected = false; error = null },
                    placeholder = "检测成功后自动填入",
                    enabled = !locked,
                    testTag = "rule_viewid"
                )
                Spacer(Modifier.height(12.dp))
                FieldLabel("启动页面（以点开头的相对类名）")
                LhField(
                    value = activity,
                    onValueChange = { activity = it; detected = false; error = null },
                    placeholder = "检测成功后自动填入",
                    enabled = !locked,
                    testTag = "rule_activity"
                )
                Spacer(Modifier.height(12.dp))
                FieldLabel("控件类型")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ControlType.entries.forEach { type ->
                        LhChip(
                            text = type.typeLabel(),
                            selected = typeName == type.name,
                            enabled = !locked,
                            onClick = { typeName = type.name; detected = false; error = null }
                        )
                    }
                }
            }

            if (error != null) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = error!!,
                    color = Color(0xFFFF7A7A),
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            }

            Text(
                text = if (Region.ANY in regions) {
                    "按钮换位置也能匹配。只匹配指定启动页的唯一目标，每次启动限一次。"
                } else {
                    "限定位置：${Region.entries.filter { it != Region.ANY && it in regions }.joinToString("、") { it.label() }}。只匹配指定启动页的唯一目标，每次启动限一次。"
                },
                color = LightHopPalette.Muted,
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
                modifier = Modifier.padding(top = 10.dp)
            )

            Spacer(Modifier.height(16.dp))
            if (!locked) {
                PrimaryButton(text = "保存规则", enabled = info?.approved == true && viewId.isNotBlank(), onClick = {
                    error = null
                    val draft = buildDraft()
                    vm.saveRule(draft, editingId = entity?.id) { result ->
                        when (result) {
                            SaveRuleResult.Saved -> {
                                saved = true
                                vm.toast("已保存，请手动开启规则")
                                onBack()
                            }
                            is SaveRuleResult.Rejected -> error = result.message
                        }
                    }
                })
                Spacer(Modifier.height(10.dp))
            }
            SecondaryButton(text = "测试示例页面", enabled = viewId.isNotBlank() && activity.isNotBlank(), onClick = {
                error = null
                if (locked) {
                    showTest = true
                } else {
                    when (val validation = RuleInputValidator.validateDraft(buildDraft(), setOf(packageName))) {
                        is RuleValidation.Invalid -> error = validation.message
                        is RuleValidation.Valid -> showTest = true
                    }
                }
            })
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showAppPicker) {
        LhDialog(onDismiss = { showAppPicker = false }) {
            DialogTitle("目标应用")
            DialogBody("选择已添加的应用，或从系统列表添加。新应用需先完成只读检测。")
            snapshot.apps.values.filter { it.installed }.sortedBy { it.preset.name }.forEach { app ->
                ChoiceRow(
                    label = app.preset.name + if (app.approved) "" else " · 待确认",
                    selected = packageName == app.preset.packageName,
                    onClick = { selectApp(app.preset.packageName) }
                )
            }
            Spacer(Modifier.height(12.dp))
            PrimaryButton(text = "从已安装应用选择", onClick = {
                showAppPicker = false
                showInstalled = true
            })
            Spacer(Modifier.height(6.dp))
            SecondaryButton(text = "取消", onClick = { showAppPicker = false })
        }
    }

    if (showInstalled) {
        InstalledAppDialog(vm, onSelected = ::selectApp, onDismiss = { showInstalled = false }, forRule = true)
    }

    if (showPreview) {
        PreviewDialog(
            vm = vm,
            packageName = packageName,
            initialActivity = activity,
            onConfirmed = { awaitingConfirmation = true },
            onDetected = if (info?.approved != true) null else { result ->
                val type = ControlType.entries.firstOrNull { it.className == result.candidate.className }
                val id = result.candidate.viewId
                if (type != null && info.customRuleScope?.allows(
                        result.activityRaw, id, type, regions, timeoutMs
                    ) == true
                ) {
                    activity = result.activityRaw
                    viewId = id
                    typeName = type.name
                    detected = true
                    error = null
                    true
                } else false
            },
            onDismiss = { showPreview = false }
        )
    }

    if (showLocations) {
        LocationDialog(
            initial = regions,
            onApply = { updated ->
                regionsCsv = encodeRegionsCsv(updated)
                error = null
                showLocations = false
            },
            onDismiss = { showLocations = false }
        )
    }

    if (showTest) {
        val draft = buildDraft()
        RuleTestDialog(
            appName = snapshot.catalog.displayName(draft.packageName),
            draft = draft,
            scenarioKey = scenarioKey,
            onScenario = { scenarioKey = it },
            onDismiss = { showTest = false }
        )
    }

    if (showDelete && entity != null) {
        ConfirmDialog(
            title = "删除这条规则？",
            body = "删除后此应用的其他规则仍然保留。",
            confirmText = "删除规则",
            danger = true,
            onConfirm = {
                showDelete = false
                vm.deleteRule(entity.id) { ok ->
                    if (ok) {
                        saved = true
                        vm.toast("规则已删除")
                        onBack()
                    } else {
                        error = "删除失败，规则仍保留"
                    }
                }
            },
            onDismiss = { showDelete = false }
        )
    }

    if (showLeave) {
        ConfirmDialog(
            title = "放弃未保存的修改？",
            body = "离开后，本次编辑的内容不会保存。",
            confirmText = "放弃并离开",
            danger = true,
            onConfirm = {
                showLeave = false
                onBack()
            },
            onDismiss = { showLeave = false }
        )
    }
}

@Composable
private fun SelectorField(text: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(LightHopPalette.Background)
            .border(1.dp, LightHopPalette.Outline, RoundedCornerShape(14.dp))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            color = if (enabled) LightHopPalette.Text else LightHopPalette.Muted,
            fontSize = 14.sp,
            modifier = Modifier.weight(1f)
        )
        if (enabled) Icon(
            imageVector = Icons.Filled.ArrowDropDown,
            contentDescription = null,
            tint = LightHopPalette.Muted,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun LocationDialog(
    initial: Set<Region>,
    onApply: (Set<Region>) -> Unit,
    onDismiss: () -> Unit
) {
    var any by remember { mutableStateOf(Region.ANY in initial || initial.isEmpty()) }
    var zones by remember { mutableStateOf(initial.filter { it != Region.ANY }.toSet()) }
    var note by remember { mutableStateOf<String?>(null) }

    LhDialog(onDismiss = onDismiss) {
        DialogTitle("按钮位置")
        DialogBody("位置经常变化时，选「不限位置」。也可以多选，只匹配其中任一区域。")
        ChoiceRow(label = "不限位置", selected = any, onClick = {
            any = true
            zones = emptySet()
            note = null
        })
        RuleInputValidator.NAMED_REGIONS.forEach { region ->
            ChoiceRow(label = region.label(), selected = !any && region in zones, onClick = {
                when {
                    any -> {
                        any = false
                        zones = setOf(region)
                        note = null
                    }
                    region in zones -> {
                        if (zones.size == 1) {
                            note = "若要取消位置限制，请选「不限位置」"
                        } else {
                            zones = zones - region
                            note = null
                        }
                    }
                    else -> {
                        zones = zones + region
                        note = null
                    }
                }
            })
        }
        if (note != null) {
            Text(
                text = note!!,
                color = LightHopPalette.AccentText,
                fontSize = 12.5.sp,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        Spacer(Modifier.height(12.dp))
        PrimaryButton(text = "确认", onClick = {
            val result = if (any || zones.isEmpty()) setOf(Region.ANY) else zones
            onApply(result)
        })
        Spacer(Modifier.height(6.dp))
        SecondaryButton(text = "取消", onClick = onDismiss)
    }
}

@Composable
private fun RuleTestDialog(
    appName: String,
    draft: RuleDraft,
    scenarioKey: String,
    onScenario: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val result = RuleSimulator.simulate(draft, scenarioKey)
    LhDialog(onDismiss = onDismiss) {
        DialogTitle(result.message)
        DialogBody("模拟「$appName」启动后第 2 秒。切换下方场景，测试同一条规则；只展示判断结果，不执行点击。")
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(150.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(LightHopPalette.Raised)
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val btnW = 56.dp
                val btnH = 30.dp
                result.scenario.points.forEach { (x, y) ->
                    val ox = (maxWidth - btnW) * x.toFloat()
                    val oy = (maxHeight - btnH) * y.toFloat()
                    Box(
                        modifier = Modifier
                            .offset(x = ox, y = oy)
                            .size(btnW, btnH)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (result.matched) LightHopPalette.Primary else LightHopPalette.Rule),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "跳过",
                            color = if (result.matched) LightHopPalette.OnPrimary else LightHopPalette.Muted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            RuleSimulator.SCENARIOS.forEach { scenario ->
                LhChip(
                    text = scenario.label,
                    selected = scenario.key == scenarioKey,
                    onClick = { onScenario(scenario.key) }
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "${draft.activity} · ${regionSummary(draft.regions)}\n${draft.type.typeLabel()} · 可点击\nID 为 ${draft.viewId}",
            color = LightHopPalette.Muted,
            fontSize = 12.sp,
            lineHeight = 19.sp
        )
        Spacer(Modifier.height(12.dp))
        SecondaryButton(text = "关闭", onClick = onDismiss)
    }
}
