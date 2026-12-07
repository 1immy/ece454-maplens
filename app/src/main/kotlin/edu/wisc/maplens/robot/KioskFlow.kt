package edu.wisc.maplens.robot

/**
 * The kiosk's screens in order, without any Android: someone walks up to temi by the
 * elevators, picks a room, follows temi there, and temi drives back to its dock.
 *
 * ```
 * IDLE ──choose──► CHOSEN ──follow──► GUIDING ⇄ DOOR ──arrived──► ARRIVED ──done / timeout──►
 *   ▲                │ back / idle timeout            │ cancel                               │
 *   └────────────────┴───────────── RETURNING ◄───────┴──────────────────────────────────────┘
 * ```
 * Times are seconds on any monotonic clock. The activity drives it and acts on [phase].
 */
class KioskFlow(
    /** Seconds at the room before temi heads home on its own. */
    private val returnSeconds: Double = 20.0,
    /** Seconds a chosen room waits for "Follow me" before the screen resets. */
    private val chosenIdleSeconds: Double = 60.0,
) {
    var phase = KioskPhase.IDLE
        private set

    /** The place being shown or guided to. */
    var placeKey: String? = null
        private set

    private var since = 0.0

    /** A room is picked (on temi's screen or from a paired phone). False while guiding. */
    fun choose(key: String, now: Double): Boolean {
        if (phase == KioskPhase.GUIDING || phase == KioskPhase.DOOR) return false
        placeKey = key
        enter(KioskPhase.CHOSEN, now)
        return true
    }

    /** "Follow me": guiding starts. */
    fun follow(now: Double): Boolean {
        if (phase != KioskPhase.CHOSEN) return false
        enter(KioskPhase.GUIDING, now)
        return true
    }

    /** The escort stopped at a door, or the door is open again. */
    fun door(open: Boolean, now: Double) {
        if (!open && phase == KioskPhase.GUIDING) enter(KioskPhase.DOOR, now)
        if (open && phase == KioskPhase.DOOR) enter(KioskPhase.GUIDING, now)
    }

    fun arrived(now: Double) {
        if (phase == KioskPhase.GUIDING || phase == KioskPhase.DOOR) enter(KioskPhase.ARRIVED, now)
    }

    /**
     * "Back" on a chosen room goes straight to idle (temi hasn't moved); "Stop" while guiding
     * or "Done" at the room sends temi home.
     */
    fun cancel(now: Double) {
        when (phase) {
            KioskPhase.CHOSEN -> reset(now)
            KioskPhase.GUIDING, KioskPhase.DOOR, KioskPhase.ARRIVED -> enter(
                KioskPhase.RETURNING,
                now
            )
            else -> Unit
        }
    }

    /**
     * temi heads back to its dock unasked: left standing somewhere idle, or done at a room.
     * False if it is busy guiding.
     */
    fun goHome(now: Double): Boolean {
        if (phase != KioskPhase.IDLE && phase != KioskPhase.ARRIVED) return false
        placeKey = null
        enter(KioskPhase.RETURNING, now)
        return true
    }

    /**
     * Back to the search right where temi is: "Wait, I need help" on the way home, or
     * "Take me somewhere else" at a room.
     */
    fun stay(now: Double) {
        if (phase == KioskPhase.RETURNING || phase == KioskPhase.ARRIVED) reset(now)
    }

    /** temi is back on its dock. */
    fun home(now: Double) {
        if (phase == KioskPhase.RETURNING) reset(now)
    }

    /**
     * Time passing. Returns true when the phase changed: an unattended chosen room resets, and
     * temi leaves the room for home after [returnSeconds].
     */
    fun tick(now: Double): Boolean {
        val waited = now - since
        return when {
            phase == KioskPhase.CHOSEN && waited >= chosenIdleSeconds -> {
                reset(now)
                true
            }
            phase == KioskPhase.ARRIVED && waited >= returnSeconds -> {
                enter(KioskPhase.RETURNING, now)
                true
            }
            else -> false
        }
    }

    /** Seconds left at the room before temi heads home, for the countdown. */
    fun secondsToReturn(now: Double): Int? =
        if (phase == KioskPhase.ARRIVED) {
            kotlin.math.ceil(returnSeconds - (now - since)).toInt().coerceAtLeast(0)
        } else {
            null
        }

    private fun reset(now: Double) {
        placeKey = null
        enter(KioskPhase.IDLE, now)
    }

    private fun enter(next: KioskPhase, now: Double) {
        phase = next
        since = now
    }
}
