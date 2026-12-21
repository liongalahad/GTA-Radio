package app.frequencymobile.radio

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.SystemClock
import android.util.LruCache
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.ExtractedStream
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.StreamResolveException
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.models.YouTubeClient
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import com.google.common.util.concurrent.ListenableFuture
import java.util.function.Function

@UnstableApi
class YouTubeRadioApplication : Application(), RadioDiscovery {
    private val youtube by lazy { YouTubeClientConnection(getSystemService(ConnectivityManager::class.java)) }
    private val discovery by lazy { StationDiscovery(this, youtube) }
    private val playbackScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var warmVideoIds = emptyList<String>()
    private var warming: Job? = null

    override fun source(stationId: String) = discovery.availableSource(stationId)?.let {
        RadioDiscovery.Source(it.video.id, it.video.seconds * 1_000L)
    }
    override fun checkedSource(stationId: String, videoId: String) =
        discovery.checkedSource(stationId, videoId)
    override fun recordings(stationId: String, excluded: Set<String>, includePreferred: Boolean) =
        discovery.recordings(stationId, excluded, includePreferred)
    override fun localCatalogue() = discovery.localCatalogue()
    override fun availableStationIds() = discovery.availableStationIds()
    override fun requestScan(preferredGame: String, favourites: Set<String>) =
        discovery.requestScan(preferredGame, favourites)
    override fun updatePriority(preferredGame: String, favourites: Set<String>) =
        discovery.updatePriority(preferredGame, favourites)
    override fun setInUse(owner: Any, inUse: Boolean) = discovery.setInUse(owner, inUse)
    override fun recoveredGeneration() = discovery.recoveredGeneration
    override fun playbackState(videoId: String?, playing: Boolean, loading: Boolean) =
        youtube.playbackState(videoId, playing, loading)
    override fun warmStationUrls(videoIds: List<String>) {
        val targets = videoIds.distinct()
        if (targets == warmVideoIds) return
        warmVideoIds = targets
        warming?.cancel()
        warming = if (targets.isEmpty()) null else playbackScope.launch {
            delay(650)
            while (true) {
                for (target in targets) {
                    try {
                        youtube.warmAudio(target)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Let discovery and actual playback handle failures.
                    }
                }
                delay(20_000)
            }
        }
    }
    override fun scanRequested() = discovery.scanRequested()
    override fun catalogueRestoring() = discovery.catalogueRestoring()
    override fun initialScanComplete() = discovery.initialScanComplete()
    override fun addDiscoveryListener(listener: Runnable) = discovery.addListener(listener)
    override fun removeDiscoveryListener(listener: Runnable) = discovery.removeListener(listener)
    override fun recordPlayback(stationId: String, videoId: String) = discovery.recordPlayback(stationId, videoId)
    override fun reassessSource(stationId: String, videoId: String,
        buffer: Function<RadioDiscovery.Source, ListenableFuture<Boolean>>) =
        discovery.reassessSource(stationId, videoId, buffer)
    override fun playbackFormat(videoId: String) = youtube.playbackFormat(videoId)
    override fun discoveryStatus() = discovery.status()
    override fun discoveryProgress() = discovery.progressText()
    override fun scanProgress() = discovery.scanProgress()
    override fun discoveryReport(compact: Boolean) = discovery.report(compact)

    override fun mediaSourceFactory() = ProgressiveMediaSource.Factory(DataSource.Factory {
        val resolver = StationResolver()
        val stream = ResolvingDataSource(
            RangedAudioDataSource(youtube.dataSources.createDataSource()), resolver,
        )
        object : DataSource by stream {
            override fun open(dataSpec: DataSpec): Long {
                try {
                    return stream.open(dataSpec)
                } catch (error: HttpDataSource.InvalidResponseCodeException) {
                    // A rejected cached URL can be renewed once without changing stations.
                    if ((error.responseCode != 403 && error.responseCode != 410) || !resolver.forgetUrl()) {
                        throw error
                    }
                    stream.close()
                    return stream.open(dataSpec)
                }
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                try {
                    return stream.read(buffer, offset, length)
                } catch (error: HttpDataSource.InvalidResponseCodeException) {
                    if (error.responseCode == 403 || error.responseCode == 410) resolver.forgetUrl()
                    throw error
                }
            }
        }
    }).setLoadErrorHandlingPolicy(object : androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy() {
        override fun getRetryDelayMsFor(info: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            val failure = generateSequence<Throwable>(info.exception) { it.cause }.take(6)
                .filterIsInstance<SourceUnavailable>().firstOrNull()
            if (failure != null && (failure.incompatible || info.errorCount >= 2))
                return androidx.media3.common.C.TIME_UNSET
            return super.getRetryDelayMsFor(info)
        }
    }).setContinueLoadingCheckIntervalBytes(64 * 1024)

