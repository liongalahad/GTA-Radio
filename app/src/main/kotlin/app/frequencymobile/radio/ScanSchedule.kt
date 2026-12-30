package app.frequencymobile.radio

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal const val WEEK_MS = 7 * 24 * 60 * 60 * 1000L
internal const val MAX_ATTEMPTS_PER_CYCLE = 2

internal fun cycleDue(now: Long, lastFinished: Long, pending: Long): Boolean =
    pending != 0L || lastFinished == 0L || now < lastFinished || now - lastFinished >= WEEK_MS

internal fun needsCheck(now: Long, cycle: Long, checkedCycle: Long,
    retryAfter: Long, attempts: Int): Boolean =
    checkedCycle != cycle || retryAfter in 1..now && attempts < MAX_ATTEMPTS_PER_CYCLE

internal data class ScanStep(val station: MasterStation? = null, val waitUntil: Long = 0)

// Finish the first pass over missing stations before retrying any of them.
// A pending retry gets one bounded chance before we spend requests on saved stations.
internal fun SourceCatalogue.nextStep(stations: List<MasterStation>, now: Long,
    expedited: Set<String> = emptySet()): ScanStep {
    var best: MasterStation? = null
    var bestRank = Int.MAX_VALUE
    var wait = Long.MAX_VALUE
    for (station in stations) {
        val id = station.id
        val record = records[id]
        val missing = record?.status != SourceStatus.AVAILABLE || record.primary == null
        val checked = record?.checkedCycle == cycle
        if (record != null && checked) {
            if (record.retryAfter <= 0 || record.attempts >= MAX_ATTEMPTS_PER_CYCLE) continue
            if (id !in expedited && record.retryAfter > now) {
                if (missing) wait = minOf(wait, record.retryAfter)
                continue
            }
        }
        // Equal ranks keep scan order: the game list in reverse, with each game's
        // stations still in catalogue order. UI changes cannot reshuffle a running scan.
        val rank = when {
            !missing -> if (checked) 4 else 3
            !checked -> 0
            record.firstMiss != null -> 1
            else -> 2
        }
        if (rank < bestRank) {
            best = station
            bestRank = rank
        }
    }
    return if (bestRank >= 3 && wait != Long.MAX_VALUE) ScanStep(waitUntil = wait) else ScanStep(best)
}

internal fun SourceCatalogue.queuedRetries(): Set<String> = records.filterValues {
    it.checkedCycle == cycle && it.retryAfter > 0 && it.attempts < MAX_ATTEMPTS_PER_CYCLE
}.keys

internal fun StationRecord.connectivityFailure(): Boolean {
    if (retryAfter == 0L) return false
    val detail = reason.lowercase(java.util.Locale.ROOT)
    return listOf("dns lookup failed", "unknownhostexception", "timed out", "timeout", "connection failed",
        "connectexception", "tls failure", "no route to host", "network is unreachable", "socketexception",
        "http 500", "http 502", "http 503", "http 504").any { it in detail }
}

internal fun SourceCatalogue.dueRepairs(now: Long, order: Collection<String> = pendingRepairs) = order
    .filter { it in pendingRepairs && (records[it]?.retryAfter ?: 0) <= now }
    .sortedBy { visibleSource(it) != null }.take(3)

internal fun List<MasterStation>.reverseGameOrder(): List<MasterStation> =
    groupBy { it.game.id }.values.toList().asReversed().flatten()

// Optional work is strictly gated. A stale, empty or partial catalogue must not
// start an upgrade pass even when it contains a queue from an earlier installation.
internal fun SourceCatalogue.readyForExtras(expected: Int): Boolean =
    initialComplete && cycle == 0L && pendingRepairs.isEmpty() && pendingExtras.isNotEmpty() &&
        records.size == expected && records.values.fullyChecked()

// A compatible stream can disappear across many unrelated stations in one session.
// Count stations, never individual URLs. An isolated bad upload should not reset the client.
internal class ScanFailureRun {
    private val ids = linkedSetOf<String>()
    val canPair get() = ids.size < 2
    fun observe(id: String, record: StationRecord): List<String> {
        val temporary = record.retryAfter > 0 && (record.firstMiss == null || record.firstMissTemporary)
        if (!temporary || "HTTP 429" in record.reason || "AGE_RESTRICTED" in record.reason) {
            ids.clear()
            return emptyList()
        }
        ids.add(id)
        if (ids.size < 3) return emptyList()
        return ids.toList().also { ids.clear() }
    }
}

// Scan 2 may have deferred many valid leads until next week. Re-open only
// unresolved rows, keeping the active cycle's successful checkpoints.
internal fun SourceCatalogue.reopenMissing(): SourceCatalogue {
    val missing = records.filterValues { it.primary == null && "HTTP 429" !in it.reason &&
        "AGE_RESTRICTED" !in it.reason }.keys
    if (missing.isEmpty()) return this
    return copy(lastAttemptFinished = if (cycle == 0L) 0 else lastAttemptFinished,
        records = records.mapValues { (id, r) ->
            if (id !in missing) r else r.afterLead().copy(checkedCycle = 0, attempts = 0,
                retryAfter = 0, rejectedIds = emptySet())
        })
}

// Never mix first attempts, rescues, retries or saved rechecks in one batch.
internal fun SourceCatalogue.scanBatch(first: MasterStation, order: List<MasterStation>, now: Long,
    expedited: Set<String>): List<MasterStation> {
    val second = nextStep(order.filterNot { it.id == first.id }, now, expedited).station ?: return listOf(first)
    fun phase(id: String): Int {
        val r = records[id]
        val stage = when {
            r?.checkedCycle != cycle -> 0
            r.firstMiss != null -> 1
            else -> 2
        }
        return stage + if (visibleSource(id) != null) 3 else 0
    }
    return if (phase(first.id) == phase(second.id)) listOf(first, second) else listOf(first)
}

// Workers checkpoint independently. Recovery decisions are made once, in catalogue order.
// A rate limit cancels the other request without inventing a failure for that station.
internal suspend fun runScanBatch(stations: List<MasterStation>,
    check: suspend (MasterStation) -> StationRecord): List<Pair<MasterStation, StationRecord>> = coroutineScope {
    require(stations.size in 1..2 && stations.distinctBy { it.id }.size == stations.size)
    val done = Channel<Pair<MasterStation, StationRecord>>(stations.size)
    val jobs = stations.map { station ->
        launch {
            val result = try { check(station) } catch (error: Throwable) {
                done.close(error)
                throw error
            }
            done.send(station to result)
        }
    }
    val results = mutableListOf<Pair<MasterStation, StationRecord>>()
    for (i in stations.indices) {
        val pair = done.receive()
        results.add(pair)
        if ("HTTP 429" in pair.second.reason) {
            jobs.forEach { it.cancel() }
            return@coroutineScope listOf(pair)
        }
    }
    results.sortedBy { stations.indexOf(it.first) }
}
