package com.lighthop.app.ui

import com.lighthop.app.core.matcher.RejectReason
import com.lighthop.app.core.stats.StatsMath
import java.time.ZoneId

/** Human readable, fixed labels for rejection reasons (no page data involved). */
fun RejectReason.label(): String = when (this) {
    RejectReason.PACKAGE_NOT_ALLOWED -> "应用未开启或未获批准"
    RejectReason.NOT_SPLASH_PAGE -> "不是已验证的启动页或缺少启动页标记"
    RejectReason.EXPIRED -> "已超过检测时长"
    RejectReason.INCOMPLETE_SCAN -> "控件树不完整，无法确认唯一"
    RejectReason.INVALID_BOUNDS -> "控件或窗口范围无效"
    RejectReason.NO_MATCH -> "未找到符合条件的控件"
    RejectReason.NOT_CLICKABLE -> "目标不可点击"
    RejectReason.OUT_OF_REGION -> "目标不在所选区域"
    RejectReason.AMBIGUOUS -> "存在多个候选，放弃点击"
    RejectReason.CONFLICT -> "多条规则指向不同目标"
    RejectReason.STALE_WINDOW -> "页面或窗口已变化"
    RejectReason.BUDGET_EXHAUSTED -> "本次识别次数已用尽"
    RejectReason.SCAN_FAILED -> "读取页面失败"
    RejectReason.POLICY_CHANGED -> "规则已更新，会话取消"
    RejectReason.SERVICE_PAUSED -> "自动跳过已暂停"
    RejectReason.SERVICE_DISCONNECTED -> "无障碍服务已断开"
    RejectReason.CLICK_REFUSED -> "系统拒绝点击请求"
    RejectReason.CLICK_FAILED -> "点击未能完成"
    RejectReason.CONFIRMATION_TIMEOUT -> "已尝试点击，但未观察到内容页"
    RejectReason.NO_POST_CONDITION -> "缺少成功确认条件，未计成功"
    RejectReason.ACTION_UNAVAILABLE -> "当前构建不提供点击"
}

fun recordTimeText(
    occurredAtMs: Long,
    today: Long,
    nowMs: Long,
    zone: ZoneId = ZoneId.systemDefault()
): String {
    val day = StatsMath.localDay(occurredAtMs, zone)
    val deltaMs = nowMs - occurredAtMs
    return if (day == today && deltaMs in 0 until 60 * 60 * 1000L) {
        val minutes = deltaMs / 60_000L
        if (minutes <= 0) "刚刚" else "$minutes 分钟前"
    } else {
        StatsMath.timeLabel(occurredAtMs, zone)
    }
}
