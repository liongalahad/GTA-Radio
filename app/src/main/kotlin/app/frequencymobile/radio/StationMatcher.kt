package app.frequencymobile.radio

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

internal data class GameIdentity(val id: String, val title: String, val aliases: List<String>)
internal data class MasterStation(
    val id: String,
    val game: GameIdentity,
    val name: String,
    val aliases: List<String>,
    val references: List<Long>,
    val edition: String?,
)

@Serializable
internal data class VideoCandidate(
    val id: String,
    val title: String,
    val channelId: String?,
    val channel: String?,
    val seconds: Long,
    val description: String = "",
)

@Serializable
internal data class RankedSource(
    val video: VideoCandidate,
    val score: Int,
    val referenceSeconds: Long,
    val deviation: Double,
    val evidence: String,
)

internal val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")

internal fun stationWords(text: String): String {
    return Normalizer.normalize(text, Normalizer.Form.NFKD).lowercase(Locale.ROOT)
        .replace(Regex("\\p{M}"), "")
        .replace(Regex("['’]"), "")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()
        .replace(Regex("\\bgrand theft auto\\b"), "gta")
        .replace(Regex("\\bgta ?(iii|ii|iv|vi|v|i|[1-6])\\b")) {
            "gta " + when (val number = it.groupValues[1]) {
                "i" -> "1"
                "ii" -> "2"
                "iii" -> "3"
                "iv" -> "4"
                "v" -> "5"
                "vi" -> "6"
                else -> number
            }
        }
}

internal fun durationReferences(full: Long, ranges: List<Pair<Long, Long>>): List<Long> {
    val sorted = ranges.map { (start, end) -> start.coerceIn(0, full) to end.coerceIn(0, full) }
        .filter { (start, end) -> end > start }.sortedBy { it.first }
    var skipped = 0L
    var end = 0L
    for ((start, nextEnd) in sorted) {
        skipped += (nextEnd - maxOf(start, end)).coerceAtLeast(0)
        end = maxOf(end, nextEnd)
    }
    val effective = full - skipped
    return if (effective in 1 until full) listOf(full, effective) else listOf(full)
}

internal class StationMatcher(games: List<GameIdentity>, stations: List<MasterStation>) {
    private val gameTerms = games.flatMap { game ->
        game.aliases.map(::stationWords).distinct().map { it to game.id }
    }.sortedByDescending { it.first.length }

    private val stationTerms = stations.associate { station ->
        station.id to (listOf(station.name) + station.aliases).map(::stationWords).distinct()
            .filter(String::isNotBlank).sortedByDescending(String::length)
    }

    private val rejected = Regex(
        "\\b(gameplay|reaction|remix|mashup|cover version|fan made|short clip|excerpt|extended loop|" +
            "music only|songs only|no djs?|no ads|no commercials|commercials only|ads only|track only|" +
            "song only|isolated commercial|advert compilation|instrumental cover)\\b",
    )
    private val complete = Regex("\\b(full|complete|entire|uncut|original broadcast|with dj|with commercials)\\b")
    private val radio = Regex("\\b(radio|broadcast|station|fm|am)\\b")
    private val eflc = Regex("\\b(eflc|episodes from liberty city)\\b")
    private val episodes = Regex("\\b(tlad|tbogt|the lost and damned|the ballad of gay tony)\\b")

    fun untried(station: MasterStation, candidates: Collection<VideoCandidate>, tried: Set<String>) =
        rank(station, candidates.filterNot { it.id in tried })

    fun rank(station: MasterStation, candidates: Collection<VideoCandidate>): List<RankedSource> =
        candidates.distinctBy(VideoCandidate::id).mapNotNull { score(station, it) }
            .sortedWith(compareByDescending<RankedSource> { durationPriority(station, it) }
                .thenByDescending { it.score }.thenBy { it.deviation }.thenBy { it.video.id })

    private fun durationPriority(station: MasterStation, match: RankedSource): Int = when {
        abs(match.video.seconds - station.references.first()) <= 1 -> 2
        abs(match.video.seconds - match.referenceSeconds) <= 1 -> 1
        else -> 0
    }

