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
import com.lighthop.app.ui.components.LhCard
import com.lighthop.app.ui.components.LhTopBar
import com.lighthop.app.ui.theme.LightHopPalette

private data class CopySection(val title: String, val paragraphs: List<String>)

private val PRIVACY_SECTIONS = listOf(
    CopySection(
        title = "只处理开屏跳过",
        paragraphs = listOf(
            "轻跃不申请联网权限，不访问文件、相册、通讯录、短信、通知、剪贴板、定位或账号信息。",
            "系统无障碍权限范围较广，轻跃仅在已开启检测的应用启动时核对控件 ID、位置、类型和可点击状态。通用检测在前 5 秒内仅对任意位置的小型可点击按钮及其直接文字子控件匹配“跳过”“跳过广告”及倒计时，唯一匹配时可无 ID 点击一次。不保存文字，不读取描述、正文或输入值。不截屏、不录屏、不做 OCR。"
        )
    ),
    CopySection(
        title = "内置预设与通用识别",
        paragraphs = listOf(
            "内置预设随应用离线提供，只有安装版本与签名符合适配范围时才获批，并按内置优先规则生效。",
            "添加应用时，仅在选择页查询有桌面入口的应用，列表不落盘。只保存你确认添加的应用。开启检测后，未适配的应用会绑定当前版本、签名和桌面入口。仅在启动时短暂检查入口窗口及同应用的专用开屏广告窗口。绑定失效后需重新开启。"
        )
    ),
    CopySection(
        title = "记录默认关闭",
        paragraphs = listOf(
            "新装时总开关、应用开关、点击记录与统计全部关闭。关闭记录后不再新增任何结果，也不影响自动跳过。",
            "开启记录后，仅在本机记录系统已受理的跳过按钮点击，包括应用和时间。已点击不代表广告已消失。明细与每日汇总保留 30 天，更早的数据只保留累计总数、不再包含应用信息。"
        )
    ),
    CopySection(
        title = "本地数据与删除",
        paragraphs = listOf(
            "配置、规则与记录只写入应用私有目录，禁止系统备份、设备迁移和写入共享目录，也不导出到应用外。",
            "正常完整卸载后由系统移除全部数据，重新安装不会恢复旧配置、规则或统计。清空记录与统计只清除点击历史，不会删除应用与规则设置。"
        )
    ),
    CopySection(
        title = "当前版本",
        paragraphs = listOf(
            "本安装包完全离线，不包含联网、统计上报、远程规则更新或应用内广告。",
            "仅按已验证的内置适配和你主动开启的通用检测工作，可随时在首页暂停总开关，或在系统设置中关闭无障碍服务。支持范围、已知限制与回退方法见「支持范围与回退」。"
        )
    )
)

@Composable
fun PrivacyRoute(onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LightHopPalette.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        LhTopBar(title = "隐私说明", onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "用更少的打扰，开始每一次打开。下面说明轻跃实际处理哪些信息，以及你如何随时撤销。",
                color = LightHopPalette.Muted,
                fontSize = 14.sp,
                lineHeight = 22.sp
            )
            Spacer(Modifier.height(14.dp))
            PRIVACY_SECTIONS.forEach { section ->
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
