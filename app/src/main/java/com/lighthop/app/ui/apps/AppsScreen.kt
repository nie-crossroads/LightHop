@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.lighthop.app.ui.apps

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.Sort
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lighthop.app.core.policy.AppRuntimeInfo
import com.lighthop.app.data.repository.AddTargetResult
import com.lighthop.app.ui.AppViewModel
import com.lighthop.app.ui.components.AppRow
import com.lighthop.app.ui.components.ChoiceDialog
import com.lighthop.app.ui.components.DialogBody
import com.lighthop.app.ui.components.DialogTitle
import com.lighthop.app.ui.components.EmptyState
import com.lighthop.app.ui.components.LhChip
import com.lighthop.app.ui.components.LhDialog
import com.lighthop.app.ui.components.SecondaryButton
import com.lighthop.app.ui.components.LhListCard
import com.lighthop.app.ui.components.LhTopBar
import com.lighthop.app.ui.components.PreviewDialog
import com.lighthop.app.ui.components.PrimaryButton
import com.lighthop.app.ui.components.RowDivider
import com.lighthop.app.ui.components.SearchField
import com.lighthop.app.ui.components.TextAction
import com.lighthop.app.ui.theme.LightHopPalette

private val SORT_OPTIONS = listOf("默认排序", "按名称排序", "已开启优先")

