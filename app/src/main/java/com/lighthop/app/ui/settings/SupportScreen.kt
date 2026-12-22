package com.lighthop.app.ui.settings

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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lighthop.app.BuildConfig
import com.lighthop.app.ui.components.LhCard
import com.lighthop.app.ui.components.LhTopBar
import com.lighthop.app.ui.theme.LightHopPalette

private data class SupportSection(val title: String, val paragraphs: List<String>)

private val SUPPORT_SECTIONS = listOf(
    SupportSection(
        title = "已验证范围",
        paragraphs = listOf(
            "当前版本 ${BuildConfig.VERSION_NAME}。运行时验证在一加 Ace 5（PKR110）、Android 16（API 36）、ColorOS V16.1.0 上完成。",
            "其他 Android 版本、厂商系统和机型尚未验证；未验证组合不声明兼容。"
        )
    ),
    SupportSection(
        title = "应用适配",
        paragraphs = listOf(
            "知乎 11.2.0（versionCode 40210）：内置规则已实测，只有安装版本与签名都在适配范围内时才会启用。",
            "百度 15.78.0.10：观察到开屏广告，但按钮没有稳定资源 ID，不支持内置规则。安居客 17.42.0：采样期间未观察到开屏广告，未配置规则。哔哩哔哩、百度贴吧及其他应用未验证。",
            "未适配应用可在你主动添加并开启检测后使用通用识别。它在启动后的前 5 秒内只匹配小型可点击控件及其直接文字子控件中的“跳过”“跳过广告”和倒计时；普通引导页上的相同文字仍可能误判，不保证成功跳过。"
        )
    ),
    SupportSection(
        title = "已知限制",
        paragraphs = listOf(
            "只有页面、窗口和唯一可点击目标都能核实时才尝试一次点击，不完整扫描、没有稳定目标或结果无法确认时放弃。",
            "系统受理点击不等于广告已消失。存在跳转后未确认、广告未加载或版本变化时不生效的情况，统计按系统已受理的点击计数，每次启动最多一次。",
            "未验证全部广告样式、其他系统与后台限制。请只在了解这些限制后开启检测。"
        )
    ),
    SupportSection(
        title = "随时停用",
        paragraphs = listOf(
            "在首页关闭「自动跳过」总开关会立即暂停识别与点击，并保留设置。",
            "在应用页关闭目标应用的检测，或在系统设置 → 无障碍中关闭「轻跃 · 开屏跳过辅助」可停止对应检测；撤销系统授权后总开关会关闭，重新授权后不会自动恢复点击。",
            "关闭记录后不再新增记录；清空记录只删除历史与统计，不改变应用设置。"
        )
    ),
    SupportSection(
        title = "回退与重装",
        paragraphs = listOf(
            "如需回退，先卸载当前版本，再安装旧版 APK。系统会清除轻跃的私有数据，重装后默认全部关闭，不会沿用旧配置、规则、点击许可或统计。",
            "轻跃不联网，不会下载或检查旧版。请只安装自己保留的可信安装包；更换签名的新包无法覆盖安装，卸载会清空数据。",
            "正常完整卸载后不应保留任何应用数据；系统备份、厂商整机克隆和用户自行保存的安装包不在应用可控范围内。"
        )
    )
)

@Composable
fun SupportRoute(onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LightHopPalette.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        LhTopBar(title = "支持与回退", onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "了解已验证的设备与应用、已知限制，以及如何随时停用或回退。",
                color = LightHopPalette.Muted,
                fontSize = 14.sp,
                lineHeight = 22.sp
            )
            Spacer(Modifier.height(14.dp))
            SUPPORT_SECTIONS.forEach { section ->
                LhCard(modifier = Modifier.padding(bottom = 12.dp)) {
                    Text(
                        text = section.title,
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
            Spacer(Modifier.height(12.dp))
        }
    }
}