    private inner class StationResolver : ResolvingDataSource.Resolver {
        private var audio: YouTubeClientConnection.AudioUrl? = null

        override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
            audio = null
            val uri = dataSpec.uri
            if (uri.scheme != "ytstation" || uri.host != "catalog" || uri.pathSegments.size != 2) {
                throw IOException("Invalid station source.")
            }
            val videoId = uri.getQueryParameter("video")?.takeIf(VIDEO_ID::matches)
                ?: throw IOException("This station has no validated source.")
            val resolved = runBlocking { youtube.playbackUrl(videoId, uri.pathSegments.joinToString("/")) }
            audio = resolved
            val spec = youtube.resolved(dataSpec, resolved.stream)
            val plan = audioRangePlan(resolved.stream) ?: return spec
            return spec.buildUpon().setCustomData(plan).build()
        }

        fun forgetUrl(): Boolean {
            val rejected = audio ?: return false
            youtube.forgetUrl(rejected)
            return rejected.fromCache
        }
    }
}

internal class SourceUnavailable(message: String, val permanent: Boolean, val reconnectable: Boolean = false, val incompatible: Boolean = false) : IOException(message)

private fun audioRangePlan(stream: ExtractedStream): AudioRangePlan? {
    val length = stream.contentLengthBytes?.takeIf { it > 0 } ?: return null
    val chunkSize = if (stream.requireBoundedRange || stream.useRangeChunks) {
        stream.rangeChunkSizeBytes.coerceIn(64 * 1024L, 1024 * 1024L)
    } else {
        256 * 1024L
    }
    return AudioRangePlan(length, chunkSize, stream.requireBoundedRange)
}

