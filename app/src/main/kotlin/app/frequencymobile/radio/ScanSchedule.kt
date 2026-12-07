package app.frequencymobile.radio

internal const val WEEK_MS = 7 * 24 * 60 * 60 * 1000L
internal const val MAX_ATTEMPTS_PER_CYCLE = 2

internal fun cycleDue(now: Long, lastFinished: Long, pending: Long): Boolean =
    pending != 0L || lastFinished == 0L || now < lastFinished || now - lastFinished >= WEEK_MS

internal fun needsCheck(now: Long, cycle: Long, checkedCycle: Long,
    retryAfter: Long, attempts: Int): Boolean =
    checkedCycle != cycle || retryAfter in 1..now && attempts < MAX_ATTEMPTS_PER_CYCLE
