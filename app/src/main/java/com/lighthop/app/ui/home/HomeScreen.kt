package com.lighthop.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lighthop.app.ui.guide.openAccessibilitySettings
import com.lighthop.app.ui.theme.LightHopPalette

@Composable
fun HomeRoute(
    onOpenGuide: () -> Unit,
    viewModel: HomeViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshPermission()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    HomeScreen(
        state = state,
        onOpenGuide = onOpenGuide,
        onRefresh = viewModel::refreshPermission
    )
}

@Composable
fun HomeScreen(
    state: HomeUiState,
    onOpenGuide: () -> Unit,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    var guideDismissed by rememberSaveable { mutableStateOf(false) }
    var settingsError by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LightHopPalette.Background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(18.dp))
        BrandHeader()
        Spacer(Modifier.height(22.dp))

        StatusCard(
            state = state,
            guideDismissed = guideDismissed,
            onOpenGuide = {
                settingsError = false
                onOpenGuide()
            },
            onDismissGuide = { guideDismissed = true },
            onOpenSettings = {
                settingsError = !openAccessibilitySettings(context)
            },
            onRefresh = onRefresh
        )

        if (settingsError) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = "无法直接打开系统设置，请手动进入：系统设置 → 无障碍 → 已下载的应用 → 轻跃。",
                color = LightHopPalette.AccentText,
                fontSize = 13.sp,
                lineHeight = 19.sp
            )
        }

        Spacer(Modifier.height(16.dp))
        CapabilityCard(state.status)

        // Debug-only panel: in release builds this composable renders nothing.
        com.lighthop.app.ui.debug.DebugProbePanel(state.probe)

        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun BrandHeader() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(LightHopPalette.BrandMark),
            contentAlignment = Alignment.Center
        ) {
            Text(text = "跃", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                text = "轻跃",
                color = LightHopPalette.Text,
                fontSize = 25.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "LightHop · 仅 Android · 完全离线",
                color = LightHopPalette.Muted,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun StatusCard(
    state: HomeUiState,
    guideDismissed: Boolean,
    onOpenGuide: () -> Unit,
    onDismissGuide: () -> Unit,
    onOpenSettings: () -> Unit,
    onRefresh: () -> Unit
) {
    val status = state.status
    val dotColor: Color
    val statusLabel: String
    val title: String
    val body: String
    when (status) {
        UiServiceStatus.NO_TARGETS -> {
            dotColor = LightHopPalette.Muted
            statusLabel = "未开放"
            title = "暂无已验证的应用"
            body = "此版本未启用无障碍服务，无需授权，不会识别或点击任何控件。"
        }
        UiServiceStatus.NEEDS_PERMISSION -> {
            dotColor = LightHopPalette.Primary
            statusLabel = "未授权"
            title = "需要开启无障碍服务"
            body = if (guideDismissed) {
                "你暂未开启无障碍服务，轻跃不会读取任何页面。随时可以查看说明后再决定。"
            } else {
                "开启后，轻跃仅在受控测试应用的启动页识别「跳过」按钮。复核通过后，每次启动最多自动点击一次。数据只留在本机。"
            }
        }
        UiServiceStatus.WAITING_CONNECTION -> {
            dotColor = LightHopPalette.Primary
            statusLabel = "已授权"
            title = "等待服务连接"
            body = "系统设置中已记录开启，但服务尚未真正连接。请确认「轻跃 · 开屏跳过辅助」处于开启状态；若已开启仍无响应，可重新进入系统设置确认。"
        }
        UiServiceStatus.RUNNING -> {
            dotColor = LightHopPalette.Success
            statusLabel = "已连接"
            title = "服务运行中"
            body = "轻跃仅在受控测试应用的启动页识别「跳过」按钮。复核通过后，每次启动最多自动点击一次。"
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(21.dp))
            .background(LightHopPalette.Surface)
            .padding(20.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Spacer(Modifier.width(8.dp))
                Text(text = statusLabel, color = LightHopPalette.Muted, fontSize = 13.sp)
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = title,
                color = LightHopPalette.Text,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = body,
                color = LightHopPalette.Muted,
                fontSize = 14.sp,
                lineHeight = 21.sp
            )

            if (status == UiServiceStatus.RUNNING) {
                Spacer(Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(30.dp))
                        .background(LightHopPalette.Tint)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "当前阶段：受控执行（仅测试应用）",
                        color = LightHopPalette.AccentText,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
            when (status) {
                UiServiceStatus.NO_TARGETS -> PrimaryButton(text = "查看服务说明", onClick = onOpenGuide)
                UiServiceStatus.NEEDS_PERMISSION -> {
                    if (guideDismissed) {
                        PrimaryButton(text = "查看服务说明", onClick = onOpenGuide)
                        Spacer(Modifier.height(4.dp))
                        TextButton(
                            onClick = onRefresh,
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        ) {
                            Text("重新检查", color = LightHopPalette.AccentText, fontSize = 14.sp)
                        }
                    } else {
                        PrimaryButton(text = "了解用途并开启", onClick = onOpenGuide)
                        Spacer(Modifier.height(4.dp))
                        TextButton(
                            onClick = onDismissGuide,
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        ) {
                            Text("暂不开启", color = LightHopPalette.AccentText, fontSize = 14.sp)
                        }
                    }
                }
                UiServiceStatus.WAITING_CONNECTION -> {
                    PrimaryButton(text = "重新检查", onClick = onRefresh)
                    Spacer(Modifier.height(4.dp))
                    TextButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    ) {
                        Text("打开系统设置", color = LightHopPalette.AccentText, fontSize = 14.sp)
                    }
                }
                UiServiceStatus.RUNNING -> {
                    PrimaryButton(text = "查看服务说明", onClick = onOpenGuide)
                    Spacer(Modifier.height(4.dp))
                    TextButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    ) {
                        Text("管理无障碍服务", color = LightHopPalette.AccentText, fontSize = 14.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun PrimaryButton(text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = LightHopPalette.Primary,
            contentColor = LightHopPalette.OnPrimary
        )
    ) {
        Text(text = text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun CapabilityCard(status: UiServiceStatus) {
    val rows = when (status) {
        UiServiceStatus.RUNNING -> listOf(
            "只识别指定启动页的「跳过」控件，复核通过后最多点击一次",
            "只使用控件 ID、位置、类型、可点击状态四项信息",
            "不读取按钮文字、页面正文或描述，不截屏"
        )
        else -> listOf(
            "只读取控件 ID、位置、类型、可点击状态四项",
            "不读取文字、描述与页面正文，不联网",
            "所有选择与开关默认关闭，拒绝授权也可浏览说明"
        )
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(21.dp))
            .background(LightHopPalette.Surface)
            .padding(horizontal = 18.dp, vertical = 16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = if (status == UiServiceStatus.RUNNING) "运行边界" else "隐私边界",
                color = LightHopPalette.Text,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
            rows.forEach { line ->
                Row(verticalAlignment = Alignment.Top) {
                    Text(text = "·", color = LightHopPalette.Primary, fontSize = 15.sp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = line,
                        color = LightHopPalette.Muted,
                        fontSize = 13.5.sp,
                        lineHeight = 20.sp,
                        textAlign = TextAlign.Start
                    )
                }
            }
        }
    }
}
