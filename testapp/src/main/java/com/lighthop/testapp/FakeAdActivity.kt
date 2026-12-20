package com.lighthop.testapp

import android.app.Activity
import android.os.Bundle
import android.widget.FrameLayout

/** An ordinary page that only looks like an ad splash page. It is not an allowed splash target. */
class FakeAdActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_fake_ad)
        val root = findViewById<FrameLayout>(R.id.fake_ad_root)
        val skip = TestViews.createSkipView(this, ButtonType.BUTTON, clickable = true)
        var presses = 0
        skip.setOnClickListener { presses++ }
        reportNegativeCheck { presses }
        TestViews.addSkipView(root, skip, ButtonPosition.TOP_RIGHT)
    }
}
