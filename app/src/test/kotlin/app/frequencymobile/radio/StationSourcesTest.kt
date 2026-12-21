package app.frequencymobile.radio

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class StationSourcesTest {
    private val ids = listOf("Fixture0001", "Fixture0002", "Fixture0003")
    private fun verified(id: String) = AudioCheck.Verified(RankedSource(
        VideoCandidate(id, "Radio", null, null, 500), 95, 500, 0.0, "test"))

    @Test fun allStationsHaveOneToThreeDistinctIds() {
        val assets = File("src/main/assets")
        val catalog = Json.parseToJsonElement(File(assets, "catalog.json").readText()).jsonArray
        val keys = catalog.flatMap { game ->
            val prefix = game.jsonObject.getValue("id").jsonPrimitive.content
            game.jsonObject.getValue("stations").jsonArray.map {
                prefix + "/" + it.jsonObject.getValue("id").jsonPrimitive.content
            }
        }.toSet()
        assertEquals(165, keys.size)
        val data = StationSources.parse(File(assets, "station-sources.json").readText(), keys)
        assertEquals(keys, data.stations.keys)
        assertEquals(listOf("yGq7Edtl-ps", "gAZ1KuHHMrw"), data.stations["vi/fuck-marry-murder"])
    }

    @Test fun invalidUpdatesCannotReplaceDirectory() {
        for (row in listOf(emptyList(), ids + "Fixture0004", ids + ids, listOf(ids[0], ids[0]),
            listOf("https://youtube.com"), listOf("bad"))) {
            val text = Json.encodeToString(StationSources(1, mapOf("a" to row)))
            assertThrows(IllegalArgumentException::class.java) { StationSources.parse(text, setOf("a")) }
        }
        val partial = Json.encodeToString(StationSources(2, mapOf("a" to ids)))
        assertThrows(IllegalArgumentException::class.java) { StationSources.parse(partial, setOf("a", "b")) }
    }

    @Test fun stopsAtFirstSuccessOrFallsThroughAfterThreeFailures() = runBlocking {
        for (success in 0..3) {
            val seen = mutableListOf<String>()
            val match = firstDirectoryMatch(ids, mutableSetOf(), validate = {
                seen.add(it)
                when {
                    it == ids.getOrNull(success) -> verified(it)
                    it == ids[0] -> AudioCheck.Retry("timeout")
                    else -> AudioCheck.Ineligible("unavailable")
                }
            })
            assertEquals(ids.take(success + 1), seen)
            assertEquals(ids.getOrNull(success), match?.video?.id)
        }
    }

    @Test fun skipsRejectedAndFailedBuffers() = runBlocking {
        val seen = mutableListOf<String>()
        val match = firstDirectoryMatch(ids, mutableSetOf(ids.first()), validate = {
            seen.add(it)
            verified(it)
        }, accept = { it.video.id == ids.last() })
        assertEquals(ids.drop(1), seen)
        assertEquals(ids.last(), match?.video?.id)
    }
}
