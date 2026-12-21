@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.lighthop.app.ui.apps

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.ui.unit.sp
import android.content.Intent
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lighthop.app.core.policy.AppRuntimeInfo
import com.lighthop.app.ui.AppViewModel
import com.lighthop.app.ui.components.AppRow
import com.lighthop.app.ui.components.ChoiceDialog
import com.lighthop.app.ui.components.DialogBody
import com.lighthop.app.ui.components.EmptyState
import com.lighthop.app.ui.components.LhChip
import com.lighthop.app.ui.components.LhListCard
import com.lighthop.app.ui.components.LhTopBar
import com.lighthop.app.ui.components.PrimaryButton
import com.lighthop.app.ui.components.RowDivider
import com.lighthop.app.ui.components.TextAction
import com.lighthop.app.ui.components.SearchField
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

    if (showAdd) {
        AppPickerScreen(vm, { showAdd = false; query = ""; filter = 0 }, { showAdd = false })
        return
    }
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


}

private data class Choice(val pkg: String, val name: String)

@Composable
internal fun AppPickerScreen(vm: AppViewModel, onSelected: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    var search by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf(emptyList<String>()) }
    var saving by remember { mutableStateOf(false) }
    var choices by remember { mutableStateOf<List<Choice>?>(null) }
    androidx.activity.compose.BackHandler { if (!saving) onDismiss() }
    androidx.compose.runtime.LaunchedEffect(context) {
        choices = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(intent, 0).mapNotNull {
                val a = it.activityInfo ?: return@mapNotNull null
                if (!a.enabled || !a.exported || !a.applicationInfo.enabled || a.packageName == context.packageName) return@mapNotNull null
                val label = runCatching { a.applicationInfo.loadLabel(pm).toString().lineSequence().first().trim() }.getOrDefault("")
                Choice(a.packageName, label.ifBlank { a.packageName }.take(24))
            }.distinctBy { it.pkg }.sortedWith(compareBy(java.text.Collator.getInstance()) { it.name })
        }
    }
    val visible = choices.orEmpty().filter { it.name.contains(search.trim(), true) || it.pkg.contains(search.trim(), true) }
    Column(Modifier.fillMaxSize().background(LightHopPalette.Background).statusBarsPadding().imePadding()) {
        LhTopBar(title = "添加应用", onBack = { if (!saving) onDismiss() })
        Column(Modifier.padding(horizontal = 18.dp)) {
            SearchField(search, { search = it }, "搜索应用名或包名")
            Spacer(Modifier.height(10.dp))
            DialogBody("可多选。启动后 5 秒内，通用检测会在任意位置匹配小型可点击按钮及其直接文字子控件上的“跳过”“跳过广告”及倒计时，不保存文字。")
            if (visible.isEmpty()) EmptyState(if (choices == null) "正在加载…" else "没有匹配的应用")
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(visible, key = { it.pkg }) { item ->
                    val active = snapshot.apps[item.pkg]?.covered == true
                    val checked = item.pkg in chosen
                    Row(Modifier.fillMaxWidth().toggleable(checked || active, enabled = !saving && !active,
                        role = androidx.compose.ui.semantics.Role.Checkbox) {
                        chosen = if (it) chosen + item.pkg else chosen - item.pkg
                    }.padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(item.name, color = LightHopPalette.Text, maxLines = 1)
                            Text(if (active) "已开启" else item.pkg, color = LightHopPalette.Muted, maxLines = 1, fontSize = 12.sp)
                        }
                        Checkbox(checked || active, onCheckedChange = null, enabled = !active && !saving)
                    }
                    RowDivider()
                }
            }
            PrimaryButton(text = if (saving) "正在添加…" else "添加并开启（${chosen.size}）",
                enabled = !saving && snapshot.loaded && chosen.isNotEmpty(), onClick = {
                    val batch = choices.orEmpty().filter { it.pkg in chosen }.associate { it.pkg to it.name }
                    if (batch.isEmpty()) return@PrimaryButton
                    saving = true
                    vm.addAndEnable(batch) { failed ->
                        saving = false
                        vm.toast(if (failed.isEmpty()) "已开启 ${batch.size} 个应用的检测" else "未能开启：${failed.joinToString("、")}")
                        onSelected()
                    }
                })
            Spacer(Modifier.height(12.dp))
        }
    }
}
