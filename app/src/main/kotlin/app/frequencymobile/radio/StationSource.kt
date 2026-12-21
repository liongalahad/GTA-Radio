package app.frequencymobile.radio

import java.io.IOException
import kotlinx.serialization.Serializable

@Serializable
internal enum class SourceStatus { AVAILABLE, UNAVAILABLE }

@Serializable
internal data class StationRecord(
    val status: SourceStatus,
    val reason: String,
    val primary: RankedSource? = null,
    val alternatives: List<RankedSource> = emptyList(),
    val discoveredAt: Long = 0,
    val validatedAt: Long = 0,
    val playedAt: Long = 0,
    val checkedCycle: Long = 0,
    val retryAfter: Long = 0,
    val attempts: Int = 0,
    val rejectedIds: Set<String> = emptySet(),
)

internal fun StationRecord?.retryCheck(reason: String, cycle: Long, until: Long): StationRecord {
    val count = if (this?.checkedCycle == cycle) attempts + 1 else 1
    return (this ?: StationRecord(SourceStatus.UNAVAILABLE, reason))
        .copy(reason = reason, retryAfter = until, attempts = count)
}

internal fun StationRecord.missingSabr() =
    status == SourceStatus.UNAVAILABLE && primary == null && reason.contains("SABR") &&
        !reason.contains("AGE_RESTRICTED") && !reason.contains("HTTP 429")

internal fun SourceCatalogue.sabrRetries(offset: Int = 0): List<String> {
    val ids = records.filterValues { it.missingSabr() }.keys.toList()
    if (ids.isEmpty()) return emptyList()
    val start = offset.mod(ids.size)
    return (ids.drop(start) + ids.take(start)).take(3)
}

internal fun Collection<StationRecord>.fullyChecked() = isNotEmpty() && all { it.retryAfter == 0L && it.status == SourceStatus.AVAILABLE && it.primary != null }

internal fun StationRecord.recordPlayed(source: RankedSource, now: Long): StationRecord {

    return copy(
        status = SourceStatus.AVAILABLE,
        reason = "Last played source",
        primary = source,
        alternatives = (listOfNotNull(primary) + alternatives)
            .filterNot { it.video.id == source.video.id }.distinctBy { it.video.id }.take(6),
        rejectedIds = rejectedIds - source.video.id,
        playedAt = now,
        validatedAt = now,
        retryAfter = 0,
        attempts = 0,
    )
}

internal sealed interface AudioCheck {
    data class Verified(val match: RankedSource) : AudioCheck
    data class Ineligible(val reason: String, val confirmedMismatch: Boolean = false) : AudioCheck
    data class Retry(val reason: String) : AudioCheck
}

internal fun lookupDetail(directory: String?, candidate: String?, empty: Boolean): String {
    val outcome = if (empty) "No high-confidence match" else "No compatible audio"
    return listOfNotNull(outcome, directory?.let { "Directory: $it" },
        candidate?.let { "Search: $it" }).joinToString(" · ")
}

internal class TemporaryStationCheck(val detail: String) : IOException(detail)

internal suspend fun firstBufferedReplacement(
    candidates: List<RankedSource>,
    tried: MutableSet<String>,
    validate: suspend (RankedSource) -> AudioCheck,
    buffer: suspend (RankedSource) -> Boolean,
): RankedSource? {
    for (candidate in candidates) {
        if (!tried.add(candidate.video.id)) continue
        val verified = validate(candidate) as? AudioCheck.Verified ?: continue
        if (buffer(verified.match)) return verified.match
    }
    return null
}

internal suspend fun recheckStation(
    previous: StationRecord?,
    now: () -> Long,
    validate: suspend (RankedSource) -> AudioCheck,
    findReplacement: suspend (StationRecord?) -> StationRecord,
): StationRecord {
    val source = previous?.primary
    if (previous?.status != SourceStatus.AVAILABLE || source == null) return findReplacement(previous)
    return when (val result = validate(source)) {
        is AudioCheck.Verified -> if (previous.playedAt > 0 && result.match.video.id != source.video.id) {
            previous.copy(reason = "Saved preference retained · fallback verified",
                alternatives = (listOf(result.match) + previous.alternatives)
                    .distinctBy { it.video.id }.take(6), retryAfter = 0, attempts = 0)
        } else previous.copy(reason = "Audio endpoint verified",
            primary = if (result.match.video.id == source.video.id) source else result.match,
            playedAt = if (result.match.video.id == source.video.id) previous.playedAt else 0,
            validatedAt = now(), retryAfter = 0, attempts = 0)
        is AudioCheck.Retry -> throw TemporaryStationCheck(result.reason)
        is AudioCheck.Ineligible -> {
            val invalidated = previous.copy(status = SourceStatus.UNAVAILABLE, reason = result.reason,
                primary = null, playedAt = 0, validatedAt = 0, rejectedIds = previous.rejectedIds + source.video.id)
            // Exclude this recording only inside the lookup. Publish one final decision.
            val replacement = findReplacement(invalidated)
            if (replacement.status == SourceStatus.AVAILABLE && replacement.primary != null) {
                if (previous.playedAt > 0 && !result.confirmedMismatch) {
                    previous.copy(reason = "Saved preference retained · fallback verified",
                        alternatives = (listOf(replacement.primary) + replacement.alternatives + previous.alternatives)
                            .filterNot { it.video.id == source.video.id }.distinctBy { it.video.id }.take(6),
                        retryAfter = 0, attempts = 0)
                } else replacement
            } else if (result.confirmedMismatch && replacement.reason.startsWith("No high-confidence match")) {
                replacement
            } else {
                throw TemporaryStationCheck("Retained previous recording · " + replacement.reason)
            }
        }
    }
}

@Serializable
internal data class SourceCatalogue(
    val version: Int = 1,
    val directoryVersion: Int = 0,
    val records: Map<String, StationRecord> = emptyMap(),
    val initialComplete: Boolean = false,
    val cycle: Long = 0,
    val lastAttemptFinished: Long = 0,
    val lastSuccessfulCheck: Long = 0,
    val pendingRepairs: Set<String> = emptySet(),
) {
    fun visibleSource(id: String): RankedSource? =
        records[id]?.takeIf { it.status == SourceStatus.AVAILABLE }?.primary

    fun visibleStationIds(): Set<String> =
        records.filterValues { it.status == SourceStatus.AVAILABLE && it.primary != null }.keys

    fun scanProgress(requested: Boolean): ScanProgress? {
        if (!requested || initialComplete && cycle == 0L) return null
        val checked = if (cycle == 0L) 0 else records.values.count { it.checkedCycle == cycle }
        return ScanProgress(checked, visibleStationIds().size)
    }
}

internal data class ScanProgress(val checked: Int, val available: Int)