@UnstableApi
internal class YouTubeClientConnection(private val connectivity: ConnectivityManager?) {
    val requestLocale = youtubeLocale(Locale.getDefault())
    private inner class Session {
        var users = 0
        val http = HttpClient(OkHttp) {
            install(HttpTimeout) {
                requestTimeoutMillis = 12_000
                connectTimeoutMillis = 8_000
                socketTimeoutMillis = 10_000
            }
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        val tube = InnerTube(http).apply { locale = requestLocale }
        private val cipher = YouTubeCipherService(http)
        val extractor = InnerTubeExtractor(YtConfigParserImpl(http, tube, cipherService = cipher), cipher, tube)
    }
    private val sessionLock = Any()
    private var session = Session()
    private val gates = RecoveryGates()
    @Volatile var scanResets = 0
        private set
    @Volatile var resets = 0
        private set

    private suspend fun <T> withSession(action: suspend (Session) -> T): T {
        val current = synchronized(sessionLock) { session.also { it.users++ } }
        try {
            return action(current)
        } finally {
            val retired = synchronized(sessionLock) { --current.users == 0 && current !== session }
            if (retired) current.http.close()
        }
    }

    @Volatile private var activeId: String? = null
    @Volatile var loading = false
        private set
    private var playing = false
    private var idleSince = SystemClock.elapsedRealtime()
    private var lastNetwork = connectivity?.activeNetwork
    private var pendingReason: String? = null
    private val log = PlaybackDiagnostics.shared

    fun playbackState(id: String?, isPlaying: Boolean, busy: Boolean) {
        synchronized(sessionLock) {
            activeId = id
            loading = busy
            val now = SystemClock.elapsedRealtime()
            if (playing && !isPlaying) idleSince = now
            if (!playing && (busy || isPlaying)) {
                pendingReason = refreshReason(now - idleSince, false) ?: pendingReason
                idleSince = now
            }
            playing = isPlaying
        }
    }

    private fun rotate(station: String, reason: String, id: String? = null,
        incompatible: Boolean = false, expected: Session? = null): Boolean {
        val start = SystemClock.elapsedRealtime()
        val retired = synchronized(sessionLock) {
            if (expected != null && expected !== session) return true
            if (id != null && activeId != id) return false
            if (station == "Scan" && loading) return false
            val recovery = if (station == "Scan") gates.discovery else gates.playback
            val wait = recovery.remaining(start)
            if (wait > 0) {
                log.record(station, "Refresh skipped · cooldown ${(wait + 999) / 1000}s")
                return false
            }
            if (id == null) recovery.reset(start)
            else if (!recovery.failed(id, start, incompatible)) return false
            val old = session
            session = Session()
            cache.evictAll()
            pendingReason = null
            if (station == "Scan") scanResets++
            resets++
            old.takeIf { it.users == 0 }
        }
        retired?.http?.close()
        log.record(station, "YouTube session refreshed · $reason · ${SystemClock.elapsedRealtime() - start} ms")
        return true
    }

    fun refreshForScan() = rotate("Scan", "three failed checks")

    suspend fun playbackUrl(id: String, station: String): AudioUrl {
        if (activeId != id) return audioUrl(id) // background preload
        val network = connectivity?.activeNetwork
        val reason = synchronized(sessionLock) {
            val changed = network != null && lastNetwork != null && network != lastNetwork
            if (network != null) lastNetwork = network
            val why = refreshReason(0, changed) ?: pendingReason
            pendingReason = null
            why
        }
        val refreshed = reason != null && rotate(station, reason)
        val original = synchronized(sessionLock) { session }
        val start = SystemClock.elapsedRealtime()
        return withTimeoutOrNull(8_000L) {
            try {
                foregroundUrl(id, false).also { synchronized(sessionLock) { gates.playback.success(id) } }
            } catch (error: SourceUnavailable) {
                if (!error.reconnectable || activeId != id) throw error
                if (!refreshed && !rotate(station, error.message.orEmpty(), id, error.incompatible, original)) throw error
                if (activeId != id) throw error
                log.record(station, "Retrying original recording")
                try {
                    foregroundUrl(id, true).also {
                        log.record(station, "Stream resolved after refresh · ${SystemClock.elapsedRealtime() - start} ms")
                    }
                } catch (e: IOException) {
                    log.record(station, "Retry failed · " + (if (e is SourceUnavailable) e.message else e.javaClass.simpleName))
                    throw e
                }
            }
        } ?: throw java.net.SocketTimeoutException("Station lookup timed out")
    }

    private val cache = LruCache<CacheKey, CachedStream>(24)
    private val requests = mutableMapOf<Pair<CacheKey, Boolean>, Request>()
    private suspend fun foregroundUrl(id: String, refresh: Boolean) =
        resolveAudio(CacheKey(id, connectivity?.activeNetwork), refresh, 20_000, true)
    val dataSources = DefaultHttpDataSource.Factory().setConnectTimeoutMs(8_000).setReadTimeoutMs(8_000)

    private data class CachedStream(val stream: ExtractedStream, val cachedAt: Long)
    internal data class CacheKey(val videoId: String, val network: Network?)
    internal data class AudioUrl(val key: CacheKey, val stream: ExtractedStream, val fromCache: Boolean)
    private class Request(val mutex: Mutex = Mutex(), var users: Int = 0)

    suspend fun search(query: String): List<VideoCandidate> = withSession { current -> withTimeoutOrNull(18_000) {
        val response = try {
            current.tube.search(YouTubeClient.WEB, query = query, setLogin = false)
        } catch (error: Exception) {
            throw TemporaryStationCheck(failureDetail("Search request", error))
        }
        if (response.status.value != 200) throw TemporaryStationCheck("Search · HTTP ${response.status.value}")
        try {
            searchCandidates(response.body<JsonObject>())
        } catch (error: Exception) {
            throw TemporaryStationCheck(failureDetail("Search parsing", error))
        }
    } ?: throw TemporaryStationCheck("Search · timed out after 18 s") }

    suspend fun warmAudio(id: String) {
        val network = connectivity?.activeNetwork ?: return
        resolveAudio(CacheKey(id, network), refresh = false, marginMs = 55_000)
    }

    suspend fun audioUrl(id: String, refresh: Boolean = false): AudioUrl =
        resolveAudio(CacheKey(id, connectivity?.activeNetwork), refresh, marginMs = 20_000)

    suspend fun directAudio(id: String, refresh: Boolean = false): ExtractedStream =
        audioUrl(id, refresh).stream

    fun confirmedGeneration(id: String): Int = synchronized(sessionLock) {
        // A reset clears this cache. A pre-buffered recording alone cannot confirm a new session.
        if (cache.get(CacheKey(id, connectivity?.activeNetwork)) != null) resets else 0
    }

    fun playbackFormat(id: String): String? {
        val stream = cache.get(CacheKey(id, connectivity?.activeNetwork))?.stream ?: return null
        val rate = stream.bitrate?.let { " · ${it / 1000} kbps" }.orEmpty()
        val ranges = audioRangePlan(stream)?.let { "${it.chunkSize / 1024} KiB ranges requested" } ?: "standard HTTP"
        return "${stream.videoId} · ${stream.clientName} · itag ${stream.itag}$rate · $ranges"
    }

    private fun cached(key: CacheKey, marginMs: Long): ExtractedStream? {
        val entry = cache.get(key) ?: return null
        val expiry = entry.stream.expiresAt?.toEpochMilliseconds()
        val age = SystemClock.elapsedRealtime() - entry.cachedAt
        val maxAge = if (expiry == null) 60_000 else 300_000
        return entry.stream.takeIf {
            age < maxAge - (marginMs - 20_000) &&
                (expiry == null || expiry > System.currentTimeMillis() + marginMs)
        }
    }

    fun forgetUrl(audio: AudioUrl) = synchronized(cache) {
        if (cache.get(audio.key)?.stream === audio.stream) cache.remove(audio.key)
    }

    private suspend fun resolveAudio(key: CacheKey, refresh: Boolean, marginMs: Long, foreground: Boolean = false): AudioUrl {
        if (!refresh) cached(key, marginMs)?.let { return AudioUrl(key, it, fromCache = true) }
        val request = synchronized(requests) {
            requests.getOrPut(key to foreground, ::Request).also { it.users++ }
        }
        try {
            return request.mutex.withLock {
                if (!refresh) cached(key, marginMs)?.let { return@withLock AudioUrl(key, it, fromCache = true) }
                withSession { current ->
                    val stream = extractAudio(key.videoId, current)
                    synchronized(sessionLock) {
                        if (current === session && connectivity?.activeNetwork == key.network) {
                            cache.put(key, CachedStream(stream, SystemClock.elapsedRealtime()))
                        }
                    }
                    AudioUrl(key, stream, fromCache = false)
                }
            }
        } finally {
            synchronized(requests) {
                if (--request.users == 0) requests.remove(key to foreground)
            }
        }
    }

    private suspend fun extractAudio(id: String, current: Session): ExtractedStream {
        val stream = try {
            withTimeoutOrNull(25_000) {
                current.extractor.extract(id, ContentHints(wantVideo = false), audioQuality = AudioQuality.MP4)
                    ?: throw SourceUnavailable("No audio stream.", false)
            } ?: throw java.net.SocketTimeoutException("Opening the recording timed out.")
        } catch (error: StreamResolveException) {
            val restricted = error.reason in setOf(StreamResolveException.Reason.UNAVAILABLE,
                StreamResolveException.Reason.AGE_RESTRICTED)
            throw SourceUnavailable("Audio resolution failed (${error.reason.name}).", restricted,
                error.reason.name in setOf("UNAVAILABLE", "NETWORK"))
        }
        if (stream.sabrBootstrap != null || stream.mimeType?.substringBefore(';') != "audio/mp4") {
            val reason = if (stream.sabrBootstrap != null) "No direct stream (SABR)" else "Unexpected audio type (non-MP4)"
            throw SourceUnavailable(reason, false, reconnectable = true, incompatible = true)
        }
        val uri = Uri.parse(stream.audioUrl)
        val host = uri.host.orEmpty()
        if (uri.scheme != "https" || !(host == "googlevideo.com" || host.endsWith(".googlevideo.com"))) {
            throw SourceUnavailable("Unexpected audio endpoint.", true)
        }
        return stream
    }

    fun checkTransfer(stream: ExtractedStream) {
        val data = dataSources.createDataSource()
        val request = DataSpec.Builder().setUri(stream.audioUrl).setLength(1).build()
        try {
            data.open(resolved(request, stream))
            if (data.read(ByteArray(1), 0, 1) != 1) throw IOException("The audio endpoint returned no data.")
        } finally {
            data.close()
        }
    }

    fun resolved(spec: DataSpec, stream: ExtractedStream): DataSpec =
        spec.withUri(Uri.parse(stream.audioUrl)).withAdditionalHeaders(stream.headers)
}
