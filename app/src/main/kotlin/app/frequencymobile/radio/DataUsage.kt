package app.frequencymobile.radio

import android.net.TrafficStats
import android.os.Process
import android.os.SystemClock
import java.util.Locale

internal enum class TrafficKind { PLAYBACK, PRELOAD, VERIFICATION, METADATA }
internal data class TrafficLabel(val kind: TrafficKind, val retry: Boolean = false)

internal class TrafficTotals {
    private val bytes = LongArray(TrafficKind.entries.size)
    private var failedBytes = 0L
    private var retryBytes = 0L
    private var failures = 0L

    @Synchronized fun received(label: TrafficLabel, count: Long, failed: Boolean) {
        if (count <= 0) return
        bytes[label.kind.ordinal] += count
        if (failed) failedBytes += count
        if (label.retry) retryBytes += count
    }

    @Synchronized fun failed() { failures++ }

    @Synchronized fun report(): String =
        "HTTP response data (completed/closed bodies):\n" +
            "Playback ${mb(bytes[TrafficKind.PLAYBACK.ordinal])} · Preload ${mb(bytes[TrafficKind.PRELOAD.ordinal])}\n" +
            "Scan/verification audio ${mb(bytes[TrafficKind.VERIFICATION.ordinal])} · Shared YouTube metadata ${mb(bytes[TrafficKind.METADATA.ordinal])}\n" +
            "Accounted HTTP ${mb(bytes.sum())} · HTTP/I/O failures $failures\n" +
            "Error-response data ${mb(failedBytes)} · Explicit audio retries ${mb(retryBytes)} (included above)"
}

private fun mb(bytes: Long) = String.format(Locale.ROOT, "%.2f MB", bytes / 1_000_000.0)

internal fun hourlyRate(bytes: Long?, durationMs: Long): String =
    if (bytes != null && durationMs >= 60_000)
        String.format(Locale.ROOT, "%.1f MB/h", bytes / 1_000_000.0 * 3_600_000 / durationMs)
    else "Pending"

internal data class ListeningSnapshot(val durationMs: Long, val bytes: Long?)

/** Count UID traffic only during intervals when audio is actually playing. */
internal class ListeningTraffic {
    private var since: Long? = null
    private var startBytes: Long? = null
    private var durationMs = 0L
    private var bytes = 0L
    private var valid = true
    val playing get() = since != null

    fun update(playing: Boolean, now: Long, reading: Long?) {
        if (playing == this.playing) return
        if (playing) {
            since = now
            startBytes = reading
        } else {
            val result = snapshot(now, reading)
            durationMs = result.durationMs
            bytes = result.bytes ?: 0L
            valid = result.bytes != null
            since = null
            startBytes = null
        }
    }

    fun snapshot(now: Long, reading: Long?): ListeningSnapshot {
        val beginning = since ?: return ListeningSnapshot(durationMs, bytes.takeIf { valid })
        val elapsed = (now - beginning).coerceAtLeast(0)
        val initial = startBytes
        val total = if (valid && initial != null && reading != null && reading >= initial)
            bytes + reading - initial else null
        return ListeningSnapshot(durationMs + elapsed, total)
    }
}

/** Process-session observations; no identifiers, URLs or persistent traffic history. */
internal object DataUsage {
    val totals = TrafficTotals()
    private var started = 0L
    private var sessionStartBytes: Long? = null
    private val listening = ListeningTraffic()

    private fun uidBytes(): Long? {
        val rx = TrafficStats.getUidRxBytes(Process.myUid())
        val tx = TrafficStats.getUidTxBytes(Process.myUid())
        return if (rx >= 0 && tx >= 0) rx + tx else null
    }

    @Synchronized fun start() {
        if (started != 0L) return
        started = SystemClock.elapsedRealtime()
        sessionStartBytes = uidBytes()
    }

    @JvmStatic @Synchronized fun playback(playing: Boolean) {
        if (playing == listening.playing) return
        listening.update(playing, SystemClock.elapsedRealtime(), uidBytes())
    }

    @JvmStatic @Synchronized fun report(): String {
        val now = SystemClock.elapsedRealtime()
        val duration = (now - started).coerceAtLeast(0)
        val reading = uidBytes()
        val active = listening.snapshot(now, reading)
        val start = sessionStartBytes
        val total = if (started > 0 && start != null && reading != null && reading >= start)
            reading - start else null
        return "Data usage · app session (all networks)\n" +
            "Session ${duration / 60_000} min · Listening ${active.durationMs / 60_000} min\n" +
            "Android UID total ${total?.let(::mb) ?: "unavailable"}\n" +
            "While playing: ${active.bytes?.let(::mb) ?: "unavailable"} · ${hourlyRate(active.bytes, active.durationMs)}\n" +
            "Session total per listening hour: ${hourlyRate(total, active.durationMs)} (includes tuning, scanning and idle traffic)\n" +
            totals.report() + "\nUID includes updates, directory, transport overhead and other app traffic."
    }
}
