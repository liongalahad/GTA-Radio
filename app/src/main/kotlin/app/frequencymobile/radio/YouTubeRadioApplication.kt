package app.frequencymobile.radio

import com.metrolist.innertubex.sabr.SabrAudioStream
import com.metrolist.innertubex.sabr.ExperimentalSabrApi
import kotlinx.coroutines.flow.flow
import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.SystemClock
import android.util.LruCache
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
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
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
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
    override fun onCreate() {
        super.onCreate()
        DataUsage.start()
    }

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
    override fun requestScan() = discovery.requestScan()
    override fun setInUse(owner: Any, inUse: Boolean) = discovery.setInUse(owner, inUse)
    override fun recoveredGeneration() = discovery.recoveredGeneration
    override fun playbackState(videoId: String?, playing: Boolean, loading: Boolean) {
        DataUsage.playback(playing)
        youtube.playbackState(videoId, playing, loading)
    }
    override fun resetPlaybackSession(videoId: String, reason: String) { youtube.resetPending.set(videoId to reason) }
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
    override fun preferRecording(stationId: String, videoId: String) = discovery.preferRecording(stationId, videoId)
    override fun recordPlayback(stationId: String, videoId: String) = discovery.recordPlayback(stationId, videoId)
    override fun reassessSource(stationId: String, videoId: String,
        buffer: Function<RadioDiscovery.Source, ListenableFuture<Boolean>>) =
        discovery.reassessSource(stationId, videoId, buffer)
    override fun playbackFormat(videoId: String) = youtube.playbackFormat(videoId)
    override fun discoveryStatus() = discovery.status()
    override fun discoveryAdvice() = discovery.advice()
    override fun discoveryProgress() = discovery.progressText()
    override fun scanProgress() = discovery.scanProgress()
    override fun discoveryReport(compact: Boolean) = discovery.report(compact)

    override fun ipv4RecoveryPossible() = youtube.ipv4RecoveryPossible()

    override fun mediaSourceFactory(bufferSeconds: java.util.function.IntSupplier) = ProgressiveMediaSource.Factory(DataSource.Factory {
        val resolver = StationResolver()
        val direct = RangedAudioDataSource(youtube.dataSource(resolver::usesIpv4, resolver::trafficLabel)) {
            if (resolver.foreground()) bufferSeconds.asInt else 50
        }
        val routed = object : DataSource by direct {
            private var chunks: ChunkReader? = null
            private var stationUri: Uri? = null
            override fun open(dataSpec: DataSpec): Long {
                val source = dataSpec.customData as? YouTubeClientConnection.AudioUrl ?: return direct.open(dataSpec)
                val bootstrap = source.stream.sabrBootstrap ?: throw IOException("Missing SABR setup")
                val total = bootstrap.contentLengthBytes?.takeIf { it > 0 } ?: -1L
                if (total >= 0 && dataSpec.position > total) throw IOException("Invalid audio position")
                val wanted = when {
                    total < 0 -> dataSpec.length
                    dataSpec.length < 0 -> total - dataSpec.position
                    else -> minOf(total - dataSpec.position, dataSpec.length)
                }
                stationUri = dataSpec.uri
                chunks = ChunkReader(dataSpec.position, wanted, total, bootstrap.durationMs) { ms ->
                    youtube.audioBlocks(source, ms)
                }
                return wanted
            }
            override fun getUri(): Uri? = stationUri ?: direct.uri
            override fun read(buffer: ByteArray, offset: Int, length: Int) =
                chunks?.read(buffer, offset, length) ?: direct.read(buffer, offset, length)
            override fun close() {
                val reader = chunks
                chunks = null
                stationUri = null
                if (reader == null) direct.close() else reader.close()
            }
        }
        val stream = ResolvingDataSource(routed, resolver)
        object : DataSource by stream {
            override fun open(dataSpec: DataSpec): Long = try {
                openResolved(dataSpec)
            } catch (error: IOException) {
                throw resolver.describe(error, "open")
            }

            private fun openResolved(dataSpec: DataSpec): Long {
                fun openRenewingCachedUrl(): Long {
                    try {
                        return stream.open(dataSpec)
                    } catch (error: HttpDataSource.InvalidResponseCodeException) {
                        if ((error.responseCode != 403 && error.responseCode != 410) || !resolver.forgetUrl()) {
                            throw error
                        }
                        stream.close()
                        resolver.markRetry()
                        return stream.open(dataSpec)
                    }
                }
                val startedOn = youtube.currentNetwork()
                try {
                    return openRenewingCachedUrl()
                } catch (error: IOException) {
                    resolver.markRetry()
                    val changed = startedOn != youtube.currentNetwork() && resolver.foreground()
                    if (!changed && !resolver.prepareIpv4Retry(error)) {
                        resolver.forgetUrl()
                        throw error
                    }
                    if (changed) PlaybackDiagnostics.shared.record("Network", "Network changed during tune · retrying")
                    stream.close()
                    try {
                        return openRenewingCachedUrl()
                    } catch (retry: IOException) {
                        resolver.markRetry()
                        if (!changed) resolver.failedIpv4(retry)
                        resolver.forgetUrl()
                        throw retry
                    }
                }
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                try {
                    return stream.read(buffer, offset, length).also { if (it > 0) resolver.confirmIpv4() }
                } catch (error: HttpDataSource.InvalidResponseCodeException) {
                    resolver.markRetry()
                    if (error.responseCode == 403 || error.responseCode == 410) resolver.forgetUrl()
                    throw resolver.describe(error, "read")
                } catch (error: IOException) {
                    resolver.markRetry()
                    resolver.prepareIpv4Retry(error)
                    resolver.forgetUrl()
                    throw resolver.describe(error, "read")
                }
            }
        }
    }).setLoadErrorHandlingPolicy(object : androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy() {
        override fun getRetryDelayMsFor(info: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            if (LoadRecovery.handOff(info.exception, info.errorCount, youtube::isActiveVideo))
                return androidx.media3.common.C.TIME_UNSET
            val failure = generateSequence<Throwable>(info.exception) { it.cause }.take(6)
                .filterIsInstance<SourceUnavailable>().firstOrNull()
            if (failure != null && (failure.incompatible || info.errorCount >= 2))
                return androidx.media3.common.C.TIME_UNSET
            return super.getRetryDelayMsFor(info)
        }
    }).setContinueLoadingCheckIntervalBytes(16 * 1024)

    private inner class StationResolver : ResolvingDataSource.Resolver {
        private var audio: YouTubeClientConnection.AudioUrl? = null
        private var retryNetwork: Network? = null
        private var attemptedIpv4 = false
        private var confirmedAudio = false
        private var verification = false
        private var video: String? = null
        private var retry = false

        fun markRetry() { retry = true }

        fun describe(error: IOException, stage: String): IOException {
            val id = video ?: return error
            val transport = when {
                audio == null -> "Source lookup"
                audio?.stream?.sabrBootstrap != null -> "SABR"
                else -> "Direct MP4"
            }
            error.addSuppressed(LoadContext(id, transport, stage, foreground()))
            return error
        }

        fun trafficLabel(): TrafficLabel {
            val label = TrafficLabel(
                if (verification) TrafficKind.VERIFICATION
                else if (youtube.isActiveVideo(video)) TrafficKind.PLAYBACK else TrafficKind.PRELOAD,
                retry
            )
            // Count the reissued request, not all normal ranges after a successful retry.
            retry = false
            return label
        }

        override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
            if (retryNetwork != null && retryNetwork != youtube.currentNetwork()) {
                retryNetwork = null
                attemptedIpv4 = false
            }
            audio = null
            video = null
            confirmedAudio = false
            val uri = dataSpec.uri
            if (uri.scheme != "ytstation" || uri.host != "catalog" || uri.pathSegments.size != 2) {
                throw IOException("Invalid station source.")
            }
            val videoId = uri.getQueryParameter("video")?.takeIf(VIDEO_ID::matches)
                ?: throw IOException("This station has no validated source.")
            video = videoId
            verification = uri.getQueryParameter("verification") == "1"
            val resolved = runBlocking { youtube.playbackUrl(videoId, uri.pathSegments.joinToString("/"), retryNetwork) }
            audio = resolved
            if (resolved.stream.sabrBootstrap != null)
                return dataSpec.buildUpon().setCustomData(resolved).build()
            val spec = youtube.resolved(dataSpec, resolved.stream)
            val plan = audioRangePlan(resolved.stream) ?: return spec
            return spec.buildUpon().setCustomData(plan).build()
        }

        fun foreground() = !verification && youtube.isActiveVideo(video)

        fun usesIpv4(): Boolean = audio?.key?.ipv4 == true

        // A read failure is retried by Media3 at the same byte position.
        fun prepareIpv4Retry(error: IOException): Boolean {
            val resolved = audio ?: run {
                if (retryNetwork != null) failedIpv4(error)
                return false
            }
            if (resolved.key.ipv4) {
                failedIpv4(error)
                return false
            }
            if (attemptedIpv4 || !youtube.canRetryIpv4(resolved.key.network, error)) return false
            attemptedIpv4 = true
            retryNetwork = resolved.key.network
            return true
        }

        fun confirmIpv4() {
            if (confirmedAudio) return
            confirmedAudio = true
            audio?.key?.takeIf { it.ipv4 }?.let { youtube.confirmIpv4(it.network) }
        }

        fun failedIpv4(error: IOException) {
            val network = audio?.key?.takeIf { it.ipv4 }?.network ?: retryNetwork
            retryNetwork = null
            if (network != null) youtube.failedIpv4(network, error)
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
    val scanNetworkDiagnostics = ScanNetworkDiagnostics()
    fun networkReport() = networkSnapshot(connectivity)
    private val ipv4Preference = Ipv4Preference<Network>()
    private val ipv4Dns = Dns { host ->
        val addresses = Dns.SYSTEM.lookup(host)
        addresses.filterIsInstance<Inet4Address>().ifEmpty { addresses }
    }

    private fun useIpv4(network: Network?) = ipv4Preference.preferred(network)

    private fun eligibleIpv4(network: Network?): Boolean {
        val manager = connectivity ?: return false
        if (network == null || manager.activeNetwork != network) return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            manager.getLinkProperties(network)?.routes?.let { routes ->
                routes.any { it.isDefaultRoute && it.destination.address is Inet4Address } &&
                    routes.any { it.isDefaultRoute && it.destination.address is Inet6Address }
            } == true
    }

    fun currentNetwork() = connectivity?.activeNetwork

    fun scanAdviceContext(): ScanAdviceContext<Network>? {
        val manager = connectivity ?: return null
        val network = manager.activeNetwork ?: return null
        val caps = manager.getNetworkCapabilities(network) ?: return null
        val links = manager.getLinkProperties(network)
        val customPrivateDns = android.os.Build.VERSION.SDK_INT >= 28 && links?.privateDnsServerName != null
        return ScanAdviceContext(network,
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI), customPrivateDns)
    }

    fun ipv4RecoveryPossible() = connectivity?.activeNetwork.let {
        eligibleIpv4(it) && !useIpv4(it)
    }

    fun networkMode(): String {
        val network = connectivity?.activeNetwork
        if (useIpv4(network)) return "IPv4 preferred (verified)"
        val caps = network?.let { connectivity?.getNetworkCapabilities(it) }
        return when {
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true -> "Automatic (VPN routing retained)"
            eligibleIpv4(network) -> "Automatic (IPv4 retry eligible)"
            else -> "Automatic (IPv4 retry not eligible)"
        }
    }

    fun canRetryIpv4(network: Network?, error: Throwable): Boolean {
        if (!networkTimeout(error) || !eligibleIpv4(network)) return false
        scanNetworkDiagnostics.count("IPv4 retry")
        log.record("Network", "Wi-Fi timeout · trying IPv4")
        return true
    }

    fun confirmIpv4(network: Network?) {
        if (network != null && !useIpv4(network) && eligibleIpv4(network) && ipv4Preference.confirm(network)) {
            scanNetworkDiagnostics.count("IPv4 verified")
            log.record("Network", "IPv4 succeeded · preferred on current Wi-Fi")
        }
    }

    fun failedIpv4(network: Network?, error: Throwable) {
        if (networkTimeout(error) && network != null && network == currentNetwork()) {
            scanNetworkDiagnostics.failure("IPv4 timeout")
            if (ipv4Preference.clear(network)) {
                log.record("Network", "IPv4 timed out · restored automatic addressing")
            } else {
                log.record("Network", "IPv4 retry timed out · keeping automatic addressing")
            }
        }
    }

    private suspend fun <T> retryAddress(network: Network?, initiallyIpv4: Boolean,
        confirm: Boolean = true, retryAllowed: () -> Boolean = { true },
        action: suspend (Boolean) -> T): T =
        retryIpv4Once(initiallyIpv4,
            shouldRetry = { retryAllowed() && canRetryIpv4(network, it) },
            succeeded = { if (confirm) confirmIpv4(network) },
            failed = { failedIpv4(network, it) },
            action = action)

    private fun requestNetwork(): UsageNetwork = try {
        val caps = connectivity?.let { it.getNetworkCapabilities(it.activeNetwork) }
        usageNetwork(caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true,
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true)
    } catch (_: RuntimeException) {
        UsageNetwork.OTHER
    }

    private inner class Session(val ipv4: Boolean = false) {
        var users = 0
        val http = HttpClient(OkHttp) {
            engine { config {
                eventListenerFactory { call ->
                    scanNetworkDiagnostics.listener(TrafficLabel(sharedTraffic(call.request().url.host),
                        network = requestNetwork()))
                }
                connectionPool(ConnectionPool())
                if (ipv4) dns(ipv4Dns)
            } }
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
    val resetPending = java.util.concurrent.atomic.AtomicReference<Pair<String, String>?>(null)
    @Volatile var scanResets = 0
        private set
    @Volatile var resets = 0
        private set

    private suspend fun <T> withSession(ipv4: Boolean = useIpv4(connectivity?.activeNetwork), action: suspend (Session) -> T): T {
        val current = synchronized(sessionLock) {
            if (session.ipv4 != ipv4) {
                val old = session
                session = Session(ipv4)
                if (old.users == 0) old.http.close()
            }
            session.also { it.users++ }
        }
        try {
            return action(current)
        } finally {
            val retired = synchronized(sessionLock) { --current.users == 0 && current !== session }
            if (retired) current.http.close()
        }
    }

    @Volatile private var activeId: String? = null
    fun isActiveVideo(id: String?) = id != null && activeId == id
    @Volatile var loading = false
        private set
    private var playing = false
    private var idleSince = SystemClock.elapsedRealtime()
    private var lastNetwork = connectivity?.activeNetwork
    private var pendingReason: String? = null
    private val log = PlaybackDiagnostics.shared

    fun playbackState(id: String?, isPlaying: Boolean, busy: Boolean) {
        synchronized(sessionLock) {
            if (id != null && resetPending.get()?.first != id) resetPending.set(null)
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
        incompatible: Boolean = false, expected: Session? = null, full: Boolean = false): Boolean {
        val start = SystemClock.elapsedRealtime()
        val retired = synchronized(sessionLock) {
            if (expected != null && expected !== session) return true
            if (id != null && activeId != id) return false
            if (station == "Scan" && loading) return false
            if (full) {
                gates.playback = PlaybackRecovery()
                val network = currentNetwork()
                ipv4Preference.clear(network)
                lastNetwork = network
                mediaClients = MediaClients()
            }
            val recovery = if (station == "Scan") gates.discovery else gates.playback
            val wait = recovery.remaining(start)
            if (wait > 0 && reason != "network changed") {
                log.record(station, "Refresh skipped · cooldown ${(wait + 999) / 1000}s")
                return false
            }
            if (!full && wait == 0L) {
                if (id == null) recovery.reset(start)
                else if (!recovery.failed(id, start, incompatible)) return false
            }
            val old = session
            session = Session(useIpv4(connectivity?.activeNetwork))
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

    suspend fun playbackUrl(id: String, station: String, forceNetwork: Network? = null): AudioUrl {
        if (activeId == id && currentNetwork() == null) {
            log.record(station, "Waiting for network")
            withTimeoutOrNull(5_000L) {
                while (activeId == id && currentNetwork() == null) delay(250)
            }
            if (currentNetwork() == null) throw java.net.UnknownHostException("Offline")
        }
        val pending = resetPending.get()
        if (pending != null && pending.first == id && activeId == id && resetPending.compareAndSet(pending, null)) {
            rotate(station, pending.second, id = id, full = true)
        }
        val network = connectivity?.activeNetwork
        if (forceNetwork != null && forceNetwork == network && eligibleIpv4(network)) {
            return withTimeoutOrNull(8_000L) {
                resolveAudio(CacheKey(id, network, true), true, 20_000, activeId == id)
            } ?: throw SocketTimeoutException("IPv4 station lookup timed out")
        }
        if (activeId != id) return audioUrl(id) // background preload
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
        return retryAddress(network, useIpv4(network), confirm = false, retryAllowed = { activeId == id }) { ipv4 ->
            suspend fun lookup(fresh: Boolean) = withTimeoutOrNull(8_000L) {
                resolveAudio(CacheKey(id, network, ipv4), fresh, 20_000, true)
            } ?: throw SocketTimeoutException("Station lookup timed out")
            try {
                lookup(false).also { synchronized(sessionLock) { gates.playback.success(id) } }
            } catch (error: SourceUnavailable) {
                if (!error.reconnectable || activeId != id || (ipv4 && !useIpv4(network))) throw error
                if (!refreshed && !rotate(station, error.message.orEmpty(), id, error.incompatible, original)) throw error
                if (activeId != id) throw error
                log.record(station, "Retrying original recording")
                try {
                    lookup(true).also {
                        log.record(station, "Stream resolved after refresh · ${SystemClock.elapsedRealtime() - start} ms")
                    }
                } catch (e: IOException) {
                    log.record(station, "Retry failed · " + (if (e is SourceUnavailable) e.message else e.javaClass.simpleName))
                    throw e
                }
            }
        }
    }

    private val cache = LruCache<CacheKey, CachedStream>(24)
    private val requests = mutableMapOf<Pair<CacheKey, Boolean>, Request>()
    @Volatile private var mediaClients = MediaClients()
    private inner class MediaClients {
        val defaultMedia = OkHttpClient.Builder()
            .eventListenerFactory { call ->
                scanNetworkDiagnostics.listener(call.request().tag(TrafficLabel::class.java)?.copy(network = requestNetwork()))
            }
            .connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
        val ipv4Media by lazy {
            defaultMedia.newBuilder().connectionPool(ConnectionPool()).dns(ipv4Dns).build()
        }
    }

    fun dataSource(ipv4: () -> Boolean, label: () -> TrafficLabel): HttpDataSource =
        OkHttpDataSource.Factory(Call.Factory { request ->
            val tagged = request.newBuilder().tag(TrafficLabel::class.java, label()).build()
            (if (ipv4()) mediaClients.ipv4Media else mediaClients.defaultMedia).newCall(tagged)
        }).createDataSource()

    private data class CachedStream(val stream: ExtractedStream, val cachedAt: Long)
    internal data class CacheKey(val videoId: String, val network: Network?, val ipv4: Boolean)
    private fun key(id: String, network: Network? = connectivity?.activeNetwork) = CacheKey(id, network, useIpv4(network))
    internal data class AudioUrl(val key: CacheKey, val stream: ExtractedStream, val fromCache: Boolean)
    private class Request(val mutex: Mutex = Mutex(), var users: Int = 0)

    suspend fun search(query: String): List<VideoCandidate> {
        val network = connectivity?.activeNetwork
        return try {
            retryAddress(network, useIpv4(network)) { ipv4 ->
                withSession(ipv4) { current ->
                    withTimeoutOrNull(18_000L) {
                        val response = current.tube.search(YouTubeClient.WEB, query = query, setLogin = false)
                        if (response.status.value != 200) throw TemporaryStationCheck("Search · HTTP ${response.status.value}")
                        searchCandidates(response.body<JsonObject>()).also {
                            scanNetworkDiagnostics.count(if (it.isEmpty()) "Check search empty" else "Check search results")
                        }
                    } ?: throw SocketTimeoutException("Search timed out")
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            scanNetworkDiagnostics.failure("Check search ${networkError(error)}")
            throw TemporaryStationCheck(failureDetail("Search request", error))
        }
    }

    suspend fun warmAudio(id: String) {
        val network = connectivity?.activeNetwork ?: return
        resolveAudio(key(id, network), refresh = false, marginMs = 55_000)
    }

    suspend fun audioUrl(id: String, refresh: Boolean = false): AudioUrl =
        resolveAudio(key(id), refresh, marginMs = 20_000)

    suspend fun directAudio(id: String, refresh: Boolean = false): AudioUrl {
        val network = connectivity?.activeNetwork
        return retryAddress(network, useIpv4(network), confirm = false) { ipv4 ->
            resolveAudio(CacheKey(id, network, ipv4), refresh, 20_000).also {
                scanNetworkDiagnostics.count(if (it.fromCache) "Check cached audio" else "Check audio resolved")
            }
        }
    }

    fun confirmedGeneration(id: String): Int = synchronized(sessionLock) {
        // A reset clears this cache. A pre-buffered recording alone cannot confirm a new session.
        if (cache.get(key(id)) != null) resets else 0
    }

    fun playbackFormat(id: String): String? {
        val stream = cache.get(key(id))?.stream ?: return null
        val rate = stream.bitrate?.let { " · ${it / 1000} kbps" }.orEmpty()
        if (stream.sabrBootstrap != null) return "${stream.videoId} · ${stream.clientName} · SABR · itag ${stream.itag}$rate"
        val ranges = audioRangePlan(stream)?.let { "${it.chunkSize / 1024} KiB maximum range" } ?: "standard HTTP"
        return "${stream.videoId} · ${stream.clientName} · Direct MP4 · itag ${stream.itag}$rate · $ranges"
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
                withSession(key.ipv4) { current ->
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
                error.reason.name in setOf("UNAVAILABLE", "NETWORK")).apply { initCause(error) }
        }
        val bootstrap = stream.sabrBootstrap
        if (bootstrap != null) {
            val server = Uri.parse(bootstrap.serverAbrStreamingUrl)
            val host = server.host.orEmpty()
            if (bootstrap.videoId != id || server.scheme != "https" ||
                !(host == "googlevideo.com" || host.endsWith(".googlevideo.com"))) {
                throw SourceUnavailable("Unexpected SABR endpoint", true)
            }
            if (bootstrap.mimeType?.substringBefore(';') !in setOf("audio/mp4", "audio/webm"))
                throw SourceUnavailable("Unsupported SABR format", false, incompatible = true)
            return stream
        }
        if (stream.mimeType?.substringBefore(';') != "audio/mp4") {
            val reason = "Unexpected audio type (non-MP4)"
            throw SourceUnavailable(reason, false, reconnectable = true, incompatible = true)
        }
        val uri = Uri.parse(stream.audioUrl)
        val host = uri.host.orEmpty()
        if (uri.scheme != "https" || !(host == "googlevideo.com" || host.endsWith(".googlevideo.com"))) {
            throw SourceUnavailable("Unexpected audio endpoint.", true)
        }
        return stream
    }

    @OptIn(ExperimentalSabrApi::class)
    fun audioBlocks(source: AudioUrl, startMs: Long) = flow {
        val setup = source.stream.sabrBootstrap ?: throw IOException("Missing SABR setup")
        withSession(source.key.ipv4) { current ->
            SabrAudioStream(current.http, setup, initialPlayerTimeMs = startMs).chunks().collect {
                emit(AudioBlock(it.data, it.startRange, it.isInitialization))
            }
        }
    }

    suspend fun checkTransfer(audio: AudioUrl) {
        retryAddress(audio.key.network, audio.key.ipv4) { ipv4 ->
            val candidate = if (ipv4 == audio.key.ipv4) audio
                else resolveAudio(audio.key.copy(ipv4 = ipv4), true, 20_000)
            if (candidate.stream.sabrBootstrap != null) {
                try {
                    withTimeoutOrNull(6000L) { audioBlocks(candidate, 0L).verifyMedia() }
                        ?: throw SocketTimeoutException("SABR verification timed out")
                    scanNetworkDiagnostics.count("Check SABR audio OK")
                    return@retryAddress
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    forgetUrl(candidate)
                    scanNetworkDiagnostics.failure("Check SABR failed")
                    throw IOException("SABR verification failed", e)
                }
            }
            readFirstByte(candidate, ipv4 != audio.key.ipv4)
            scanNetworkDiagnostics.count("Check audio byte OK")
        }
    }

    private fun readFirstByte(audio: AudioUrl, retry: Boolean) {
        val stream = audio.stream
        val data = dataSource({ audio.key.ipv4 }, { TrafficLabel(TrafficKind.VERIFICATION, retry) })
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
