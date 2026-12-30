package app.frequencymobile.radio

internal class RecoveryGates {
    var playback = PlaybackRecovery(10_000L)
    val discovery = PlaybackRecovery(120_000L)
}

internal class PlaybackRecovery(private val cooldown: Long = 10_000L) {
    private var failedId: String? = null
    private var failedAt = 0L
    private var nextAllowed = 0L

    fun success(id: String) {
        if (id == failedId) failedId = null
    }

    fun remaining(now: Long) = (nextAllowed - now).coerceAtLeast(0L)

    fun reset(now: Long): Boolean {
        if (remaining(now) > 0) return false
        failedId = null
        nextAllowed = now + cooldown
        return true
    }

    fun failed(id: String, now: Long, incompatible: Boolean = false): Boolean {
        if (now < nextAllowed) return false
        if (incompatible || (failedId == id && now - failedAt in 0L..30_000L)) return reset(now)
        failedId = id
        failedAt = now
        return false
    }
}

internal class ScanBackoff {
    private var step = 0
    fun recovered() { step = 0 }
    fun nextMinutes() = when (step++) { 0 -> 2; 1 -> 5; else -> 15 }
}

internal fun refreshReason(idleMs: Long, networkChanged: Boolean): String? = when {
    networkChanged -> "network changed"
    idleMs >= 1_800_000L -> "idle for 30 min"
    else -> null
}

/** Count failed stations, never individual URLs, background checks or preload errors. */
internal class StationFailures {
    private var previous: String? = null
    private var lastFailure = 0L
    private var resetAllowedAt = 0L

    fun playing() { previous = null }

    // Share the existing one-minute cooldown with the cross-station safety net.
    fun retryOriginal(now: Long): Boolean {
        if (now < resetAllowedAt) return false
        previous = null
        resetAllowedAt = now + 60_000L
        return true
    }

    fun needsReset(station: String, now: Long): Boolean {
        val consecutive = previous != null && previous != station && now - lastFailure in 0L..120_000L
        previous = station
        lastFailure = now
        return consecutive && retryOriginal(now)
    }
}
