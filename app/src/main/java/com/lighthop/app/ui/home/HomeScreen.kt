package com.lighthop.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lighthop.app.core.stats.StatsMath
import com.lighthop.app.data.local.SkipRecordEntity
import com.lighthop.app.data.repository.RuntimeSnapshot
import com.lighthop.app.ui.AppViewModel
import com.lighthop.app.ui.ServiceUi
import com.lighthop.app.ui.StatsUi
import com.lighthop.app.ui.components.EmptyState
import com.lighthop.app.ui.components.LhListCard
import com.lighthop.app.ui.components.LhSwitch
import com.lighthop.app.ui.components.MeadowArt
import com.lighthop.app.ui.components.MonogramTile
import com.lighthop.app.ui.components.RecordNotice
import com.lighthop.app.ui.components.RowDivider
import com.lighthop.app.ui.components.SectionHeader
import com.lighthop.app.ui.components.TextAction
import com.lighthop.app.ui.debug.DebugProbePanel
import com.lighthop.app.ui.recordTimeText
import com.lighthop.app.ui.components.RabbitMark
import com.lighthop.app.ui.theme.LightHopPalette

@Composable
fun HomeRoute(
    vm: AppViewModel,
    onOpenGuide: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenApps: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenDetail: (String) -> Unit
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val service by vm.serviceUi.collectAsStateWithLifecycle()
    val stats by vm.statsUi.collectAsStateWithLifecycle()
    val probe by vm.probe.collectAsStateWithLifecycle()

    HomeScreen(
        snapshot = snapshot,
        service = service,
        stats = stats,
        probe = probe,
        onSetMaster = vm::setMaster,
        onOpenGuide = onOpenGuide,
        onOpenSettings = onOpenSettings,
        onOpenApps = onOpenApps,
        onOpenStats = onOpenStats,
        onOpenHistory = onOpenHistory,
        onOpenDetail = onOpenDetail
    )
}

