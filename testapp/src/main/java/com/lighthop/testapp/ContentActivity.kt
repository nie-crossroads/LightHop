package com.lighthop.testapp

import android.app.Activity
import android.os.Bundle
import android.widget.Button

/** Normal content page that deliberately reuses the splash skip button ID (negative sample). */
class ContentActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_content)
        findViewById<Button>(R.id.skip_btn).setOnClickListener {
            // Negative sample: a same-ID button on a non-splash page must never be triggered.
        }
    }
}
