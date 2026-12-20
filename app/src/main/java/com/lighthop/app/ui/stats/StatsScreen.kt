package com.lighthop.app.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Timer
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lighthop.app.core.stats.RankEntry
import com.lighthop.app.core.stats.StatsMath
import com.lighthop.app.data.repository.RuntimeSnapshot
import com.lighthop.app.ui.AppViewModel
import com.lighthop.app.ui.StatsUi
import com.lighthop.app.ui.components.ChoiceDialog
import com.lighthop.app.ui.components.DialogBody
import com.lighthop.app.ui.components.DialogTitle
import com.lighthop.app.ui.components.EmptyState
import com.lighthop.app.ui.components.LhDialog
import com.lighthop.app.ui.components.LhListCard
import com.lighthop.app.ui.components.LhTopBar
import com.lighthop.app.ui.components.MonogramTile
import com.lighthop.app.ui.components.RecordNotice
import com.lighthop.app.ui.components.RowDivider
import com.lighthop.app.ui.components.SecondaryButton
import com.lighthop.app.ui.components.SectionHeader
import com.lighthop.app.ui.theme.LightHopPalette

@Composable
fun StatsRoute(
    vm: AppViewModel,
    onOpenHistory: () -> Unit,
    onOpenDetail: (String) -> Unit,
    onOpenSettings: () -> Unit
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val stats by vm.statsUi.collectAsStateWithLifecycle()
    var range by rememberSaveable { mutableIntStateOf(7) }
    var selectedBar by rememberSaveable { mutableIntStateOf(-1) }
    var showPeriod by remember { mutableStateOf(false) }
    var showEstimate by remember { mutableStateOf(false) }

    val recording = snapshot.recordingEnabled
    val hasAnyRecord = stats.records.isNotEmpty() || stats.daily.isNotEmpty() || stats.olderTotal > 0L

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LightHopPalette.Background)
            .statusBarsPadding()
    ) {
        LhTopBar(
            title = "跳过统计",
            actions = {
                IconButton(onClick = onOpenHistory) {
                    Icon(Icons.Filled.History, contentDescription = "全部记录", tint = LightHopPalette.Text)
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

            if (!recording && !hasAnyRecord) {
                EmptyState(text = "开启记录后，这里会显示跳过趋势和排行。")
            } else {
                StatsContent(
                    snapshot = snapshot,
                    stats = stats,
                    range = range,
                    selectedBar = selectedBar,
                    onSelectBar = { selectedBar = it },
                    onOpenPeriod = { showPeriod = true },
                    onOpenEstimate = { showEstimate = true },
                    onOpenDetail = onOpenDetail
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showPeriod) {
        ChoiceDialog(
            title = "统计范围",
            options = listOf("近 7 天", "近 30 天"),
            selectedIndex = if (range == 7) 0 else 1,
            onSelect = { index ->
                val next = if (index == 0) 7 else 30
                if (next != range) {
                    range = next
                    selectedBar = -1
                }
                showPeriod = false
            },
            onDismiss = { showPeriod = false }
        )
    }

    if (showEstimate) {
        LhDialog(onDismiss = { showEstimate = false }) {
            DialogTitle("节省时间怎么算？")
            DialogBody("按每次成功跳过约节省 4 秒估算，实际节省取决于广告长度。没有跳过记录时不显示节省时间。")
            DialogBody("跳过明细与每日汇总保留 30 天；更早的数据只保留累计总数，不再包含应用信息。")
            SecondaryButton(text = "知道了", onClick = { showEstimate = false })
        }
    }
}

@Composable
private fun StatsContent(
    snapshot: RuntimeSnapshot,
    stats: StatsUi,
    range: Int,
    selectedBar: Int,
    onSelectBar: (Int) -> Unit,
    onOpenPeriod: () -> Unit,
    onOpenEstimate: () -> Unit,
    onOpenDetail: (String) -> Unit
) {
    val nowMs = System.currentTimeMillis()
    val today = StatsMath.today(nowMs = nowMs)
    val dailyByDay = stats.daily.groupBy({ it.localDay }) { it.count }.mapValues { it.value.sum() }
    val dailyPairs = stats.daily.map { it.localDay to it.count }
    val rangeCount = StatsMath.sumInRange(dailyPairs, today, range)
    val bars = if (range == 7) StatsMath.bars7(today, dailyByDay) else StatsMath.bars30(today, dailyByDay)
    val defaultIndex = if (range == 7) 6 else 5
    val barIndex = if (selectedBar in bars.indices) selectedBar else defaultIndex
    val selectedData = bars[barIndex]

    val rangeDays = StatsMath.rangeDays(today, range)
    val countsByPackage = stats.daily
        .filter { it.localDay in rangeDays }
        .groupBy { it.packageName }
        .mapValues { entry -> entry.value.sumOf { it.count } }
    val names = snapshot.apps.mapValues { it.value.preset.name }
    val ranks = StatsMath.rank(countsByPackage, names)

    LhListCard {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(text = "跳过次数", color = LightHopPalette.Muted, fontSize = 12.5.sp)
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(onClick = onOpenPeriod)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "近 $range 天",
                        color = LightHopPalette.AccentText,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Icon(
                        imageVector = Icons.Filled.ArrowDropDown,
                        contentDescription = "切换统计范围",
                        tint = LightHopPalette.AccentText,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = rangeCount.toString(),
                        color = LightHopPalette.Text,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "次",
                        color = LightHopPalette.Muted,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                }
                if (rangeCount > 0) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .clickable(onClick = onOpenEstimate)
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Timer,
                            contentDescription = null,
                            tint = LightHopPalette.AccentText,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "预计节省 ${StatsMath.durationText(StatsMath.estimatedSeconds(rangeCount))}",
                            color = LightHopPalette.AccentText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "${selectedData.label}：${selectedData.count} 次 · 本范围合计 $rangeCount 次",
                color = LightHopPalette.Muted,
                fontSize = 12.sp
            )
            Spacer(Modifier.height(8.dp))
            BarChart(bars = bars, maxCount = maxOf(1, bars.maxOf { it.count }), selectedIndex = barIndex, onSelect = onSelectBar)
        }
    }

    Spacer(Modifier.height(16.dp))
    SectionHeader(
        title = "应用排行",
        trailing = { Text(text = "按跳过次数", color = LightHopPalette.Muted, fontSize = 12.sp) }
    )
    if (ranks.isEmpty()) {
        EmptyState(text = "暂无统计数据")
    } else {
        LhListCard {
            ranks.forEachIndexed { index, entry ->
                if (index > 0) RowDivider()
                RankRow(
                    index = index,
                    entry = entry,
                    name = snapshot.apps[entry.packageName]?.preset?.name
                        ?: snapshot.catalog.displayName(entry.packageName),
                    monogram = snapshot.apps[entry.packageName]?.preset?.monogram
                        ?: snapshot.catalog.app(entry.packageName)?.monogram
                        ?: entry.packageName.take(1),
                    colorHex = snapshot.apps[entry.packageName]?.preset?.colorHex
                        ?: snapshot.catalog.app(entry.packageName)?.colorHex
                        ?: "#FF9D72",
                    maxCount = ranks.first().count,
                    onClick = { onOpenDetail(entry.packageName) }
                )
            }
        }
    }
}

@Composable
private fun BarChart(
    bars: List<com.lighthop.app.core.stats.TrendBar>,
    maxCount: Int,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(178.dp)
    ) {
        val barArea = maxHeight - 44.dp
        val spacing = if (bars.size <= 7) 6.dp else 10.dp
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(spacing),
            verticalAlignment = Alignment.Bottom
        ) {
            bars.forEachIndexed { index, bar ->
                val selected = index == selectedIndex
                val fraction = if (maxCount <= 0) 0f else bar.count.toFloat() / maxCount.toFloat()
                val barHeight = if (bar.count <= 0) 3.dp else maxOf(4.dp, barArea * (0.10f + 0.90f * fraction))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable { onSelect(index) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom
                ) {
                    Text(
                        text = if (bar.count > 0) bar.count.toString() else "",
                        color = if (selected) LightHopPalette.AccentText else LightHopPalette.Muted,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        maxLines = 1
                    )
                    Spacer(Modifier.height(2.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(barHeight)
                            .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                            .background(
                                if (selected) LightHopPalette.Primary
                                else LightHopPalette.Primary.copy(alpha = 0.45f)
                            )
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = bar.label,
                        color = if (selected) LightHopPalette.Text else LightHopPalette.Muted,
                        fontSize = 10.5.sp,
                        lineHeight = 14.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun RankRow(
    index: Int,
    entry: RankEntry,
    name: String,
    monogram: String,
    colorHex: String,
    maxCount: Int,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "${index + 1}",
            color = if (index == 0) LightHopPalette.AccentText else LightHopPalette.Muted,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.width(20.dp)
        )
        MonogramTile(label = monogram, colorHex = colorHex, size = 34.dp)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = name,
                    color = LightHopPalette.Text,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${entry.count} 次",
                    color = LightHopPalette.Text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(LightHopPalette.Rule)
            ) {
                val fraction = if (maxCount <= 0) 0f else (entry.count.toFloat() / maxCount.toFloat()).coerceIn(0.04f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (index == 0) LightHopPalette.Primary else LightHopPalette.Primary.copy(alpha = 0.55f))
                )
            }
        }
    }
}