@Composable
fun HomeScreen(
    snapshot: RuntimeSnapshot,
    service: ServiceUi,
    stats: StatsUi,
    probe: com.lighthop.app.core.diagnostics.ProbeState,
    onSetMaster: (Boolean) -> Unit,
    onOpenGuide: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenApps: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenDetail: (String) -> Unit
) {
    val connected = service.connected
    val master = snapshot.masterEnabled
    val running = master && connected
    val coverage = snapshot.coverage
    val recording = snapshot.recordingEnabled

    val nowMs = System.currentTimeMillis()
    val today = StatsMath.today(nowMs = nowMs)
    val dailyByDay = stats.daily.groupBy({ it.localDay }) { it.count }.mapValues { it.value.sum() }
    val todayCount = dailyByDay[today] ?: 0
    val totalCount = StatsMath.lifetimeTotal(stats.olderTotal, stats.daily.map { it.localDay to it.count })
    val recent = stats.records.take(StatsMath.RECENT_LIMIT)
    val hasAnyRecord = stats.records.isNotEmpty() || stats.daily.isNotEmpty() || stats.olderTotal > 0L
    val showOnboarding = !snapshot.guideSeen && (!connected || coverage == 0)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LightHopPalette.Background)
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RabbitMark(34.dp)
            Spacer(Modifier.width(10.dp))
            Text(
                text = "轻跃",
                color = LightHopPalette.Text,
                fontSize = 25.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onOpenSettings, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.Settings, contentDescription = "设置", tint = LightHopPalette.Text)
            }
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(4.dp))
            HeroCard(
                running = running,
                connected = connected,
                master = master,
                coverage = coverage,
                onToggle = { if (!connected) onOpenGuide() else onSetMaster(it) },
                onHealthClick = {
                    when {
                        !connected -> onOpenGuide()
                        running && coverage == 0 -> onOpenApps()
                        else -> onOpenGuide()
                    }
                }
            )

            if (showOnboarding) {
                SectionHeader(title = "开始使用")
                LhListCard {
                    OnboardingRow(
                        icon = { Icon(Icons.Filled.Shield, null, tint = LightHopPalette.AccentText) },
                        title = "开启无障碍服务",
                        subtitle = if (connected) "已连接" else "了解用途",
                        onClick = onOpenGuide
                    )
                    RowDivider()
                    OnboardingRow(
                        icon = { Icon(Icons.Filled.Apps, null, tint = LightHopPalette.AccentText) },
                        title = "选择要跳过广告的应用",
                        subtitle = if (coverage > 0) "$coverage 款" else "去选择",
                        onClick = onOpenApps
                    )
                }
                Text(
                    text = "只在你选择的应用中查找跳过按钮。可以随时暂停，关闭记录也能正常使用。",
                    color = LightHopPalette.Muted,
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier.padding(top = 8.dp)
                )
            } else {
                if (!recording) {
                    Spacer(Modifier.height(12.dp))
                    RecordNotice(hasHistory = hasAnyRecord, onClick = onOpenSettings)
                }
                Spacer(Modifier.height(12.dp))
                if (!recording && !hasAnyRecord) {
                    Text(
                        text = "不记录也能自动跳过。开启记录后，只统计之后系统受理的跳过按钮点击。",
                        color = LightHopPalette.Muted,
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp
                    )
                } else {
                    MetricsCard(
                        todayCount = todayCount,
                        totalCount = totalCount,
                        onClick = onOpenStats
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            SectionHeader(
                title = "最近已点击",
                trailing = { TextAction(text = "全部记录", onClick = onOpenHistory) }
            )
            if (recent.isEmpty()) {
                EmptyState(text = "暂无点击记录")
            } else {
                LhListCard {
                    recent.forEachIndexed { index, record ->
                        if (index > 0) RowDivider()
                        RecentRow(
                            record = record,
                            name = snapshot.catalog.displayName(record.packageName),
                            monogram = snapshot.apps[record.packageName]?.preset?.monogram
                                ?: snapshot.catalog.app(record.packageName)?.monogram
                                ?: record.packageName.take(1),
                            colorHex = snapshot.apps[record.packageName]?.preset?.colorHex
                                ?: snapshot.catalog.app(record.packageName)?.colorHex
                                ?: "#FF9D72",
                            timeText = recordTimeText(record.occurredAtMs, today, nowMs),
                            onClick = { onOpenDetail(record.packageName) }
                        )
                    }
                }
            }

            DebugProbePanel(probe = probe)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun HeroCard(
    running: Boolean,
    connected: Boolean,
    master: Boolean,
    coverage: Int,
    onToggle: (Boolean) -> Unit,
    onHealthClick: () -> Unit
) {
    val note = when {
        !connected -> "需要开启无障碍服务"
        !master -> "所有应用已暂停"
        coverage > 0 -> "已为 $coverage 款应用开启"
        else -> "尚无生效的应用"
    }
    val waiting = running && coverage == 0
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(21.dp))
            .background(LightHopPalette.Surface)
            .padding(14.dp)
    ) {
        MeadowArt(paused = !running)
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "自动跳过",
                color = LightHopPalette.Text,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            LhSwitch(
                checked = running,
                onCheckedChange = onToggle,
                label = "自动跳过，${if (running) "已开启" else "已关闭"}"
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = note,
            color = LightHopPalette.Muted,
            fontSize = 13.5.sp,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Spacer(Modifier.height(12.dp))
        val dotColor = when {
            running && coverage > 0 -> LightHopPalette.Success
            waiting || running -> LightHopPalette.Primary
            connected -> LightHopPalette.Muted
            else -> LightHopPalette.Primary
        }
        val healthText = when {
            !connected -> "开启服务"
            waiting -> "选择应用"
            running -> "服务运行中"
            else -> "已暂停"
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(if (running && coverage > 0) LightHopPalette.Success.copy(alpha = 0.12f) else LightHopPalette.Raised)
                .clickable(onClick = onHealthClick)
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = healthText,
                color = if (running && coverage > 0) LightHopPalette.Success else LightHopPalette.Text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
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
}

@Composable
private fun OnboardingRow(
    icon: @Composable () -> Unit,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.size(22.dp), contentAlignment = Alignment.Center) { icon() }
        Spacer(Modifier.width(12.dp))
        Text(
            text = title,
            color = LightHopPalette.Text,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        Text(text = subtitle, color = LightHopPalette.Muted, fontSize = 13.sp)
        Spacer(Modifier.width(4.dp))
        Icon(
            imageVector = Icons.Filled.ChevronRight,
            contentDescription = null,
            tint = LightHopPalette.Muted,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun MetricsCard(todayCount: Int, totalCount: Long, onClick: () -> Unit) {
    val estimated = StatsMath.estimatedSeconds(todayCount)
    LhListCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MetricCell(
                value = todayCount.toString(),
                label = "今日已点击",
                modifier = Modifier.weight(1f)
            )
            if (todayCount > 0) {
                MetricCell(
                    value = StatsMath.durationText(estimated),
                    label = "今日预计节省",
                    accent = true,
                    modifier = Modifier.weight(1.2f)
                )
            }
            MetricCell(
                value = totalCount.toString(),
                label = "累计已点击",
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun MetricCell(value: String, label: String, modifier: Modifier = Modifier, accent: Boolean = false) {
    Column(modifier = modifier) {
        Text(
            text = value,
            color = if (accent) LightHopPalette.AccentText else LightHopPalette.Text,
            fontSize = if (accent) 18.sp else 24.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(3.dp))
        Text(text = label, color = LightHopPalette.Muted, fontSize = 12.sp)
    }
}

@Composable
private fun RecentRow(
    record: SkipRecordEntity,
    name: String,
    monogram: String,
    colorHex: String,
    timeText: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MonogramTile(label = monogram, colorHex = colorHex, size = 36.dp)
        Spacer(Modifier.width(12.dp))
        Text(
            text = name,
            color = LightHopPalette.Text,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(text = timeText, color = LightHopPalette.Muted, fontSize = 12.5.sp)
    }
}
