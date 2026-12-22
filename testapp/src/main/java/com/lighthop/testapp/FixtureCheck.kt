package com.lighthop.testapp

import android.app.Activity
import android.content.Intent

/** The fixture owns the counter; a missing reply must never be interpreted as zero. */
internal fun Activity.reportNegativeCheck(presses: () -> Int) {
    val token = intent.getLongExtra("splashCheck", 0L)
    if (token <= 0) return
    window.decorView.postDelayed({
        sendBroadcast(
            Intent("com.lighthop.testapp.SPLASH_CHECK")
                .setPackage(BuildConfig.RESULT_PACKAGE)
                .putExtra("splashCheck", token)
                .putExtra("presses", presses())
                .putExtra("foreground", hasWindowFocus() && !isFinishing && !isDestroyed)
        )
    }, 1500L)
}
