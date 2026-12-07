package app.frequencymobile.radio

import java.io.IOException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal fun searchCandidates(root: JsonObject): List<VideoCandidate> {
    val contents = root.obj("contents") ?: throw IOException("Discovery returned no result page.")
    val primary = contents.obj("twoColumnSearchResultsRenderer")?.obj("primaryContents") ?: contents
    val sections = primary.obj("sectionListRenderer")?.array("contents")
        ?: throw IOException("The YouTube search response changed.")
    return sections.asSequence()
        .mapNotNull { (it as? JsonObject)?.obj("itemSectionRenderer")?.array("contents") }
        .flatMap { it.asSequence() }
        .mapNotNull { (it as? JsonObject)?.obj("videoRenderer") }
        .take(24)
        .mapNotNull(::videoCandidate)
        .distinctBy(VideoCandidate::id)
        .toList()
}

private fun videoCandidate(video: JsonObject): VideoCandidate? {
    val id = video.string("videoId")?.takeIf(VIDEO_ID::matches) ?: return null
    val duration = youtubeSeconds(video.obj("lengthText")?.readText()) ?: return null
    val title = video.obj("title")?.readText()?.takeIf(String::isNotBlank)?.take(240) ?: return null
    val owner = video.obj("ownerText") ?: video.obj("shortBylineText")
    val channelId = (owner?.array("runs")?.firstOrNull() as? JsonObject)
        ?.obj("navigationEndpoint")?.obj("browseEndpoint")?.string("browseId")
    val description = video.array("detailedMetadataSnippets").orEmpty()
        .mapNotNull { (it as? JsonObject)?.obj("snippetText")?.readText() }
        .joinToString(" ").take(650)
    return VideoCandidate(id, title, channelId?.take(80), owner?.readText()?.take(160), duration, description)
}

internal fun youtubeSeconds(text: String?): Long? {
    val segments = text?.trim()?.split(':') ?: return null
    if (segments.size !in 2..3 || segments.any { it.length !in 1..3 }) return null
    val parts = segments.map { it.toIntOrNull() ?: return null }
    if (parts[0] < 0 || parts.drop(1).any { it !in 0..59 }) return null
    return parts.fold(0L) { total, part -> total * 60 + part }.takeIf { it > 0 }
}

private fun JsonObject.obj(key: String) = get(key) as? JsonObject
private fun JsonObject.array(key: String) = get(key) as? JsonArray
private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.content
private fun JsonObject.readText(): String? = string("simpleText") ?: array("runs")
    ?.mapNotNull { (it as? JsonObject)?.string("text") }
    ?.joinToString("")
