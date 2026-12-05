package edu.wisc.maplens.temi

import android.os.SystemClock

/**
 * Whether a paired phone may drive temi and change its map (Developer → temi map creation).
 * Staff turn it on in temi's setup, and it turns itself off after [WINDOW_MS], so a visitor
 * who scans temi's code can't drive it or wipe its map.
 */
object KioskDev {
    private const val WINDOW_MS = 30 * 60 * 1000L

    @Volatile private var until = 0L

    val allowed: Boolean get() = SystemClock.elapsedRealtime() < until

    /** Minutes left, or 0. */
    val minutesLeft: Int
        get() = ((until - SystemClock.elapsedRealtime()) / 60_000L + 1)
            .toInt().takeIf { allowed } ?: 0

    fun allow(on: Boolean) {
        until = if (on) SystemClock.elapsedRealtime() + WINDOW_MS else 0L
    }
}
