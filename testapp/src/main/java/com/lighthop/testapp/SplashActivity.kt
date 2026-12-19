package com.lighthop.testapp

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.FrameLayout

/**
 * Controlled splash page. Button position is random on a normal launch and can be pinned with
 * [EXTRA_POSITION] for regression tests.
 */
class SplashActivity : Activity() {
    private var buttonPresses = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_splash)
        val root = findViewById<FrameLayout>(R.id.splash_root)

        val position = intent.getStringExtra(EXTRA_POSITION)
            ?.let { raw -> ButtonPosition.entries.firstOrNull { it.name == raw } }
            ?: TestViews.randomPosition()
        val type = intent.getStringExtra(EXTRA_TYPE)
            ?.let { raw -> ButtonType.entries.firstOrNull { it.name == raw } }
            ?: ButtonType.BUTTON
        val clickable = intent.getBooleanExtra(EXTRA_CLICKABLE, true)

        val skip = TestViews.createSkipView(this, type, clickable)
        if (clickable) {
            skip.setOnClickListener { openContent() }
        }
        TestViews.addSkipView(root, skip, position)

        findViewById<Button>(R.id.enter_content).setOnClickListener { openContent() }

        // Only an instrumented launch requests this one-shot answer. The host must
        // receive a positive result, so a dead fixture cannot masquerade as zero clicks.
        val check = intent.getLongExtra("splashCheck", 0L)
        if (check > 0L) {
            root.postDelayed({
                sendBroadcast(
                    Intent("com.lighthop.testapp.SPLASH_CHECK")
                        .setPackage("com.lighthop.app")
                        .putExtra("splashCheck", check)
                        .putExtra("presses", buttonPresses)
                        .putExtra("foreground", hasWindowFocus() && !isFinishing && !isDestroyed)
                )
            }, 1200L)
        }
    }

    private fun openContent() {
        buttonPresses++
        startActivity(Intent(this, ContentActivity::class.java))
    }

    companion object {
        const val EXTRA_POSITION = "pos"
        const val EXTRA_TYPE = "type"
        const val EXTRA_CLICKABLE = "clickable"
    }
}