    fun ambiguous(station: MasterStation, ranked: List<RankedSource>): Boolean {
        val first = ranked.firstOrNull() ?: return false
        val next = ranked.drop(1).firstOrNull { candidate ->
            !(first.score >= 90 && candidate.score >= 90 &&
                first.referenceSeconds == candidate.referenceSeconds &&
                first.video.seconds == candidate.video.seconds)
        } ?: return false
        if (durationPriority(station, first) != durationPriority(station, next)) return false
        if (first.deviation == 0.0 && next.deviation != 0.0) return false
        return first.score - next.score <= 2 && abs(first.deviation - next.deviation) <= .01
    }

    fun score(station: MasterStation, video: VideoCandidate): RankedSource? {
        if (!VIDEO_ID.matches(video.id) || video.seconds <= 0) return null
        // The full podcast title masks a letter and labels a GTA 5 Easter egg in parentheses.
        val title = if (station.id == "vi/fuck-marry-murder" && video.id == "yGq7Edtl-ps") {
            stationWords(video.title.removeSuffix("(GTA 5 Easter Eggs)")
                .replace("F*ck", "Fuck", ignoreCase = true))
        } else stationWords(video.title)
        val description = stationWords(video.description)
        if (rejected.containsMatchIn(title) || Regex("\\b(song|track) removed\\b").containsMatchIn(description)) return null
        val names = stationTerms.getValue(station.id)
        val stationEvidence = names.firstOrNull { title.hasPhrase(it) } ?: return null
        // Station names such as Vice City FM are excluded before checking game identity.
        val titleWithoutStation = " $title ".replace(" $stationEvidence ", " ").trim()
        val titleGames = detectGames(titleWithoutStation)
        val gameEvidence = if (titleGames.isNotEmpty()) titleGames else detectGames(description)
        if (gameEvidence != setOf(station.game.id)) return null
        val episodeLabel = "$titleWithoutStation " + if (titleGames.isEmpty()) description else ""
        if (station.edition == "iv-combined" && eflc.containsMatchIn(episodeLabel)) {
            if (!episodeLabel.hasPhrase("gta 4") || episodes.containsMatchIn(episodeLabel)
                || abs(video.seconds - station.references.first()).toDouble() / station.references.first() > .01) return null
        } else if (station.game.id == "iv") {
            if (station.edition == "eflc" && (!eflc.containsMatchIn(episodeLabel)
                    || episodes.containsMatchIn(episodeLabel))) return null
            if (station.edition != "eflc" && (eflc.containsMatchIn(episodeLabel)
                    || episodes.containsMatchIn(episodeLabel))) return null
        }
        val reference = station.references.minBy { abs(video.seconds - it).toDouble() / it }
        val deviation = abs(video.seconds - reference).toDouble() / reference
        val full = complete.containsMatchIn(title) ||
            (complete.containsMatchIn(description) && radio.containsMatchIn(description))
        if (deviation > .20 || (deviation > .10 && !full)) return null
        val durationPoints = (25 - 100 * deviation).roundToInt().coerceAtLeast(0)
        val completeness = if (full) 10 else if (radio.containsMatchIn(title)) 5 else 0
        val points = (if (titleGames.isEmpty()) 27 else 30) + 30 + durationPoints + completeness
        if (points < 80) return null
        return RankedSource(video, points, reference, deviation,
            "Game in ${if (titleGames.isEmpty()) "description" else "title"}, station match, " +
                "$durationPoints/25 duration, $completeness/10 full-broadcast evidence")
    }

    private fun detectGames(text: String): Set<String> {
        var remainder = " $text "
        val identified = mutableSetOf<String>()
        for ((term, id) in gameTerms) {
            val padded = " $term "
            if (padded in remainder) {
                identified.add(id)
                remainder = remainder.replace(padded, " ")
            }
        }
        return identified
    }

    private fun String.hasPhrase(term: String) = " $term " in " $this "
}
