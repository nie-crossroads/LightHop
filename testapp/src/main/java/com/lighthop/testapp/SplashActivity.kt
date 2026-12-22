package com.lighthop.testapp

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat

/**
 * Controlled splash page. Button position is random on a normal launch and can be pinned with
 * [EXTRA_POSITION] for regression tests.
 *
 * Extra fixtures used by P2 execution tests (all optional, defaults keep P1 behaviour):
 * - [EXTRA_TARGET]: CONTENT (default) opens ContentActivity on skip click, OTHER opens an
 *   unrelated page, STAY performs the click without navigating (no post-click evidence).
 * - [EXTRA_CLICKABLE_AFTER_MS]: the skip button stays non-clickable for this long, then becomes
 *   clickable without any text matching.
 * - [EXTRA_NOISE]: periodically updates an unrelated TextView to generate dense content events.
 * - [EXTRA_EXTRA_NODES]: adds sibling views to push the tree past the node budget.
 * - [EXTRA_CONTENT_CHECK]: token forwarded so ContentActivity reports how it was opened.
 */
class SplashActivity : Activity() {
    private var skipPresses = 0
    private var target = TARGET_CONTENT
    private var contentCheck = 0L
    private val handler = Handler(Looper.getMainLooper())
    private var noiseRunnable: Runnable? = null
    private var moveReceiver: BroadcastReceiver? = null
    private var checkToken = 0L
    private var checkSent = false
    private val sendCheck = Runnable { sendCheckReport() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_splash)
        val root = findViewById<FrameLayout>(R.id.splash_root)

        val ticker = root.findViewById<TextView>(R.id.splash_ticker)
        // A restored or rotated Activity is not a fresh splash launch.
        if (savedInstanceState != null) ticker.id = android.view.View.NO_ID

        val position = intent.getStringExtra(EXTRA_POSITION)
            ?.let { raw -> ButtonPosition.entries.firstOrNull { it.name == raw } }
            ?: TestViews.randomPosition()
        val type = intent.getStringExtra(EXTRA_TYPE)
            ?.let { raw -> ButtonType.entries.firstOrNull { it.name == raw } }
            ?: ButtonType.BUTTON
        val clickable = intent.getBooleanExtra(EXTRA_CLICKABLE, true)
        val clickableAfterMs = intent.getLongExtra(EXTRA_CLICKABLE_AFTER_MS, 0L)
        target = intent.getStringExtra(EXTRA_TARGET) ?: TARGET_CONTENT
        contentCheck = intent.getLongExtra(EXTRA_CONTENT_CHECK, 0L)

        val extraNodes = intent.getIntExtra(EXTRA_EXTRA_NODES, 0).coerceIn(0, 300)
        repeat(extraNodes) { index ->
            root.addView(TextView(this).apply { text = getString(R.string.fixture_item, index) })
        }

        val skip = TestViews.createSkipView(this, type, clickable)
        if (clickable) {
            skip.setOnClickListener { onSkipPressed() }
        }
        if (clickable && clickableAfterMs > 0L) {
            // setOnClickListener makes the view clickable; force it back until the delay elapses.
            skip.isClickable = false
            skip.isFocusable = false
            handler.postDelayed({
                skip.isClickable = true
                skip.isFocusable = true
                // Force a content update so the engine re-reads the page after the button becomes
                // clickable without relying on any text matching.
                ticker.setText(R.string.fixture_ready)
            }, clickableAfterMs)
        }
        TestViews.addSkipView(root, skip, position)

