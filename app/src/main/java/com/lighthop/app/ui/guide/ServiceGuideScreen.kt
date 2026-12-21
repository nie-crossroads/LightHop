package com.lighthop.app.ui.guide

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lighthop.app.ui.AppViewModel
import com.lighthop.app.ui.components.LhCard
import com.lighthop.app.ui.components.LhTopBar
import com.lighthop.app.ui.components.PrimaryButton
import com.lighthop.app.ui.components.SecondaryButton
import com.lighthop.app.ui.theme.LightHopPalette

/** Opens the system accessibility settings page. Returns false when no such page exists. */
fun openAccessibilitySettings(context: Context): Boolean = try {
    context.startActivity(
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
    true
} catch (_: ActivityNotFoundException) {
    false
}

private data class GuideSectionData(val title: String, val paragraphs: List<String>)

private val guideSections = listOf(
    GuideSectionData(
        title = "可读取的屏幕信息",
        paragraphs = listOf(
            "仅在已开启检测的应用启动时核对控件 ID、位置、类型和可点击状态。通用检测在前 5 秒内仅对任意位置的小型可点击按钮及其直接文字子控件匹配“跳过”“跳过广告”及倒计时，唯一匹配时可无 ID 点击一次。不保存文字，不读取描述、正文或输入值。",
            "· 控件 ID（资源名）\n· 控件位置（屏幕边界）\n· 控件类型（Button / ImageButton / TextView 及小型组合按钮）\n· 是否可点击",
            "包名、启动页类名与窗口标识只用于确认「当前确实在授权范围内」，不会当作按钮匹配条件。"
        )
    ),
    GuideSectionData(
        title = "不读取的内容",
        paragraphs = listOf(
            "不读取页面正文、内容描述、输入值、剪贴板、通知、文件、通讯录与账号信息。",
            "不截屏、不录屏、不做 OCR，不全页搜索文字，也不检查未授权应用或普通页面的控件树。"
        )
    ),
    GuideSectionData(
        title = "点击行为",
        paragraphs = listOf(
            "只有启动页特征、控件特征与所选位置全部相符且目标唯一时才发起一次点击；点击前会重新读取页面并复核窗口、策略版本与所选规则期限。",
            "只调用一次控件点击，不重试；不使用固定坐标、手势脚本、全局返回。系统拒绝、目标消失或页面变化即放弃。",
            "在应用管理中开启检测后，下次打开该应用时会自动尝试跳过开屏广告。没有唯一匹配或无法确认启动页时不会点击。"
        )
    ),
    GuideSectionData(
        title = "数据留在设备内",
        paragraphs = listOf(
            "应用不申请联网权限，不上报、不订阅远程规则，不保存页面内容、节点快照或文本。",
            "新装时总开关、应用开关、记录与统计全部关闭。你主动开启后，配置与统计只写入应用私有目录；正常完整卸载后由系统清除，不支持备份、迁移或导出。"
        )
    ),
    GuideSectionData(
        title = "你可以随时停止",
        paragraphs = listOf(
            "在首页关闭总开关即可暂停识别与点击；在系统设置中关闭「轻跃」无障碍服务会立即解除绑定并取消当前会话，恢复后也不会补点旧请求。",
            "拒绝授权不影响查看说明。轻跃不会自动跳转设置或伪造授权状态，是否开启完全由你决定。"
        )
    )
)

@Composable
fun ServiceGuideRoute(vm: AppViewModel, onBack: () -> Unit) {
    val service by vm.serviceUi.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var openFailed by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.markGuideSeen() }

    val heading = when {
        service.connected -> "服务已连接"
        service.authorized -> "已授权，等待连接"
        else -> "开启无障碍服务"
    }
    val intro = when {
        service.connected -> "轻跃已通过无障碍服务查找并点击已开启应用的开屏广告跳过按钮。可随时暂停或在系统设置中撤销。"
        service.authorized -> "系统设置中已记录开启，但服务尚未连接。请确认「轻跃 · 开屏跳过辅助」处于开启状态；若已开启仍无响应，可重新进入系统设置确认。"
        else -> "轻跃通过无障碍服务查找并点击开屏广告的跳过按钮。开启前请先了解它会读取和不会读取哪些信息。"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LightHopPalette.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        LhTopBar(title = "无障碍服务说明", onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(6.dp))

            Column(
                modifier = Modifier.padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Filled.Shield,
                    contentDescription = null,
                    tint = LightHopPalette.Primary,
                    modifier = Modifier.height(48.dp)
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = heading,
                    color = LightHopPalette.Text,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = intro,
                    color = LightHopPalette.Muted,
                    fontSize = 13.5.sp,
                    lineHeight = 21.sp
                )
            }
            Spacer(Modifier.height(10.dp))

            guideSections.forEachIndexed { index, section ->
                LhCard(modifier = Modifier.padding(bottom = 12.dp)) {
                    Text(
                        text = "0${index + 1}　${section.title}",
                        color = LightHopPalette.Text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(8.dp))
                    section.paragraphs.forEach { paragraph ->
                        Text(
                            text = paragraph,
                            color = LightHopPalette.Muted,
                            fontSize = 13.5.sp,
                            lineHeight = 21.sp
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }

            if (openFailed) {
                Text(
                    text = "无法直接打开系统设置，请手动进入：系统设置 → 无障碍 → 已下载的应用 → 轻跃。",
                    color = LightHopPalette.AccentText,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier.padding(bottom = 10.dp)
                )
            }

            PrimaryButton(
                text = if (service.connected) "管理无障碍服务" else "前往系统设置",
                onClick = {
                    openFailed = !openAccessibilitySettings(context)
                    vm.refreshPermission()
                }
            )
            Spacer(Modifier.height(10.dp))
            SecondaryButton(
                text = if (service.authorized) "返回" else "暂不开启",
                onClick = onBack
            )
            Text(
                text = "轻跃不会伪造授权状态：只有系统设置中开启并真正连接后，首页才显示「服务运行中」。",
                color = LightHopPalette.Muted,
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
                modifier = Modifier.padding(top = 10.dp)
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}
