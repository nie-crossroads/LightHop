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
            "轻跃不申请联网权限，不访问文件、相册、通讯录、短信、通知、剪贴板、定位或账号信息，也不枚举已安装应用列表。",
            "系统无障碍权限范围较广，轻跃只在你确认过的应用启动页核对控件 ID、位置、类型和可点击状态。不读取按钮文字、描述或页面正文，不截屏、不录屏、不做 OCR，也不按文字查找控件。"
        )
    ),
    CopySection(
        title = "内置预设与通用识别",
        paragraphs = listOf(
            "内置预设随应用离线提供，只有安装版本与签名符合适配范围时才获批，并按内置优先规则生效。",
            "添加应用时，由系统展示可选应用。轻跃只接收你选中的应用。确认只读预览后，应用和规则默认关闭，需分别开启。确认绑定当前安装版本与签名，版本变化或重装后立即失效，需要重新确认；不同应用之间不会复用确认。"
        )
    ),
    CopySection(
        title = "记录默认关闭",
        paragraphs = listOf(
            "新装时总开关、应用开关、跳过记录与统计全部关闭。关闭记录后不再新增任何结果，也不影响自动跳过。",
            "开启记录后，仅在本机保存已确认成功结果的应用与时间。明细与每日汇总保留 30 天，更早的数据只保留累计总数、不再包含应用信息。"
        )
    ),
    CopySection(
        title = "本地数据与删除",
        paragraphs = listOf(
            "配置、规则与记录只写入应用私有目录，禁止系统备份、设备迁移和写入共享目录，也不导出到应用外。",
            "正常完整卸载后由系统移除全部数据，重新安装不会恢复旧配置、规则或统计。清空记录与统计只清除跳过历史，不会删除应用与规则设置。"
        )
    ),
    CopySection(
        title = "当前版本",
        paragraphs = listOf(
            "此版本为离线 V1 候选，不包含联网、统计上报、远程规则更新或应用内广告。",
            "未验证的应用版本不会自动生效；内置预设仅在你确认的启动页范围内工作，可随时在首页暂停总开关，或在系统设置中关闭无障碍服务。"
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
