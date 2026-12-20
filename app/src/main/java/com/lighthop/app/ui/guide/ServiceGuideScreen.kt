package com.lighthop.app.ui.guide

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lighthop.app.BuildConfig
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
        title = "会读取什么",
        paragraphs = listOf(
            "系统授予的无障碍权限范围更广，可能向轻跃提供包含页面文字等信息的对象。轻跃不会读取这些内容。",
            "当前仅调试版可识别受控测试应用。在指定启动页的短时会话内，轻跃只在内存中检查四项控件信息。",
            "· 控件 ID（资源名）\n· 控件位置（屏幕边界）\n· 控件类型（Button / ImageButton / TextView）\n· 是否可点击",
            "包名、启动页名称与窗口标识只用于确认「当前确实在授权范围内」，不会当作按钮匹配条件。"
        )
    ),
    GuideSectionData(
        title = "不会读取什么",
        paragraphs = listOf(
            "按钮文字、页面正文、内容描述、输入值、剪贴板、通知、文件、通讯录与账号信息。",
            "不截屏、不录屏、不做 OCR，不按文字搜索控件，也不读取未授权应用或普通页面的控件树。"
        )
    ),
    GuideSectionData(
        title = "点击行为",
        paragraphs = listOf(
            "当前阶段（P2）仅对调试签名的受控测试应用尝试一次节点点击：点击前重新读取页面并复核窗口、策略版本与唯一目标，调用前先标记本会话已尝试。",
            "只调用一次控件点击，不重试；不使用固定坐标、手势脚本、全局返回键或文本兜底。其他应用不会被点击。",
            "点击后最多观察 1 秒：仅当受控应用切换到已知内容页时记为确认成功，其余情况记为未确认，不增加成功数。"
        )
    ),
    GuideSectionData(
        title = "数据与离线",
        paragraphs = listOf(
            "应用不申请联网权限，不上报、不订阅远程规则，不保存页面内容、节点快照或文本。",
            "后续阶段由你主动开启的配置与统计只写入应用私有目录；正常完整卸载后由系统清除，不支持备份、迁移或导出。"
        )
    ),
    GuideSectionData(
        title = "你可以随时停止",
        paragraphs = listOf(
            "在系统设置中关闭「轻跃」无障碍服务，即可立即解除绑定并取消当前会话。",
            "拒绝授权不影响你查看说明。应用不会自动跳转设置或伪造授权状态，是否开启完全由你决定。"
        )
    )
)

@Composable
fun ServiceGuideScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var openFailed by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LightHopPalette.Background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 20.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回",
                    tint = LightHopPalette.Text
                )
            }
            Spacer(Modifier.width(4.dp))
            Text(
                text = "无障碍服务说明",
                color = LightHopPalette.Text,
                fontSize = 21.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Column(modifier = Modifier.padding(horizontal = 20.dp)) {
            Text(
                text = "轻跃的唯一用途，是跳过你指定应用启动页上的广告「跳过」按钮。开启前请先了解它会读取和不会读取哪些信息。",
                color = LightHopPalette.Muted,
                fontSize = 14.sp,
                lineHeight = 22.sp
            )
            Spacer(Modifier.height(16.dp))

            guideSections.forEachIndexed { index, section ->
                GuideSectionCard(index = index + 1, section = section)
                Spacer(Modifier.height(12.dp))
            }

            Spacer(Modifier.height(6.dp))
            Button(
                onClick = { if (BuildConfig.DEBUG) openFailed = !openAccessibilitySettings(context) else onBack() },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = LightHopPalette.Primary,
                    contentColor = LightHopPalette.OnPrimary
                )
            ) {
                Text(text = if (BuildConfig.DEBUG) "前往系统设置" else "返回首页", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(8.dp))
            if (BuildConfig.DEBUG) OutlinedButton(
                onClick = onBack,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, LightHopPalette.Rule),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = LightHopPalette.Surface,
                    contentColor = LightHopPalette.Text
                )
            ) {
                Text(text = "暂不开启", fontSize = 15.sp)
            }

            if (openFailed) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "无法直接打开系统设置，请手动进入：系统设置 → 无障碍 → 已下载的应用 → 轻跃。",
                    color = LightHopPalette.AccentText,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            }
            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun GuideSectionCard(index: Int, section: GuideSectionData) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(21.dp))
            .background(LightHopPalette.Surface)
            .padding(horizontal = 18.dp, vertical = 16.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "0$index",
                    color = LightHopPalette.Primary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = section.title,
                    color = LightHopPalette.Text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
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
}
