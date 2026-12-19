package com.lighthop.testapp

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import kotlin.random.Random

enum class ButtonPosition { TOP_LEFT, TOP_RIGHT, LEFT_LOW, RIGHT_LOW, CENTER }

enum class ButtonType { BUTTON, IMAGE_BUTTON, TEXT_VIEW, CUSTOM }

/** Self-drawn style clickable view used to verify that custom classes are never matched. */
class CustomSkipView(context: Context) : View(context) {
    init {
        isClickable = true
    }
}

object TestViews {
    const val SKIP_ID_NAME = "skip_btn"

    fun randomPosition(): ButtonPosition {
        val pool = listOf(
            ButtonPosition.LEFT_LOW,
            ButtonPosition.TOP_RIGHT,
            ButtonPosition.TOP_LEFT,
            ButtonPosition.RIGHT_LOW
        )
        return pool[Random.nextInt(pool.size)]
    }

    /** Creates a skip-like control whose resource ID is com.lighthop.testapp:id/skip_btn. */
    fun createSkipView(context: Context, type: ButtonType, clickable: Boolean): View {
        val view: View = when (type) {
            ButtonType.BUTTON -> Button(context).apply { text = "跳过" }
            ButtonType.IMAGE_BUTTON -> ImageButton(context).apply {
                setImageResource(android.R.drawable.ic_media_play)
            }
            ButtonType.TEXT_VIEW -> TextView(context).apply {
                text = "跳过"
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                textSize = 15f
                setPadding(dp(context, 22), dp(context, 10), dp(context, 22), dp(context, 10))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#FF733A"))
                    cornerRadius = dp(context, 22).toFloat()
                }
            }
            ButtonType.CUSTOM -> CustomSkipView(context)
        }
        view.id = R.id.skip_btn
        view.isClickable = clickable
        view.isFocusable = clickable
        return view
    }

    fun addSkipView(root: FrameLayout, view: View, position: ButtonPosition) {
        val context = root.context
        val margins = when (position) {
            ButtonPosition.TOP_LEFT -> intArrayOf(dp(context, 20), dp(context, 72), 0, 0)
            ButtonPosition.TOP_RIGHT -> intArrayOf(0, dp(context, 72), dp(context, 20), 0)
            ButtonPosition.LEFT_LOW -> intArrayOf(dp(context, 20), 0, 0, dp(context, 150))
            ButtonPosition.RIGHT_LOW -> intArrayOf(0, 0, dp(context, 20), dp(context, 150))
            ButtonPosition.CENTER -> intArrayOf(0, 0, 0, 0)
        }
        val gravity = when (position) {
            ButtonPosition.TOP_LEFT -> Gravity.TOP or Gravity.START
            ButtonPosition.TOP_RIGHT -> Gravity.TOP or Gravity.END
            ButtonPosition.LEFT_LOW -> Gravity.BOTTOM or Gravity.START
            ButtonPosition.RIGHT_LOW -> Gravity.BOTTOM or Gravity.END
            ButtonPosition.CENTER -> Gravity.CENTER
        }
        val params = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            gravity
        )
        params.setMargins(margins[0], margins[1], margins[2], margins[3])
        root.addView(view, params)
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()
}
