package com.lighthop.testapp

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Button

/**
 * Normal content page that deliberately reuses the splash skip button ID (negative sample).
 * When launched by the instrumented fixture it reports how it was opened so the host can
 * verify that only the splash skip node was clicked once.
 */
class ContentActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_content)
        var presses = 0
        findViewById<Button>(R.id.skip_btn).setOnClickListener { presses++ }
        reportNegativeCheck { presses }
        if (intent.getBooleanExtra("returnToSplash", false)) {
            window.decorView.postDelayed({ finish() }, 3500L)
        }

        val check = intent.getLongExtra(EXTRA_CONTENT_CHECK, 0L)
        if (check > 0L) {
            sendBroadcast(
                Intent(ACTION_CONTENT_OPENED)
                    .setPackage(BuildConfig.RESULT_PACKAGE)
                    .putExtra("contentCheck", check)
                    .putExtra("openedBySkip", intent.getBooleanExtra(EXTRA_OPENED_BY_SKIP, false))
                    .putExtra("skipPresses", intent.getIntExtra(EXTRA_SKIP_PRESSES, -1))
            )
        }
    }

    companion object {
        const val ACTION_CONTENT_OPENED = "com.lighthop.testapp.CONTENT_OPENED"
        const val EXTRA_OPENED_BY_SKIP = "openedBySkip"
        const val EXTRA_SKIP_PRESSES = "skipPresses"
        const val EXTRA_CONTENT_CHECK = "contentCheck"
    }
}
