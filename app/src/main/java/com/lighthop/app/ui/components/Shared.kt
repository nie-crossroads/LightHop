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
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lighthop.app.core.policy.ApprovalKind
import com.lighthop.app.core.policy.AppRuntimeInfo
import com.lighthop.app.core.rules.AppPreset
import com.lighthop.app.core.rules.label
import com.lighthop.app.core.rules.regionSummary
import com.lighthop.app.data.local.RuleEntity
import com.lighthop.app.data.repository.ConfirmOutcome
import com.lighthop.app.data.repository.PreviewState
import com.lighthop.app.ui.AppViewModel
import com.lighthop.app.ui.regionSet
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

@Composable
fun PreviewPillButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 36.dp),
        shape = RoundedCornerShape(30.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
        colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
            containerColor = LightHopPalette.Tint,
            contentColor = LightHopPalette.AccentText
        )
    ) {
        Text(text = "预览", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

fun appSubtitle(info: AppRuntimeInfo): String = when {
    info.approval == null && info.needsReverification -> "版本或签名已变化 · 请重新预览"
    info.approval == null && !info.installed -> "无法核对安装信息 · 可重试"
    info.approval == null -> "通用识别 · 待预览"
    !info.selected -> "已关闭 · ${info.ruleCount} 条规则"
    !info.covered -> "请启用至少一条规则"
    info.approval == ApprovalKind.BUILTIN -> "内置优先 · ${info.enabledRuleCount} 条规则"
    else -> "通用已确认 · ${info.enabledRuleCount} 条规则"
}

@Composable
fun AppTrailing(
    info: AppRuntimeInfo,
    onToggle: (Boolean) -> Unit,
    onPreview: () -> Unit
) {
    if (info.approval != null) {
        LhSwitch(
            checked = info.selected,
            onCheckedChange = onToggle,
            label = "${info.preset.name}，${if (info.selected) "已开启" else "已关闭"}"
        )
    } else {
        PreviewPillButton(onClick = onPreview)
    }
}

@Composable
fun AppRow(
    info: AppRuntimeInfo,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onPreview: () -> Unit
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
            AppTrailing(info = info, onToggle = onToggle, onPreview = onPreview)
        }
    }
}

