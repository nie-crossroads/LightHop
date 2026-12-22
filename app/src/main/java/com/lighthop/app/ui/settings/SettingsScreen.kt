package com.lighthop.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lighthop.app.BuildConfig
import com.lighthop.app.ui.AppViewModel
import com.lighthop.app.ui.components.ConfirmDialog
import com.lighthop.app.ui.components.DialogTitle
import com.lighthop.app.ui.components.LhDialog
import com.lighthop.app.ui.components.LhListCard
import com.lighthop.app.ui.components.LhSwitch
import com.lighthop.app.ui.components.LhTopBar
import com.lighthop.app.ui.components.RowDivider
import com.lighthop.app.ui.components.SecondaryButton
import com.lighthop.app.ui.components.SectionHeader
import com.lighthop.app.ui.components.SettingRow
import com.lighthop.app.ui.components.RabbitMark
import com.lighthop.app.ui.theme.LightHopPalette

@Composable
fun SettingsRoute(
    vm: AppViewModel,
    onBack: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenSupport: () -> Unit,
    onOpenApps: () -> Unit
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val service by vm.serviceUi.collectAsStateWithLifecycle()
    var showClear by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }

    val selectedCount = snapshot.apps.values.count { it.selected }
    val recording = snapshot.recordingEnabled
    val serviceSubtitle = when {
        service.connected -> "已连接"
        service.authorized -> "已授权，等待连接"
        else -> "未连接"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LightHopPalette.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        LhTopBar(title = "设置", onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(4.dp))

            SectionHeader(title = "运行")
            LhListCard {
                NavRow(
                    icon = Icons.Filled.Shield,
                    title = "无障碍服务",
                    subtitle = serviceSubtitle,
                    onClick = onOpenGuide
                )
                RowDivider()
                NavRow(
                    icon = Icons.Filled.Apps,
                    title = "应用管理",
                    subtitle = "$selectedCount 款已开启",
                    onClick = onOpenApps
                )
            }

            SectionHeader(title = "本地数据")
            LhListCard {
                SettingRow(
                    title = "记录跳过按钮点击",
                    subtitle = if (recording) "统计系统已受理的点击，不代表广告已消失" else "已关闭，不记录新结果",
                    leading = { SettingIcon(Icons.Filled.Timer) },
                    trailing = {
                        LhSwitch(
                            checked = recording,
                            onCheckedChange = { vm.setRecording(it) },
                            label = "记录跳过按钮点击，${if (recording) "已开启" else "已关闭"}"
                        )
                    }
                )
                RowDivider()
                NavRow(
                    icon = Icons.Filled.History,
                    title = "点击记录",
                    subtitle = "按天分组查看",
                    onClick = onOpenHistory
                )
                RowDivider()
                NavRow(
                    icon = Icons.Filled.Delete,
                    title = "清空记录与统计",
                    subtitle = "保留应用设置",
                    onClick = { showClear = true },
                    showChevron = false
                )
            }
            Text(
                text = "记录仅存本机，明细保留 30 天，更早只保留总数。停记后不再新增，原记录可单独清空。",
                color = LightHopPalette.Muted,
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
                modifier = Modifier.padding(top = 8.dp)
            )

            SectionHeader(title = "关于")
            LhListCard {
                NavRow(
                    icon = Icons.Filled.Lock,
                    title = "隐私说明",
                    subtitle = "读取范围、记录与删除边界",
                    onClick = onOpenPrivacy
                )
                RowDivider()
                NavRow(
                    icon = Icons.Filled.Info,
                    title = "支持范围与回退",
                    subtitle = "已验证设备、已知限制与停用方法",
                    onClick = onOpenSupport
                )
                RowDivider()
                NavRow(
                    icon = Icons.Filled.Info,
                    title = "关于轻跃",
                    subtitle = "版本 ${BuildConfig.VERSION_NAME}",
                    onClick = { showAbout = true }
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showClear) {
        ConfirmDialog(
            title = "清空所有点击记录？",
            body = "首页和统计页的数字也会清零。应用设置将保留。",
            confirmText = "确认清空",
            danger = true,
            onConfirm = {
                showClear = false
                vm.clearStats { _, message -> vm.toast(message) }
            },
            onDismiss = { showClear = false }
        )
    }

    if (showAbout) {
        LhDialog(onDismiss = { showAbout = false }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RabbitMark(42.dp)
                Spacer(Modifier.width(12.dp))
                Column {
                    DialogTitle("轻跃 · LightHop")
                    Text(
                        text = "版本 ${BuildConfig.VERSION_NAME} · 仅 Android · 完全离线",
                        color = LightHopPalette.Muted,
                        fontSize = 12.5.sp
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = "用更少的打扰，开始每一次打开。应用、规则和统计数据只保存在这台设备上，不联网、不上报。",
                color = LightHopPalette.Muted,
                fontSize = 13.5.sp,
                lineHeight = 20.sp
            )
            Spacer(Modifier.height(14.dp))
            SecondaryButton(text = "知道了", onClick = { showAbout = false })
        }
    }
}

@Composable
internal fun SettingIcon(icon: ImageVector) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = LightHopPalette.Muted,
        modifier = Modifier.size(20.dp)
    )
}

@Composable
internal fun NavRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
    showChevron: Boolean = true
) {
    SettingRow(
        title = title,
        subtitle = subtitle,
        onClick = onClick,
        leading = { SettingIcon(icon) },
        trailing = if (showChevron) {
            {
                Icon(
                    imageVector = Icons.Filled.ChevronRight,
                    contentDescription = null,
                    tint = LightHopPalette.Muted,
                    modifier = Modifier.size(18.dp)
                )
            }
        } else {
            null
        }
    )
}
