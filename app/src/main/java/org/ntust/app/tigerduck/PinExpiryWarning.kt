package org.ntust.app.tigerduck

/**
 * A logcat warning at launch while the built-in certificate pins are within 30 days of their
 * earliest expiry ([BuildConfig.PIN_EXPIRY_EPOCH]), and an error once they have passed it.
 */
internal fun warnIfPinsNearExpiry() {
    val daysUntilExpiry =
        (BuildConfig.PIN_EXPIRY_EPOCH - System.currentTimeMillis()) /
                (24L * 60 * 60 * 1000)
    if (daysUntilExpiry in 0..30) {
        android.util.Log.w(
            "TigerDuckApp",
            "Built-in cert pins expire in $daysUntilExpiry day(s); rotate before lapse — " +
                    "past it a set falls back to system CA trust unless a TigerSync document extends it",
        )
    } else if (daysUntilExpiry < 0) {
        android.util.Log.e(
            "TigerDuckApp",
            "Built-in cert pins EXPIRED ${-daysUntilExpiry} day(s) ago — rotation overdue",
        )
    }
}