        // Start outside the test policy. Move the actual node and leave a
        // different clickable control behind to detect any stale-position click.
        if (target == "MOVE" && contentCheck > 0L) {
            // The host explicitly acknowledges the first OUT_OF_REGION scan.
            // A fixed delay can expire before the initial window event arrives.
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (intent.getLongExtra(EXTRA_CONTENT_CHECK, 0L) != contentCheck) return
                    unregisterReceiver(this)
                    moveReceiver = null
                    root.removeView(skip)
                    val decoy = Button(this@SplashActivity).apply {
                        setOnClickListener { startContent(openedBySkip = false) }
                    }
                    TestViews.addSkipView(root, decoy, position)
                    TestViews.addSkipView(root, skip, ButtonPosition.TOP_RIGHT)
                    ticker.setText(R.string.fixture_moved)
                }
            }
            ContextCompat.registerReceiver(
                this, receiver, IntentFilter("$packageName.MOVE"),
                "${BuildConfig.RESULT_PACKAGE}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION", null,
                ContextCompat.RECEIVER_EXPORTED
            )
            moveReceiver = receiver
        }

        // Same Activity and window, but the ordinary page no longer carries
        // the splash marker. The same-ID button is now a negative fixture.
        if (target == "REUSE") {
            skip.isClickable = false
            handler.postDelayed({
                ticker.id = android.view.View.NO_ID
                skip.isClickable = true
                ticker.setText(R.string.fixture_content)
            }, 700)
        }

        findViewById<Button>(R.id.enter_content).setOnClickListener { startContent(openedBySkip = false) }

        if (intent.getBooleanExtra(EXTRA_NOISE, false)) {
            var tick = 0
            val runnable = object : Runnable {
                override fun run() {
                    tick += 1
                    ticker.text = getString(R.string.fixture_tick, tick)
                    handler.postDelayed(this, 20L)
                }
            }
            noiseRunnable = runnable
            handler.postDelayed(runnable, 20L)
        }

        // Only an instrumented launch requests this one-shot answer. The host must
        // receive a positive result, so a dead fixture cannot masquerade as zero clicks.
        // STAY and OTHER must report from the click callback only. A launch timer
        // could otherwise fire before a delayed click and permanently report zero.
        val check = intent.getLongExtra("splashCheck", 0L)
        if (check > 0L) {
            checkToken = check
            if (target != TARGET_STAY && target != TARGET_OTHER) {
                // Negative fixtures remain under observation for the entire 5s rule.
                handler.postDelayed(sendCheck, 5400L)
            }
        }
    }

    private fun sendCheckReport() {
        if (checkSent || checkToken <= 0L) return
        checkSent = true
        sendBroadcast(
            Intent("com.lighthop.testapp.SPLASH_CHECK")
                .setPackage(BuildConfig.RESULT_PACKAGE)
                .putExtra("splashCheck", checkToken)
                .putExtra("presses", skipPresses)
                .putExtra("foreground", hasWindowFocus() && !isFinishing && !isDestroyed)
        )
    }

    override fun onRestart() {
        super.onRestart()
        if (target == "RETURN" && contentCheck > 0) {
            checkToken = contentCheck
            handler.postDelayed(sendCheck, 1000)
        }
    }

    override fun onDestroy() {
        moveReceiver?.let { unregisterReceiver(it) }
        noiseRunnable?.let { handler.removeCallbacks(it) }
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun onSkipPressed() {
        skipPresses += 1
        if (checkToken > 0L && !checkSent) {
            handler.removeCallbacks(sendCheck)
            handler.postDelayed(sendCheck, 500L)
        }
        when (target) {
            TARGET_CONTENT, "RETURN", "MOVE" -> startContent(openedBySkip = true)
            TARGET_OTHER -> startActivity(Intent(this, FakeAdActivity::class.java))
            // TARGET_STAY: the click is accepted but the splash page never leaves.
        }
    }

    private fun startContent(openedBySkip: Boolean) {
        startActivity(
            Intent(this, ContentActivity::class.java)
                .putExtra("returnToSplash", target == "RETURN")
                .putExtra(ContentActivity.EXTRA_OPENED_BY_SKIP, openedBySkip)
                .putExtra(ContentActivity.EXTRA_SKIP_PRESSES, skipPresses)
                .putExtra(ContentActivity.EXTRA_CONTENT_CHECK, contentCheck)
        )
    }

    companion object {
        const val EXTRA_POSITION = "pos"
        const val EXTRA_TYPE = "type"
        const val EXTRA_CLICKABLE = "clickable"
        const val EXTRA_CLICKABLE_AFTER_MS = "clickableAfterMs"
        const val EXTRA_TARGET = "target"
        const val EXTRA_NOISE = "noise"
        const val EXTRA_EXTRA_NODES = "extraNodes"
        const val EXTRA_CONTENT_CHECK = "contentCheck"

        const val TARGET_CONTENT = "CONTENT"
        const val TARGET_STAY = "STAY"
        const val TARGET_OTHER = "OTHER"
    }
}