@Composable
fun AppsRoute(vm: AppViewModel, onOpenDetail: (String) -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var showSort by remember { mutableStateOf(false) }
    var showAdd by rememberSaveable { mutableStateOf(false) }
    var previewTarget by rememberSaveable { mutableStateOf<String?>(null) }

    val all = snapshot.catalog.apps.mapNotNull { snapshot.apps[it.packageName] }
    val total = all.size
    val onCount = all.count { it.selected }
    val offCount = total - onCount

    val q = query.trim()
    val filtered = all.filter { info ->
        val matchesQuery = q.isEmpty() ||
            info.preset.name.contains(q, ignoreCase = true) ||
            info.preset.packageName.contains(q, ignoreCase = true)
        val matchesFilter = filter == 0 || (filter == 1 && info.selected) || (filter == 2 && !info.selected)
        matchesQuery && matchesFilter
    }
    val list: List<AppRuntimeInfo> = when (sort) {
        1 -> filtered.sortedBy { it.preset.name.lowercase() }
        2 -> filtered.sortedByDescending { it.selected }
        else -> filtered
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LightHopPalette.Background)
            .statusBarsPadding()
    ) {
        LhTopBar(
            title = "应用管理",
            actions = {
                IconButton(onClick = { showSort = true }) {
                    Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "排序", tint = LightHopPalette.Text)
                }
                IconButton(onClick = { showAdd = true }) {
                    Icon(Icons.Filled.Add, contentDescription = "添加自选应用", tint = LightHopPalette.Primary)
                }
            }
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(4.dp))
            SearchField(value = query, onValueChange = { query = it }, placeholder = "搜索应用名称或包名")
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LhChip(text = "全部 $total", selected = filter == 0, onClick = { filter = 0 })
                LhChip(text = "已开启 $onCount", selected = filter == 1, onClick = { filter = 1 })
                LhChip(text = "未开启 $offCount", selected = filter == 2, onClick = { filter = 2 })
            }
            Spacer(Modifier.height(14.dp))
            if (list.isEmpty()) {
                EmptyState(text = "没有符合条件的应用")
                if (query.isNotBlank() || filter != 0) {
                    TextAction(
                        text = "清除搜索条件",
                        onClick = { query = ""; filter = 0 },
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    )
                }
            } else {
                LhListCard {
                    list.forEachIndexed { index, info ->
                        if (index > 0) RowDivider()
                        AppRow(
                            info = info,
                            onClick = { onOpenDetail(info.preset.packageName) },
                            onToggle = { checked -> vm.setAppEnabled(info.preset.packageName, checked) },
                            onPreview = { previewTarget = info.preset.packageName }
                        )
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showSort) {
        ChoiceDialog(
            title = "应用排序",
            options = SORT_OPTIONS,
            selectedIndex = sort,
            onSelect = { sort = it; showSort = false },
            onDismiss = { showSort = false }
        )
    }

    if (showAdd) {
        InstalledAppDialog(
            vm = vm,
            onSelected = { pkg ->
                showAdd = false
                query = ""
                filter = 0
                onOpenDetail(pkg)
            },
            onDismiss = { showAdd = false }
        )
    }

    val target = previewTarget
    if (target != null) {
        PreviewDialog(vm = vm, packageName = target, onDismiss = { previewTarget = null })
    }
}

/** Delegate the list to Android and resolve only the one launcher entry the user chose. */
internal fun activityPickerIntent(context: Context): Intent? {
    val target = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val picker = Intent(Intent.ACTION_PICK_ACTIVITY)
        .putExtra(Intent.EXTRA_INTENT, target)
        .putExtra(Intent.EXTRA_TITLE, "选择已安装的应用")
    val resolver = context.packageManager.resolveActivity(picker, PackageManager.MATCH_SYSTEM_ONLY)
        ?.activityInfo ?: return null
    if (!resolver.exported || resolver.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM == 0) return null
    return picker.setComponent(ComponentName(resolver.packageName, resolver.name))
}

internal fun selectedLauncherLabel(context: Context, selected: ComponentName): String? {
    if (selected.packageName == context.packageName) return null
    val pm = context.packageManager
    return try {
        val activity = pm.getActivityInfo(selected, 0)
        if (!activity.exported || !activity.enabled || !activity.applicationInfo.enabled) return null
        activity.applicationInfo.loadLabel(pm).toString().lineSequence().first().trim()
            .take(24).ifBlank { selected.packageName.take(24) }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } catch (_: SecurityException) {
        null
    }
}

@Composable
internal fun InstalledAppDialog(vm: AppViewModel, onSelected: (String) -> Unit, onDismiss: () -> Unit, forRule: Boolean = false) {
    val context = LocalContext.current
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    var component by rememberSaveable { mutableStateOf<ComponentName?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            component = result.data?.component
            if (component == null) error = "系统未返回有效应用，请重新选择"
        }
    }
    fun choose() {
        error = null
        val intent = activityPickerIntent(context)
        if (intent == null) {
            error = "此设备未提供系统应用选择器"
            return
        }
        try {
            picker.launch(intent)
        } catch (_: ActivityNotFoundException) {
            error = "系统应用选择器暂不可用"
        } catch (_: SecurityException) {
            error = "系统限制了应用选择，请检查系统设置"
        }
    }

    val selected = component
    val label = remember(selected) { selected?.let { selectedLauncherLabel(context, it) } }
    LhDialog(onDismiss = { if (!saving) onDismiss() }) {
        DialogTitle("添加自选应用")
        if (selected == null || label == null) {
            DialogBody(if (selected == null) "从系统列表中选择一款应用。轻跃只接收你选中的应用。" else "无法添加该应用，请选择其他应用。")
            Spacer(Modifier.height(10.dp))
            PrimaryButton(text = "选择已安装的应用", onClick = ::choose)
        } else {
            val pkg = selected.packageName
            val exists = pkg in snapshot.apps
            DialogBody(label, LightHopPalette.Text)
            DialogBody(pkg)
            DialogBody(if (exists) "应用已在列表中，可直接选择。" else "添加后先预览跳过按钮，再按需开启应用和规则。")
            Spacer(Modifier.height(10.dp))
            PrimaryButton(
                text = if (!exists) "添加应用" else if (forRule) "选择此应用" else "查看应用详情",
                enabled = !saving && snapshot.loaded,
                onClick = {
                    val currentLabel = selectedLauncherLabel(context, selected)
                    if (currentLabel == null) {
                        component = null
                        error = "应用状态已变化，请重新选择"
                    } else if (exists) {
                        onSelected(pkg)
                    } else {
                        saving = true
                        vm.addManualApp(pkg, currentLabel) { result ->
                            saving = false
                            when (result) {
                                AddTargetResult.Added -> onSelected(pkg)
                                is AddTargetResult.Rejected -> error = result.message
                            }
                        }
                    }
                }
            )
            Spacer(Modifier.height(10.dp))
            SecondaryButton(text = "重新选择", onClick = ::choose, enabled = !saving)
        }
        error?.let { DialogBody(it, Color(0xFFFF8585)) }
        Spacer(Modifier.height(10.dp))
        SecondaryButton(text = "取消", onClick = onDismiss, enabled = !saving)
    }
}
