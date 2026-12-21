package com.lighthop.app.ui.debug

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lighthop.app.core.diagnostics.ProbeState
import com.lighthop.app.core.diagnostics.RecognitionProbe
import com.lighthop.app.ui.theme.LightHopPalette

/**
 * Debug build only: shows counts, booleans and fixed reason enums from the recognition probe.
 * Never renders package names, activity names, node fields or event text.
 */
@Composable
fun DebugProbePanel(probe: ProbeState) {
    if (probe == ProbeState()) return
    Spacer(Modifier.height(16.dp))
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(21.dp))
            .background(LightHopPalette.Surface)
            .padding(horizontal = 18.dp, vertical = 16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "调试观测（仅调试构建）",
                color = LightHopPalette.Text,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "以下仅为计数、布尔值与固定原因枚举，不含任何页面内容。",
                color = LightHopPalette.Muted,
                fontSize = 12.sp
            )
            Spacer(Modifier.height(2.dp))
            ProbeRow("服务连接 / 断开", "${probe.serviceConnections} / ${probe.serviceDisconnects}")
            ProbeRow("目标应用事件", probe.targetPackageEvents.toString())
            ProbeRow("开窗 / 内容变化", "${probe.windowStateEvents} / ${probe.contentChangeEvents}")
            ProbeRow("页面身份 / 窗口标识", "${flag(probe.pageIdentityObserved)} / ${flag(probe.windowIdentityObserved)}")
            ProbeRow("缺失窗口标识事件", probe.missingWindowIdentityEvents.toString())
            ProbeRow("会话数 / 扫描次数", "${probe.sessionsStarted} / ${probe.scans}")
            ProbeRow("唯一候选次数", probe.candidateDecisions.toString())
            ProbeRow("复核扫描 / 复核候选", "${probe.verifications} / ${probe.verificationCandidates}")
            ProbeRow("最近复核原因", probe.lastVerificationReason?.name ?: "—")
            ProbeRow("点击提交 / 确认成功 / 未确认", "${probe.actionsSubmitted} / ${probe.actionsConfirmed} / ${probe.actionsUnconfirmed}")
            ProbeRow("最近未确认原因", probe.lastUnconfirmedReason?.name ?: "—")
            ProbeRow("未确认原因统计", formatCounts(probe.unconfirmedReasons))
            ProbeRow("最近节点数", probe.lastNodeCount.toString())
            ProbeRow("最近扫描完整 / 窗口有效", "${flag(probe.lastScanComplete)} / ${flag(probe.lastWindowBoundsValid)}")
            ProbeRow("最近扫描原因", probe.lastScanReason?.name ?: "—")
            ProbeRow("最近结果", probe.lastOutcomeKind?.name ?: "—")
            ProbeRow("最近结果原因", probe.lastOutcomeReason?.name ?: "—")
            ProbeRow("拒绝结果统计", formatCounts(probe.rejectedOutcomes))
            ProbeRow("取消结果统计", formatCounts(probe.cancelledOutcomes))
            ProbeRow("策略版本", probe.lastPolicyVersion?.toString() ?: "—")
            TextButton(onClick = { RecognitionProbe.startForTests() }) {
                Text(text = "重置观测", color = LightHopPalette.AccentText, fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun ProbeRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            color = LightHopPalette.Muted,
            fontSize = 12.5.sp,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            color = LightHopPalette.Text,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

private fun flag(value: Boolean?): String = when (value) {
    true -> "是"
    false -> "否"
    null -> "—"
}

private fun formatCounts(counts: Map<*, Int>): String =
    if (counts.isEmpty()) "—" else counts.entries.joinToString(", ") { "${it.key}=${it.value}" }
