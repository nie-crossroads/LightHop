package com.lighthop.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lighthop.app.core.policy.AppRuntimeInfo
import com.lighthop.app.ui.theme.LightHopPalette

@Composable
fun LhListCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(21.dp))
            .background(LightHopPalette.Surface),
        content = content
    )
}

@Composable
fun RowDivider() {
    HorizontalDivider(color = LightHopPalette.Rule, thickness = 0.6.dp)
}

fun appSubtitle(info: AppRuntimeInfo): String = when {
    !info.installed -> "未能核对安装信息"
    info.needsReverification -> "当前版本或签名不在适配范围内"
    info.canDetectAutomatically -> if (info.selected) "自动检测已开启 · 仅限开屏" else "可开启自动检测"
    !info.approved -> "无法安全核对桌面入口"
    !info.selected -> "已关闭"
    !info.covered -> "暂不可用"
    else -> "自动检测已开启"
}

@Composable
fun AppTrailing(info: AppRuntimeInfo, onToggle: (Boolean) -> Unit) {
    LhSwitch(
        checked = info.selected,
        enabled = info.selected || info.approved || info.canDetectAutomatically,
        onCheckedChange = onToggle,
        label = "${info.preset.name}，${if (info.selected) "已开启" else "已关闭"}"
    )
}

@Composable
fun AppRow(
    info: AppRuntimeInfo,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MonogramTile(info.preset.monogram, info.preset.colorHex, size = 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = info.preset.name,
                color = LightHopPalette.Text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = appSubtitle(info),
                color = LightHopPalette.Muted,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(modifier = Modifier.widthIn(min = 60.dp), contentAlignment = Alignment.CenterEnd) {
            AppTrailing(info = info, onToggle = onToggle)
        }
    }
}

@Composable
fun RecordNotice(hasHistory: Boolean, onClick: () -> Unit) {
    LhListCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Timer,
                contentDescription = null,
                tint = LightHopPalette.Muted,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = if (hasHistory) "记录已关闭，仅显示历史" else "记录已关闭",
                color = LightHopPalette.Text,
                fontSize = 14.sp,
                modifier = Modifier.weight(1f)
            )
            Text(text = "去设置", color = LightHopPalette.AccentText, fontSize = 13.sp)
        }
    }
}

/** Always-dark dialog surface; never falls back to a light platform dialog background. */
@Composable
fun LhDialog(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(LightHopPalette.Surface)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                content = content
            )
        }
    }
}

@Composable
fun DialogTitle(text: String) {
    Text(
        text = text,
        color = LightHopPalette.Text,
        fontSize = 18.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(bottom = 8.dp)
    )
}

@Composable
fun DialogBody(text: String, color: Color = LightHopPalette.Muted) {
    Text(
        text = text,
        color = color,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
        modifier = Modifier.padding(bottom = 6.dp)
    )
}

@Composable
fun ChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .heightIn(min = 50.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) LightHopPalette.Tint else LightHopPalette.Raised)
            .border(1.dp, if (selected) LightHopPalette.Primary else LightHopPalette.Outline, RoundedCornerShape(14.dp))
            .semantics { this.selected = selected }
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = if (selected) LightHopPalette.AccentText else LightHopPalette.Text,
            fontSize = 14.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f)
        )
        if (selected) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = "已选择",
                tint = LightHopPalette.AccentText,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
fun ChoiceDialog(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
    body: String? = null
) {
    LhDialog(onDismiss = onDismiss) {
        DialogTitle(title)
        if (body != null) DialogBody(body)
        options.forEachIndexed { index, label ->
            ChoiceRow(label = label, selected = index == selectedIndex, onClick = { onSelect(index) })
        }
        Spacer(Modifier.height(12.dp))
        SecondaryButton(text = "取消", onClick = onDismiss)
    }
}
