package com.lighthop.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** Draw only the APK's own resource off-screen. No launcher or screen capture. */
@RunWith(AndroidJUnit4::class)
class LauncherIconTest {
    @Test
    fun rabbitStaysCenteredInsideAdaptiveMask() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val icon = context.getDrawable(context.applicationInfo.icon) as AdaptiveIconDrawable
        val size = 216
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, size, size)
        icon.draw(Canvas(bitmap))

        var count = 0
        var sumX = 0L
        var sumY = 0L
        var maxRadiusSquared = 0.0
        for (y in 0 until size) {
            for (x in 0 until size) {
                val pixel = bitmap.getPixel(x, y)
                if (Color.alpha(pixel) < 240 || Color.green(pixel) < 230 || Color.blue(pixel) < 230) continue
                count++
                sumX += x
                sumY += y
                val dx = x + 0.5 - size / 2
                val dy = y + 0.5 - size / 2
                maxRadiusSquared = maxOf(maxRadiusSquared, dx * dx + dy * dy)
            }
        }
        bitmap.recycle()
        // A 72-unit visible area maps to 216 pixels. Check both silhouette area and
        // visual center so that clipping one side cannot make a misplaced mark pass.
        val fraction = count.toDouble() / (size * size)
        assertTrue("white fraction=$fraction", fraction in 0.27..0.32)
        val offsetX = (sumX.toDouble() / count + 0.5) / size - 0.5
        val offsetY = (sumY.toDouble() / count + 0.5) / size - 0.5
        val metrics = "icon offsetX=$offsetX offsetY=$offsetY whiteFraction=$fraction"
        instrumentation.sendStatus(2, Bundle().apply { putString("iconMetrics", metrics) })
        assertTrue(metrics, abs(offsetX) < 0.03 && abs(offsetY) < 0.03)
        assertTrue("rabbit outside safe zone", maxRadiusSquared <= 99.0 * 99.0)
    }
}
