package com.lighthop.app.ui.components

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lighthop.app.ui.theme.LightHopPalette

fun parseHexColor(hex: String, fallback: Color = LightHopPalette.Primary): Color = try {
    Color(AndroidColor.parseColor(hex))
} catch (_: Exception) {
    fallback
}

@Composable
fun MonogramTile(label: String, colorHex: String, size: Dp = 40.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(13.dp))
            .background(parseHexColor(colorHex)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label.take(2),
            color = Color.White,
            fontSize = if (label.length > 1) 14.sp else 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

@Composable
fun LhTopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (onBack != null) 8.dp else 20.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回",
                    tint = LightHopPalette.Text
                )
            }
            Spacer(Modifier.width(2.dp))
        }
        Text(
            text = title,
            color = LightHopPalette.Text,
            fontSize = if (onBack != null) 21.sp else 25.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        actions()
    }
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 18.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = title, color = LightHopPalette.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        trailing?.invoke()
    }
}

@Composable
fun LhCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(21.dp))
            .background(LightHopPalette.Surface)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        content = content
    )
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = LightHopPalette.Primary,
            contentColor = LightHopPalette.OnPrimary,
            disabledContainerColor = LightHopPalette.Rule,
            disabledContentColor = LightHopPalette.Muted
        )
    ) {
        Text(text = text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, LightHopPalette.Outline),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = LightHopPalette.Surface,
            contentColor = LightHopPalette.Text
        )
    ) {
        Text(text = text, fontSize = 15.sp)
    }
}

@Composable
fun TextAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    TextButton(onClick = onClick, enabled = enabled, modifier = modifier) {
        Text(text = text, color = if (enabled) LightHopPalette.AccentText else LightHopPalette.Muted, fontSize = 14.sp)
    }
}

@Composable
fun LhSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, label: String? = null) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = Modifier
            .semantics {
                role = Role.Switch
                if (label != null) contentDescription = label
            },
        colors = SwitchDefaults.colors(
            checkedThumbColor = LightHopPalette.OnPrimary,
            checkedTrackColor = LightHopPalette.Primary,
            uncheckedThumbColor = LightHopPalette.Muted,
            uncheckedTrackColor = LightHopPalette.Rule,
            uncheckedBorderColor = LightHopPalette.Muted
        )
    )
}

@Composable
fun SettingRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val base = modifier
        .fillMaxWidth()
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(horizontal = 16.dp, vertical = 13.dp)
    Row(modifier = base, verticalAlignment = Alignment.CenterVertically) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, color = LightHopPalette.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(text = subtitle, color = LightHopPalette.Muted, fontSize = 12.5.sp, lineHeight = 18.sp)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            trailing()
        }
    }
}

@Composable
fun LhChip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val background = if (selected) LightHopPalette.Tint else LightHopPalette.Surface
    val content = if (selected) LightHopPalette.AccentText else LightHopPalette.Muted
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(30.dp))
            .background(background)
            .border(1.dp, if (selected) LightHopPalette.Primary else LightHopPalette.Outline, RoundedCornerShape(30.dp))
            .semantics { this.selected = selected }
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 42.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selected) {
            Icon(Icons.Filled.Check, contentDescription = null, tint = content, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(text = text, color = content, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun SearchField(value: String, onValueChange: (String) -> Unit, placeholder: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(LightHopPalette.Surface)
            .border(1.dp, LightHopPalette.Rule, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(color = LightHopPalette.Text, fontSize = 14.sp),
            cursorBrush = SolidColor(LightHopPalette.Primary),
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = placeholder },
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text(text = placeholder, color = LightHopPalette.Muted, fontSize = 14.sp)
                }
                inner()
            }
        )
    }
}

@Composable
fun NoticeBanner(text: String, modifier: Modifier = Modifier, accent: Boolean = false) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (accent) LightHopPalette.Tint else LightHopPalette.Raised)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text(
            text = text,
            color = if (accent) LightHopPalette.AccentText else LightHopPalette.Muted,
            fontSize = 13.sp,
            lineHeight = 19.sp
        )
    }
}

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(21.dp))
            .background(LightHopPalette.Surface)
            .padding(horizontal = 20.dp, vertical = 28.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, color = LightHopPalette.Muted, fontSize = 14.sp)
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    body: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissText: String = "取消",
    danger: Boolean = false
) {
    LhDialog(onDismiss = onDismiss) {
        DialogTitle(title)
        DialogBody(body)
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = onConfirm,
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (danger) Color(0xFFFF8585) else LightHopPalette.Primary,
                contentColor = LightHopPalette.OnPrimary
            )
        ) {
            Text(confirmText, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(10.dp))
        SecondaryButton(text = dismissText, onClick = onDismiss)
    }
}

@Composable
fun MessageDialog(
    title: String,
    body: @Composable ColumnScope.() -> Unit,
    onDismiss: () -> Unit,
    confirmText: String = "知道了",
    onConfirm: (() -> Unit)? = null
) {
    LhDialog(onDismiss = onDismiss) {
        DialogTitle(title)
        body()
        Spacer(Modifier.height(12.dp))
        SecondaryButton(text = confirmText, onClick = onConfirm ?: onDismiss)
    }
}

@Composable
fun FieldLabel(text: String) {
    Text(
        text = text,
        color = LightHopPalette.Muted,
        fontSize = 13.sp,
        modifier = Modifier.padding(bottom = 6.dp)
    )
}

@Composable
fun LhField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    enabled: Boolean = true,
    singleLine: Boolean = true,
    testTag: String? = null
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(LightHopPalette.Background)
            .border(1.dp, LightHopPalette.Rule, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = singleLine,
            textStyle = TextStyle(color = if (enabled) LightHopPalette.Text else LightHopPalette.Muted, fontSize = 14.sp),
            cursorBrush = SolidColor(LightHopPalette.Primary),
            modifier = Modifier
                .fillMaxWidth()
                .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
            decorationBox = { inner ->
                if (value.isEmpty() && placeholder.isNotEmpty()) {
                    Text(text = placeholder, color = LightHopPalette.Muted.copy(alpha = 0.7f), fontSize = 14.sp)
                }
                inner()
            }
        )
    }
}
