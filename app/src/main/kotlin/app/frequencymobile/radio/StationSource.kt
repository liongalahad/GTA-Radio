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

internal fun StationRecord.recordPlayed(source: RankedSource, now: Long): StationRecord {
    if (primary?.video?.id == source.video.id) return copy(playedAt = now)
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
    data class Ineligible(val reason: String) : AudioCheck
    data class Retry(val reason: String) : AudioCheck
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
    invalidate: (StationRecord) -> Unit,
    findReplacement: suspend (StationRecord?) -> StationRecord,
): StationRecord {
    val source = previous?.primary
    if (previous?.status != SourceStatus.AVAILABLE || source == null) return findReplacement(previous)
    return when (val result = validate(source)) {
        is AudioCheck.Verified -> previous.copy(reason = "Audio endpoint verified",
            primary = if (result.match.video.id == source.video.id) source else result.match,
            playedAt = if (result.match.video.id == source.video.id) previous.playedAt else 0,
            validatedAt = now(), retryAfter = 0, attempts = 0)
        is AudioCheck.Retry -> throw TemporaryStationCheck(result.reason)
        is AudioCheck.Ineligible -> {
            val invalidated = previous.copy(status = SourceStatus.UNAVAILABLE, reason = result.reason,
                primary = null, playedAt = 0, validatedAt = 0, rejectedIds = previous.rejectedIds + source.video.id)
            invalidate(invalidated)
            findReplacement(invalidated)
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
