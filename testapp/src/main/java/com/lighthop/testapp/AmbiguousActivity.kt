package com.lighthop.testapp

import android.app.Activity
import android.os.Bundle
import android.widget.FrameLayout

/**
 * Two clickable buttons sharing the same stable ID: any recognition round must reject ambiguity.
 * Report actual button invocations independently of the service.
 */
class AmbiguousActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ambiguous)
        val root = findViewById<FrameLayout>(R.id.ambiguous_root)
        var presses = 0
        listOf(ButtonPosition.TOP_LEFT, ButtonPosition.TOP_RIGHT).forEach { position ->
            val skip = TestViews.createSkipView(this, ButtonType.BUTTON, clickable = true)
            skip.setOnClickListener {
                presses++
            }
            TestViews.addSkipView(root, skip, position)
        }
        reportNegativeCheck { presses }
    }
}
