package com.lighthop.app.ui.history

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lighthop.app.core.stats.HistoryEntry
import com.lighthop.app.core.stats.StatsMath
import com.lighthop.app.ui.AppViewModel
import com.lighthop.app.ui.components.ConfirmDialog
import com.lighthop.app.ui.components.EmptyState
import com.lighthop.app.ui.components.LhListCard
import com.lighthop.app.ui.components.LhTopBar
import com.lighthop.app.ui.components.MonogramTile
import com.lighthop.app.ui.components.RecordNotice
import com.lighthop.app.ui.components.RowDivider
import com.lighthop.app.ui.components.SecondaryButton
import com.lighthop.app.ui.theme.LightHopPalette

@Composable
fun HistoryRoute(
    vm: AppViewModel,
    onOpenDetail: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val stats by vm.statsUi.collectAsStateWithLifecycle()
    var visibleDays by rememberSaveable { mutableIntStateOf(3) }
    var showClear by remember { mutableStateOf(false) }

    val recording = snapshot.recordingEnabled
    val hasAnyRecord = stats.records.isNotEmpty() || stats.daily.isNotEmpty() || stats.olderTotal > 0L
    val nowMs = System.currentTimeMillis()
    val today = StatsMath.today(nowMs = nowMs)
    val groups = StatsMath.historyGroups(
        records = stats.records.map { HistoryEntry(it.sessionId, it.occurredAtMs, it.localDay, it.packageName) },
        today = today
    )
    val shownGroups = groups.take(visibleDays)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LightHopPalette.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        LhTopBar(
            title = "点击记录",
            onBack = onBack,
            actions = {
                if (stats.records.isNotEmpty()) {
                    IconButton(onClick = { showClear = true }) {
                        Icon(Icons.Filled.Delete, contentDescription = "清空记录", tint = LightHopPalette.Muted)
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
            Spacer(Modifier.height(4.dp))

            if (!recording) {
                RecordNotice(hasHistory = hasAnyRecord, onClick = onOpenSettings)
                Spacer(Modifier.height(12.dp))
            }

            if (groups.isEmpty()) {
                EmptyState(text = "暂无点击记录")
            } else {
                shownGroups.forEach { group ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = group.label,
                            color = LightHopPalette.Text,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(text = "${group.entries.size} 次", color = LightHopPalette.Muted, fontSize = 12.5.sp)
                    }
                    LhListCard {
                        group.entries.forEachIndexed { index, entry ->
                            if (index > 0) RowDivider()
                            val preset = snapshot.apps[entry.packageName]?.preset
                                ?: snapshot.catalog.app(entry.packageName)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenDetail(entry.packageName) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                MonogramTile(
                                    label = preset?.monogram ?: entry.packageName.take(1),
                                    colorHex = preset?.colorHex ?: "#FF9D72",
                                    size = 36.dp
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = snapshot.apps[entry.packageName]?.preset?.name
                                        ?: snapshot.catalog.displayName(entry.packageName),
                                    color = LightHopPalette.Text,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = StatsMath.timeLabel(entry.occurredAtMs),
                                    color = LightHopPalette.Muted,
                                    fontSize = 12.5.sp
                                )
                            }
                        }
                    }
                }
                if (groups.size > visibleDays) {
                    Spacer(Modifier.height(16.dp))
                    SecondaryButton(
                        text = "加载更早的记录",
                        onClick = { visibleDays = minOf(30, visibleDays + 5) }
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showClear) {
        ConfirmDialog(
            title = "清空所有点击记录？",
            body = "首页和统计页的数字也会清零。应用和规则设置将保留。",
            confirmText = "确认清空",
            danger = true,
            onConfirm = {
                showClear = false
                vm.clearStats { _, message -> vm.toast(message) }
            },
            onDismiss = { showClear = false }
        )
    }
}
