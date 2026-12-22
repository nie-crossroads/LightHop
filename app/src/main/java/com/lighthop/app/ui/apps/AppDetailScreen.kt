package com.lighthop.app.ui.apps

import androidx.compose.runtime.getValue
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lighthop.app.core.stats.StatsMath
import com.lighthop.app.ui.AppViewModel
import com.lighthop.app.ui.components.AppTrailing
import com.lighthop.app.ui.components.DialogBody
import com.lighthop.app.ui.components.LhListCard
import com.lighthop.app.ui.components.LhTopBar
import com.lighthop.app.ui.components.MonogramTile
import com.lighthop.app.ui.components.NoticeBanner
import com.lighthop.app.ui.components.RecordNotice
import com.lighthop.app.ui.components.SectionHeader
import com.lighthop.app.ui.label
import com.lighthop.app.ui.theme.LightHopPalette

@Composable
fun AppDetailRoute(
    vm: AppViewModel,
    packageName: String,
    onBack: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val stats by vm.statsUi.collectAsStateWithLifecycle()
    val lastReasons by vm.lastReasons.collectAsStateWithLifecycle()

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
                        )
                    }
                }

                SectionHeader(title = "自动检测")
                DialogBody("启动后自动查找任意位置的跳过按钮。每次启动最多点击一次。")

                val hint = when {
                    !info.installed -> "无法核对安装信息，请检查应用是否已安装。"
                    info.needsReverification -> "当前版本或签名不在适配范围内，暂不执行。"
                    !info.approved && !info.canDetectAutomatically -> "无法安全核对桌面入口，暂不支持自动检测。"
                    !info.selected -> "此应用已关闭，可随时重新开启。"
                    !info.covered -> "暂时无法检测，请检查应用版本。"
                    !snapshot.masterEnabled -> "请在首页开启无障碍服务和自动跳过。"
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
                    text = "该应用近 7 天已点击跳过按钮 $weekCount 次。",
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


}
