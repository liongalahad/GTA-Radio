package app.frequencymobile.radio

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class StationSources(val version: Int, val stations: Map<String, List<String>>) {
    companion object {
        fun parse(text: String, expected: Set<String>): StationSources {
            val data = Json.decodeFromString<StationSources>(text)
            require(data.version > 0 && data.stations.keys == expected)
            val seen = mutableSetOf<String>()
            for (ids in data.stations.values) {
                require(ids.size in 1..3 && ids.all { VIDEO_ID.matches(it) && seen.add(it) })
            }
            return data
        }
    }
}

// Only IDs from the app's own catalogue are accepted. Never persist stream URLs.
internal class SourceDirectory(app: Context, private val expected: Set<String>) {
    private val prefs = app.getSharedPreferences("source_directory", Context.MODE_PRIVATE)
    private val bundled = app.assets.open("station-sources.json").bufferedReader().use {
        StationSources.parse(it.readText(), expected)
    }
    @Volatile var current = prefs.getString("data", null)?.let {
        runCatching { StationSources.parse(it, expected) }.getOrNull()
    }?.takeIf { it.version > bundled.version } ?: bundled
        private set

    @Volatile var lastRefreshResult = "Not attempted this session"
        private set

    fun refreshIfDue(now: Long) {
        val next = prefs.getLong("next", 0)
        if (next - now in 1..WEEK_MS) {
            lastRefreshResult = "Using saved directory (refresh not due)"
            return
        }
        val branch = "main"
        val url = "https://raw.githubusercontent.com/liongalahad/GTA-Radio/$branch/app/src/main/assets/station-sources.json"
        lastRefreshResult = "Checking"
        try {
            val connection = URL(url).openConnection() as HttpURLConnection
            val text = try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 3000
                connection.readTimeout = 4000
                val code = connection.responseCode
                if (code != 200) {
                    lastRefreshResult = "HTTP $code · retained saved directory"
                    throw java.io.IOException("Directory HTTP error")
                }
                connection.inputStream.bufferedReader().use { reader ->
                    val buffer = CharArray(4096)
                    buildString {
                        while (true) {
                            val count = reader.read(buffer)
                            if (count < 0) break
                            require(length + count <= 65536)
                            append(buffer, 0, count)
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
            val fetched = StationSources.parse(text, expected)
            val edit = prefs.edit().putLong("next", now + WEEK_MS)
            if (fetched.version > current.version) {
                current = fetched
                edit.putString("data", text)
            }
            edit.apply()
            lastRefreshResult = "HTTP 200 · directory v${current.version}"
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (!lastRefreshResult.startsWith("HTTP ")) lastRefreshResult = "${networkError(error)} · retained saved directory"
            // Keep the last usable directory. Delay another GitHub attempt for an hour.
            prefs.edit().putLong("next", now + 3_600_000L).apply()
        }
    }
}

// Try one listed recording per missing station. The scheduler persists the miss before
// moving on, so a killed process cannot lose the rescue queue or burn a retry twice.
internal suspend fun checkLead(previous: StationRecord?, cycle: Long, ids: List<String>,
    now: () -> Long, validate: suspend (String) -> AudioCheck): StationRecord? {
    if (cycle == 0L || previous?.checkedCycle == cycle || previous?.primary != null) return null
    val id = ids.firstOrNull { it !in previous?.rejectedIds.orEmpty() } ?: return null
    val check = validate(id)
    val time = now()
    if (check is AudioCheck.Verified) return StationRecord(SourceStatus.AVAILABLE,
        "Directory audio verified", check.match,
        alternatives = previous?.alternatives.orEmpty().filterNot { it.video.id == id }.take(3),
        discoveredAt = time, validatedAt = time)
    val reason = when (check) {
        is AudioCheck.Retry -> check.reason
        is AudioCheck.Ineligible -> check.reason
        is AudioCheck.Verified -> error("Already verified")
    }
    if ("HTTP 429" in reason) throw TemporaryStationCheck(reason)
    return (previous ?: StationRecord(SourceStatus.UNAVAILABLE, reason)).copy(
        status = SourceStatus.UNAVAILABLE, reason = reason, primary = null, playedAt = 0, validatedAt = 0,
        firstMiss = id, firstMissTemporary = check is AudioCheck.Retry,
        retryAfter = time.coerceAtLeast(1), attempts = 0)
}

internal suspend fun firstDirectoryMatch(
    ids: List<String>, tried: MutableSet<String>,
    validate: suspend (String) -> AudioCheck,
    failed: (AudioCheck) -> Unit = {},
    accept: suspend (RankedSource) -> Boolean = { true },
): RankedSource? {
    for (id in ids.take(3)) {
        if (!tried.add(id)) continue
        when (val check = validate(id)) {
            is AudioCheck.Verified -> if (accept(check.match)) return check.match
            is AudioCheck.Retry -> {
                if ("HTTP 429" in check.reason) throw TemporaryStationCheck(check.reason)
                failed(check)
            }
            else -> failed(check)
        }
    }
    return null
}