@Composable
fun RuleRowItem(
    entity: RuleEntity,
    preset: AppPreset?,
    subtitle: String,
    onToggle: (Boolean) -> Unit,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (preset != null) {
            MonogramTile(preset.monogram, preset.colorHex, size = 38.dp)
            Spacer(Modifier.width(10.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entity.name,
                color = LightHopPalette.Text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = LightHopPalette.Muted,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        LhSwitch(
            checked = entity.enabled,
            onCheckedChange = onToggle,
            label = "${entity.name}，${if (entity.enabled) "已启用" else "已关闭"}"
        )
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

/**
 * Read-only generic preview dialog. It shows only the four permitted metadata fields, never
 * button text, and confirmation writes the rule bound to the current installed identity.
 */
@Composable
fun PreviewDialog(
    vm: AppViewModel,
    packageName: String,
    initialActivity: String = "",
    onDetected: ((PreviewState.Captured) -> Boolean)? = null,
    onConfirmed: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val state by vm.previewState.collectAsStateWithLifecycle()
    val appName = snapshot.catalog.displayName(packageName)

    var attempted by rememberSaveable(packageName) { mutableStateOf(false) }
    var activity by rememberSaveable(packageName) {
        mutableStateOf(initialActivity.ifBlank { vm.launcherActivity(packageName) })
    }
    var error by remember(packageName) { mutableStateOf<String?>(null) }

    val close: () -> Unit = {
        when (val current = vm.previewState.value) {
            is PreviewState.Waiting ->
                if (current.packageName == packageName) vm.cancelPreview()
            is PreviewState.Captured ->
                if (current.packageName == packageName) vm.cancelPreview()
            else -> Unit
        }
        onDismiss()
    }

    LhDialog(onDismiss = close) {
        val current = state
        val waiting = current as? PreviewState.Waiting
        val captured = current as? PreviewState.Captured
        val failed = current as? PreviewState.Failed
        when {
            !attempted -> {
                DialogTitle(if (onDetected == null) "通用识别预览" else "检测跳过按钮")
                DialogBody("同意后，请在 8 秒内打开「$appName」的启动页，再返回轻跃查看结果。")
                DialogBody("系统可能提供含文字的对象。轻跃只检查控件 ID、类型、位置和可点击状态，不读文字，不点击。")
                Spacer(Modifier.size(6.dp))
                FieldLabel("启动页面（请核对，必要时修改）")
                LhField(
                    value = activity,
                    onValueChange = { activity = it },
                    placeholder = ".SplashActivity"
                )
                Spacer(Modifier.size(12.dp))
                PrimaryButton(text = "同意并仅预览", onClick = {
                    error = null
                    vm.startPreview(packageName, activity.trim())
                    attempted = true
                })
                Spacer(Modifier.size(6.dp))
                SecondaryButton(text = "取消", onClick = close)
            }
            waiting != null && waiting.packageName == packageName -> {
                DialogTitle("等待启动页出现")
                DialogBody("请打开「$appName」，进入启动页「${activity.trim()}」。")
                DialogBody("检测限时 8 秒，结果须在预览开始后 60 秒内确认。")
                Spacer(Modifier.size(10.dp))
                SecondaryButton(text = "取消预览", onClick = close)
            }
            captured != null && captured.packageName == packageName -> {
                DialogTitle("发现唯一候选")
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(LightHopPalette.Raised)
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = buildString {
                            append("目标应用　$appName\n")
                            append("控件 ID　${captured.candidate.viewId}\n")
                            append("控件类型　${captured.candidate.className.removePrefix("android.widget.")}\n")
                            append("位置　${captured.candidate.detectedRegion?.label() ?: "中间区域"}")
                        },
                        color = LightHopPalette.Text,
                        fontSize = 12.5.sp,
                        lineHeight = 20.sp
                    )
                }
                Spacer(Modifier.size(10.dp))
                DialogBody(
                    if (onDetected != null) "填入后可继续编辑，保存前不会更改规则。"
                    else "确认后保存此版本的通用规则。应用与规则保持关闭，可在应用详情分别开启。"
                )
                if (error != null) {
                    Text(
                        text = error!!,
                        color = Color(0xFFFF7A7A),
                        fontSize = 13.sp,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                }
                PrimaryButton(text = if (onDetected != null) "填入规则" else "确认并保存规则", onClick = {
                    error = null
                    if (onDetected != null) {
                        if (vm.validForDraft(captured) && onDetected(captured)) close()
                        else error = "结果已失效或超出已确认范围，请重新检测"
                        return@PrimaryButton
                    }
                    vm.confirmPreview { outcome ->
                        when (outcome) {
                            ConfirmOutcome.Confirmed -> {
                                vm.toast("已保存「$appName」的规则，请在应用详情按需开启")
                                onConfirmed()
                                onDismiss()
                            }
                            is ConfirmOutcome.Refused -> error = outcome.message
                        }
                    }
                })
                Spacer(Modifier.size(6.dp))
                SecondaryButton(text = "取消", onClick = close)
            }
            failed != null && failed.packageName == packageName -> {
                DialogTitle("预览未完成")
                DialogBody(failed.failure.message)
                Spacer(Modifier.size(6.dp))
                PrimaryButton(text = "重新预览", onClick = {
                    error = null
                    attempted = false
                })
                Spacer(Modifier.size(6.dp))
                SecondaryButton(text = "关闭", onClick = close)
            }
            else -> {
                DialogTitle(if (onDetected == null) "通用识别预览" else "检测跳过按钮")
                DialogBody("本次预览已结束，请关闭后重新检测。")
                Spacer(Modifier.size(8.dp))
                SecondaryButton(text = "关闭", onClick = close)
            }
        }
    }
}

/** Region summary for a stored custom rule row. */
fun ruleRegionText(entity: RuleEntity): String = regionSummary(entity.regionSet())
