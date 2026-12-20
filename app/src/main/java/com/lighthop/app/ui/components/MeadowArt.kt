package com.lighthop.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.scale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import com.lighthop.app.R
import com.lighthop.app.ui.theme.LightHopPalette
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp

@Composable
fun RabbitMark(size: Dp) {
    Image(
        painter = painterResource(R.drawable.ic_launcher_foreground),
        contentDescription = null,
        modifier = Modifier.size(size)
            .clip(RoundedCornerShape(size * 0.31f))
            .background(LightHopPalette.BrandMark)
            .scale(1.38f)
    )
}

/**
 * Local decorative illustration (moonlit hill and a leaping white rabbit). Purely decorative:
 * hidden from accessibility and fully offline. When the master switch is paused the palette
 * drops to desaturated grey tones.
 */
@Composable
fun MeadowArt(paused: Boolean, modifier: Modifier = Modifier) {
    val skyTop = if (paused) Color(0xFF23252C) else Color(0xFF1E2440)
    val skyBottom = if (paused) Color(0xFF2C2E36) else Color(0xFF3A2B45)
    val moon = if (paused) Color(0xFF8C8F99) else Color(0xFFFFE7B8)
    val hillBack = if (paused) Color(0xFF33363F) else Color(0xFF3B3160)
    val hillFront = if (paused) Color(0xFF3E414B) else Color(0xFF4A3B72)
    val rabbit = painterResource(R.drawable.ic_launcher_foreground)
    val star = if (paused) Color(0xFF6A6D77) else Color(0xFFFFD9A8)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(132.dp)
            .clip(RoundedCornerShape(26.dp))
            .clearAndSetSemantics {}
    ) {
        val w = size.width
        val h = size.height
        drawRect(Brush.verticalGradient(listOf(skyTop, skyBottom)))
        drawCircle(moon, radius = h * 0.17f, center = Offset(w * 0.80f, h * 0.30f))
        drawCircle(star, radius = h * 0.012f, center = Offset(w * 0.62f, h * 0.18f))
        drawCircle(star, radius = h * 0.009f, center = Offset(w * 0.90f, h * 0.52f))
        drawCircle(star, radius = h * 0.010f, center = Offset(w * 0.12f, h * 0.22f))

        val backHill = Path().apply {
            moveTo(0f, h * 0.74f)
            cubicTo(w * 0.22f, h * 0.52f, w * 0.46f, h * 0.72f, w * 0.64f, h * 0.66f)
            cubicTo(w * 0.80f, h * 0.61f, w * 0.92f, h * 0.70f, w, h * 0.68f)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        drawPath(backHill, hillBack)
        val frontHill = Path().apply {
            moveTo(0f, h * 0.88f)
            cubicTo(w * 0.28f, h * 0.72f, w * 0.62f, h * 0.92f, w, h * 0.80f)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        drawPath(frontHill, hillFront)

        // The adaptive foreground includes safe-zone padding around the rabbit.
        val side = minOf(h * 1.16f, w * 0.78f)
        val cx = w * 0.34f
        val cy = h * 0.47f
        drawOval(
            color = Color(0x30000000),
            topLeft = Offset(cx - side * 0.21f, cy + side * 0.31f),
            size = Size(side * 0.42f, side * 0.035f)
        )
        translate(cx - side / 2, cy - side / 2) {
            with(rabbit) { draw(Size(side, side)) }
        }
    }
}
