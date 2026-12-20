package com.lighthop.app.ui.apps

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lighthop.app.core.stats.StatsMath
import com.lighthop.app.core.rules.regionSummary
import com.lighthop.app.ui.AppViewModel
import com.lighthop.app.ui.components.AppTrailing
import com.lighthop.app.ui.components.EmptyState
import com.lighthop.app.ui.components.LhListCard
import com.lighthop.app.ui.components.LhTopBar
import com.lighthop.app.ui.components.MonogramTile
import com.lighthop.app.ui.components.NoticeBanner
import com.lighthop.app.ui.components.PreviewDialog
import com.lighthop.app.ui.components.RecordNotice
import com.lighthop.app.ui.components.RowDivider
import com.lighthop.app.ui.components.RuleRowItem
import com.lighthop.app.ui.components.SectionHeader
import com.lighthop.app.ui.components.TextAction
import com.lighthop.app.ui.label
import com.lighthop.app.ui.regionSet
import com.lighthop.app.ui.sourceKind
import com.lighthop.app.ui.theme.LightHopPalette

@Composable
fun AppDetailRoute(
    vm: AppViewModel,
    packageName: String,
    onBack: () -> Unit,
    onOpenEditor: (ruleId: String, packageName: String) -> Unit,
    onOpenNewRule: (packageName: String) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val rules by vm.rules.collectAsStateWithLifecycle()
    val stats by vm.statsUi.collectAsStateWithLifecycle()
    val lastReasons by vm.lastReasons.collectAsStateWithLifecycle()
    var previewOpen by rememberSaveable(packageName) { mutableStateOf(false) }

    val info = snapshot.apps[packageName]

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LightHopPalette.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        LhTopBar(title = "应用详情", onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(4.dp))

            if (info == null) {
                NoticeBanner(text = "应用信息暂不可用，可能已从列表移除。")
                Spacer(Modifier.height(24.dp))
            } else {
                val recording = snapshot.recordingEnabled
                val service = snapshot.masterEnabled
                val appRules = rules.filter { it.packageName == packageName }

                LhListCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MonogramTile(info.preset.monogram, info.preset.colorHex, size = 46.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = info.preset.name,
                                color = LightHopPalette.Text,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = info.preset.packageName,
                                color = LightHopPalette.Muted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        AppTrailing(
                            info = info,
                            onToggle = { checked -> vm.setAppEnabled(packageName, checked) },
                            onPreview = { previewOpen = true }
                        )
                    }
                }

                SectionHeader(
                    title = "跳过规则",
                    trailing = {
                        if (info.approval != null) {
                            TextAction(text = "＋ 新增规则", onClick = { onOpenNewRule(packageName) })
                        }
                    }
                )
                if (appRules.isEmpty()) {
                    EmptyState(
                        text = if (info.approval == null) "尚无规则，请先预览并确认此应用" else "尚无规则，可在右上角新增"
                    )
                } else {
                    LhListCard {
                        appRules.forEachIndexed { index, entity ->
                            if (index > 0) RowDivider()
                            RuleRowItem(
                                entity = entity,
                                preset = null,
                                subtitle = "${entity.sourceKind().label()} · ${regionSummary(entity.regionSet())}",
                                onToggle = { checked -> vm.setRuleEnabled(entity.id, checked) },
                                onClick = { onOpenEditor(entity.id, packageName) }
                            )
                        }
                    }
                }

                val hint = when {
                    info.approval == null && info.needsReverification ->
                        "应用版本或签名已变化，请重新预览确认；旧的确认不会沿用。"
                    info.approval == null -> "仅支持只读预览模拟，不会自动点击。"
                    !info.selected -> "此应用已关闭，保留规则设置。"
                    info.enabledRuleCount == 0 -> "请至少启用一条规则。"
                    !snapshot.masterEnabled -> "自动跳过尚未运行。"
                    else -> "只在指定启动页检测，每次启动最多点击一次。"
                }
                Text(
                    text = hint,
                    color = LightHopPalette.Muted,
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier.padding(top = 10.dp)
                )

                SectionHeader(title = "最近 7 天")
                if (!recording) {
                    val hasHistory = stats.records.any { it.packageName == packageName } ||
                        stats.daily.any { it.packageName == packageName && it.count > 0 }
                    RecordNotice(hasHistory = hasHistory, onClick = onOpenSettings)
                    Spacer(Modifier.height(10.dp))
                }
                LhListCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenHistory)
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.History,
                            contentDescription = null,
                            tint = LightHopPalette.Muted,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "查看全部应用记录",
                            color = LightHopPalette.Text,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.Filled.ChevronRight,
                            contentDescription = null,
                            tint = LightHopPalette.Muted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                val today = StatsMath.today()
                val weekRange = StatsMath.rangeDays(today, 7)
                val weekCount = stats.daily
                    .filter { it.packageName == packageName && it.localDay in weekRange }
                    .sumOf { it.count }
                Text(
                    text = "该应用近 7 天共跳过 $weekCount 次。",
                    color = LightHopPalette.Muted,
                    fontSize = 12.5.sp,
                    modifier = Modifier.padding(top = 8.dp)
                )

                val lastReason = lastReasons[packageName]
                if (recording && lastReason != null) {
                    Box(modifier = Modifier.padding(top = 6.dp)) {
                        Text(
                            text = "最近一次未点击：${lastReason.label()}",
                            color = LightHopPalette.Muted,
                            fontSize = 12.5.sp,
                            lineHeight = 19.sp
                        )
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (previewOpen) {
        PreviewDialog(vm = vm, packageName = packageName, onDismiss = { previewOpen = false })
    }
}
