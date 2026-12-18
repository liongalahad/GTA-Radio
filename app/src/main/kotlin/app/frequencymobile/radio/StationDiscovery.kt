package app.frequencymobile.radio

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import java.io.IOException
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.function.Function
import kotlin.coroutines.resume
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject

@UnstableApi
internal class StationDiscovery(context: Context, private val youtube: YouTubeClientConnection) {
    private val app = context.applicationContext
    private val preferences by lazy { app.getSharedPreferences("station_sources", Context.MODE_PRIVATE) }
    private val master by lazy {
        app.assets.open("catalog.json").bufferedReader().use { readMaster(JSONArray(it.readText())) }
    }
    private val directory by lazy { SourceDirectory(app, master.map { it.id }.toSet()) }
    @Volatile private var directoryVersion = 0
    @Volatile private var directoryHits = 0
    @Volatile private var searches = 0
    private val matcher by lazy { StationMatcher(master.map { it.game }.distinct(), master) }
    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val handler = Handler(Looper.getMainLooper())
    private val listeners = mutableSetOf<Runnable>()
    private val users = mutableSetOf<Any>()
    private val reassessments = mutableSetOf<Pair<String, String>>()
    private val reassessmentLock = Mutex()
    private val stationChecks = ConcurrentHashMap<String, Mutex>()
    private val checkedRecordings = ConcurrentHashMap<String, Map<String, RankedSource>>()
    private val json = Json { ignoreUnknownKeys = true }
    private var worker: Job? = null
    @Volatile private var restored = false
    @Volatile private var requested = preferences.getBoolean("scan_started", false)
    @Volatile private var saved = SourceCatalogue()
    @Volatile private var priority = Priority(Catalog.DEFAULT_GAME, emptySet())
    @Volatile private var active = false
    @Volatile private var issue: String? = null
    @Volatile private var resumeAfter = 0L
    @Volatile private var forceRefresh = false

    private data class Priority(val game: String, val favourites: Set<String>)
    fun scanRequested() = requested
    fun catalogueRestoring() = requested && !restored && issue == null && preferences.contains("catalogue")
    fun initialScanComplete() = saved.initialComplete
    fun availableSource(id: String): RankedSource? = saved.visibleSource(id)
    fun availableStationIds(): Set<String> = saved.visibleStationIds()

    fun checkedSource(id: String, videoId: String): RadioDiscovery.Source? {
        val match = availableSource(id)?.takeIf { it.video.id == videoId }
            ?: checkedRecordings[id]?.get(videoId) ?: return null
        return RadioDiscovery.Source(match.video.id, match.video.seconds * 1_000L)
    }

    fun recordings(id: String, excluded: Set<String>, includePreferred: Boolean):
        ListenableFuture<List<RadioDiscovery.Recording>> {
        val result = SettableFuture.create<List<RadioDiscovery.Recording>>()
        val job = scope.launch {
            try {
                val station = master.firstOrNull { it.id == id }
                val record = saved.records[id]
                if (station == null || record == null || !connected()) {
                    result.set(emptyList())
                    return@launch
                }
                val primary = record.primary
                val known = (listOfNotNull(primary) + record.alternatives).associateBy { it.video.id }
                val selected = listOfNotNull(primary?.takeIf { includePreferred && it.video.id !in excluded })
                val blocked = excluded + record.rejectedIds + selected.map { it.video.id }
                val candidates = (known.keys + directory.current.stations.getValue(id))
                    .distinct().filterNot { it in blocked }.take(3)
                suspend fun check(ids: List<String>, metadata: Map<String, RankedSource>) = coroutineScope {
                    ids.map { candidate ->
                        async {
                            val checked = withTimeoutOrNull(10_000L) {
                                validate(station, metadata[candidate], videoId = candidate)
                            }
                            (checked as? AudioCheck.Verified)?.match
                        }
                    }.awaitAll().filterNotNull()
                }
                val alternatives = check(candidates, known).ifEmpty {
                    withTimeoutOrNull(10_000L) {
                        val found = try {
                            findMatches(station, blocked + candidates).take(2)
                        } catch (_: IOException) {
                            emptyList()
                        }
                        check(found.map { it.video.id }, found.associateBy { it.video.id })
                    }.orEmpty()
                }
                val recordings = selected + alternatives
                // Keep results by station so a played source can be saved even after the picker closes.
                checkedRecordings.compute(id) { _, previous ->
                    (recordings + previous.orEmpty().values)
                        .distinctBy { it.video.id }.take(12).associateBy { it.video.id }
                }
                result.set(recordings.map {
                    RadioDiscovery.Recording(it.video.id, it.video.seconds * 1_000L, it.video.title)
                })
            } catch (error: CancellationException) {
                result.cancel(false)
                throw error
            } catch (_: Exception) {
                result.set(emptyList())
            }
        }
        result.addListener({ if (result.isCancelled) job.cancel() }, MoreExecutors.directExecutor())
        return result
    }

    private fun checkLock(stationId: String) = stationChecks.computeIfAbsent(stationId) { Mutex() }

    fun addListener(listener: Runnable) { listeners.add(listener) }
    fun removeListener(listener: Runnable) { listeners.remove(listener) }

    private val notifyListeners = Runnable { listeners.toList().forEach(Runnable::run) }

    private fun publish() {
        handler.removeCallbacks(notifyListeners)
        handler.post(notifyListeners)
    }

    fun updatePriority(game: String, favourites: Set<String>) {
        priority = Priority(game, favourites.toSet())
    }

    fun setInUse(owner: Any, inUse: Boolean) {
        if (inUse) users.add(owner) else users.remove(owner)
        handler.removeCallbacks(tick)
        if (users.isNotEmpty()) {
            startIfDue()
            handler.postDelayed(tick, 20_000)
        } else if (saved.initialComplete) {
            worker?.cancel()
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (users.isEmpty()) return
            startIfDue()
            handler.postDelayed(this, 20_000)
        }
    }

    fun requestScan(game: String, favourites: Set<String>) {
        updatePriority(game, favourites)
        if (!requested) {
            preferences.edit().putBoolean("scan_started", true).apply()
            requested = true
        } else if (saved.initialComplete && saved.cycle == 0L && worker?.isActive != true) {
            forceRefresh = true
        }
        resumeAfter = 0
        startIfDue()
        publish()
    }

    private fun startIfDue() {
        val now = System.currentTimeMillis()
        if (!requested || users.isEmpty() || worker?.isActive == true || now < resumeAfter) return
        val snapshot = saved
        if (restored && !forceRefresh && snapshot.pendingRepairs.isEmpty() &&
            !cycleDue(now, snapshot.lastAttemptFinished, snapshot.cycle)) return
        worker = scope.launch {
            active = true
            issue = null
            publish()
            try {
                restore()
                if (connected()) {
                    runCycle()
                } else {
                    pause("Waiting for an internet connection.")
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                pause("Station checks paused. The app will retry while in use.")
            } finally {
                active = false
                publish()
            }
        }
    }

    private fun connected(): Boolean {
        val manager = app.getSystemService(ConnectivityManager::class.java) ?: return true
        val network = manager.activeNetwork ?: return false
        return manager.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    private fun pause(reason: String) {
        issue = reason
        resumeAfter = System.currentTimeMillis() + 30_000 + Random.nextLong(3_000)
    }

    private fun restore() = synchronized(lock) {
        if (restored) return@synchronized
        val encoded = preferences.getString("catalogue", null)
        if (encoded != null) {
            val previous = try {
                json.decodeFromString<SourceCatalogue>(encoded)
            } catch (_: SerializationException) {
                throw IOException("Could not read the station catalogue.")
            }
            if (previous.version != 1) throw IOException("Unsupported catalogue version.")
            saved = previous
            // Retry missing stations once when upgrading from a search-only build.
            if (previous.directoryVersion == 0 && previous.records.values.any { it.status == SourceStatus.UNAVAILABLE }) {
                saved = previous.copy(cycle = 0, lastAttemptFinished = 0)
            }
        }
        restored = true
        publish()
    }

    private fun commit(refresh: Boolean = true, change: (SourceCatalogue) -> SourceCatalogue) {
        synchronized(lock) {
            val updated = change(saved)
            if (updated == saved) return
            if (!preferences.edit().putString("catalogue", json.encodeToString(updated)).commit()) {
                throw IOException("Could not save station checks.")
            }
            saved = updated
        }
        if (refresh) publish()
    }

    private suspend fun runCycle() {
        var snapshot = saved
        if (snapshot.cycle == 0L) {
            val now = System.currentTimeMillis()
            if (!forceRefresh && !cycleDue(now, snapshot.lastAttemptFinished, snapshot.cycle)) {
                repairPending()
                return
            }
            forceRefresh = false
            directory.refreshIfDue(now)
            commit { it.copy(cycle = now, directoryVersion = directory.current.version) }
        }
        directoryVersion = directory.current.version
        val cycle = saved.cycle
        var networkFailures = 0
        while (true) {
            snapshot = saved
            val now = System.currentTimeMillis()
            val order = priority
            val station = master.asSequence().filter {
                val old = snapshot.records[it.id]
                old == null || needsCheck(now, cycle, old.checkedCycle, old.retryAfter, old.attempts)
            }.minWithOrNull(compareBy<MasterStation> {
                if (snapshot.records[it.id]?.checkedCycle == cycle) 1 else 0
            }.thenBy {
                if (it.id in order.favourites) 0 else if (it.game.id == order.game) 1 else 2
            })

            if (station == null) {
                finishOrWait(cycle, now)
                break
            }
            val result = checkLock(station.id).withLock {
                val old = saved.records[station.id]
                // A rejected upload can return in a later week.
                val previous = if (old != null && old.checkedCycle != 0L && old.checkedCycle != cycle) {
                    if (old.rejectedIds.isEmpty()) old else old.copy(rejectedIds = emptySet()).also { refreshed ->
                        commit(refresh = false) { it.copy(records = it.records + (station.id to refreshed)) }
                    }
                } else old
                val checked = attempt(station, previous, cycle)
                commit { state ->
                    val current = state.records[station.id]
                    val playedAt = if (current?.primary?.video?.id == checked.primary?.video?.id)
                        maxOf(current?.playedAt ?: 0, checked.playedAt) else 0
                    state.copy(records = state.records + (station.id to checked.copy(checkedCycle = cycle, playedAt = playedAt)),
                        pendingRepairs = state.pendingRepairs - station.id)
                }
                checked
            }
            networkFailures = if (result.retryAfter != 0L) networkFailures + 1 else 0
            if (networkFailures >= 3) {
                if (saved.records.values.count { it.checkedCycle == cycle } == master.size) {
                    commit { if (it.initialComplete) it else it.copy(initialComplete = true) }
                }
                pause("Some YouTube checks are waiting to retry.")
                break
            }
            delay(350 + Random.nextLong(150))
        }
    }

    private fun finishOrWait(cycle: Long, now: Long) {
        val records = saved.records.values.filter { it.checkedCycle == cycle }
        if (records.size != master.size) return
        val retry = records.filter { it.retryAfter > 0 && it.attempts < MAX_ATTEMPTS_PER_CYCLE }
            .minOfOrNull { it.retryAfter }
        if (retry != null) {
            resumeAfter = retry
            commit { it.copy(initialComplete = true) }
            return
        }
        val success = records.none { it.retryAfter != 0L }
        commit { it.copy(initialComplete = true, cycle = 0, lastAttemptFinished = now,
            lastSuccessfulCheck = if (success) now else it.lastSuccessfulCheck) }
    }

    private suspend fun attempt(station: MasterStation, previous: StationRecord?, cycle: Long): StationRecord {
        val delayUntil = { System.currentTimeMillis() + 30_000 + Random.nextLong(4_000) }
        try {
            return recheckStation(previous, System::currentTimeMillis,
                validate = { primary ->
                    val check = validate(station, primary, refresh = true)
                    if (check is AudioCheck.Retry) {
                        val tried = (previous?.rejectedIds.orEmpty() + primary.video.id).toMutableSet()
                        val alternate = directoryMatch(station, tried)
                        if (alternate != null) AudioCheck.Verified(alternate) else check
                    } else check
                },
                invalidate = { invalidated ->
                    commit { it.copy(records = it.records + (station.id to invalidated)) }
                },
                findReplacement = { findSource(station, it) })
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val liveRecord = saved.records[station.id]
            val attempts = if (liveRecord?.checkedCycle == cycle) liveRecord.attempts + 1 else 1
            val reason = failureDetail("Station check", error)
            return (liveRecord ?: StationRecord(SourceStatus.UNAVAILABLE, reason))
                .copy(reason = reason, retryAfter = delayUntil(), attempts = attempts)
        }
    }

    private suspend fun repairPending() {
        for (id in saved.pendingRepairs) {
            val station = master.firstOrNull { it.id == id } ?: continue
            checkLock(id).withLock {
                if (id !in saved.pendingRepairs) return@withLock
                val result = attempt(station, saved.records[id], 0)
                commit { db ->
                    db.copy(records = db.records + (id to result), pendingRepairs = db.pendingRepairs - id)
                }
            }
        }
    }

    private suspend fun directoryMatch(station: MasterStation, tried: MutableSet<String>,
        failed: (AudioCheck) -> Unit = {}, accept: suspend (RankedSource) -> Boolean = { true }): RankedSource? {
        val match = firstDirectoryMatch(directory.current.stations.getValue(station.id), tried,
            validate = { id -> validate(station, null, videoId = id) }, failed = failed, accept = accept)
        if (match != null) directoryHits++
        return match
    }

    private suspend fun findSource(station: MasterStation, previous: StationRecord?): StationRecord {
        val excluded = previous?.rejectedIds.orEmpty()
        val cached = previous?.alternatives.orEmpty().filterNot { it.video.id in excluded }
        val discovered = System.currentTimeMillis()
        var transient: String? = null
        val tried = excluded.toMutableSet()
        var directoryFailure: String? = null
        directoryMatch(station, tried, failed = { check ->
            when (check) {
                is AudioCheck.Retry -> { transient = check.reason; directoryFailure = check.reason }
                is AudioCheck.Ineligible -> if (directoryFailure == null) directoryFailure = check.reason
                else -> Unit
            }
        })?.let { match ->
            return StationRecord(SourceStatus.AVAILABLE, "Directory audio verified", match,
                alternatives = cached.filterNot { it.video.id in tried }.take(3),
                discoveredAt = discovered, validatedAt = System.currentTimeMillis())
        }
        suspend fun tryCandidates(candidates: List<RankedSource>): StationRecord? {
            if (matcher.ambiguous(station, candidates)) return null
            for (candidate in candidates.take(3)) {
                if (!tried.add(candidate.video.id)) continue
                when (val check = validate(station, candidate)) {
                    is AudioCheck.Verified -> return StationRecord(SourceStatus.AVAILABLE, "Audio endpoint verified",
                        check.match, candidates.filterNot { it.video.id == candidate.video.id }.take(3),
                        discoveredAt = discovered, validatedAt = System.currentTimeMillis())
                    is AudioCheck.Retry -> transient = check.reason
                    is AudioCheck.Ineligible -> Unit
                }
            }
            return null
        }
        tryCandidates(matcher.rank(station, cached.map(RankedSource::video)))?.let { return it }
        searches++
        val candidates = try {
            findMatches(station, excluded).take(4)
        } catch (error: TemporaryStationCheck) {
            val reason = directoryFailure ?: throw error
            throw TemporaryStationCheck("Directory: $reason · ${error.detail}")
        }
        if (matcher.ambiguous(station, candidates)) {
            return StationRecord(SourceStatus.UNAVAILABLE, "Ambiguous matches", alternatives = candidates.take(3),
                discoveredAt = discovered, rejectedIds = excluded)
        }
        tryCandidates(candidates)?.let { return it }
        val issue = transient
        if (issue != null) {
            commit { db -> db.copy(records = db.records + (station.id to StationRecord(SourceStatus.UNAVAILABLE,
                issue, alternatives = candidates.take(3), discoveredAt = discovered,
                checkedCycle = previous?.checkedCycle ?: 0, attempts = previous?.attempts ?: 0,
                rejectedIds = excluded))) }
            throw TemporaryStationCheck(issue)
        }
        return StationRecord(SourceStatus.UNAVAILABLE,
            if (candidates.isEmpty()) "No high-confidence match" else "No compatible audio",
            alternatives = candidates.take(3), discoveredAt = discovered, rejectedIds = excluded)
    }

    private suspend fun findMatches(station: MasterStation, rejected: Set<String>,
        searchBoth: Boolean = false): List<RankedSource> {
        val name = if (station.edition == "eflc") "GTA Episodes from Liberty City" else station.game.aliases.first()
        val first = youtube.search("$name ${station.name} full radio station")
        val ranked = matcher.rank(station, first).filterNot { it.video.id in rejected }
        val firstBest = ranked.firstOrNull()
        if (!searchBoth && firstBest != null && firstBest.score >= 90 && !matcher.ambiguous(station, ranked) &&
            kotlin.math.abs(firstBest.video.seconds - station.references.first()) <= 1) return ranked
        delay(400)
        val alternate = if (station.edition == "eflc") "GTA EFLC" else station.game.aliases.last()
        val second = try {
            youtube.search("$alternate ${station.aliases.firstOrNull() ?: station.name} complete radio broadcast")
        } catch (error: IOException) {
            if (!searchBoth) throw error
            emptyList()
        }
        return matcher.rank(station, first + second).filterNot { it.video.id in rejected }
    }

    private suspend fun validate(station: MasterStation, candidate: RankedSource?,
        refresh: Boolean = false, videoId: String = requireNotNull(candidate).video.id): AudioCheck {
        val stream = try {
            youtube.directAudio(videoId, refresh)
        } catch (error: SourceUnavailable) {
            return if (error.permanent) AudioCheck.Ineligible(error.message ?: "Source unavailable")
                else AudioCheck.Retry("Audio extraction · ${error.message}")
        } catch (error: Exception) {
            return AudioCheck.Retry(failureDetail("Audio extraction", error))
        }
        val metadata = stream.mediaMetadata ?: return AudioCheck.Retry("Recording metadata unavailable")
        val prior = candidate?.video
        val actual = VideoCandidate(videoId,
            metadata.title ?: prior?.title ?: return AudioCheck.Retry("Recording title unavailable"),
            metadata.channelId ?: prior?.channelId, metadata.author ?: prior?.channel,
            metadata.durationSeconds?.takeUnless { metadata.isLive } ?: return AudioCheck.Ineligible("No recording duration"),
            prior?.description.orEmpty())
        val verified = matcher.score(station, actual) ?: return AudioCheck.Ineligible("Source identity or duration changed")
        return try {
            youtube.checkTransfer(stream)
            AudioCheck.Verified(verified)
        } catch (error: Exception) {
            AudioCheck.Retry(failureDetail("Audio transfer", error))
        }
    }

    fun recordPlayback(id: String, videoId: String) {
        val now = System.currentTimeMillis()
        val record = saved.records[id] ?: return
        val candidate = record.primary?.takeIf { it.video.id == videoId }
            ?: checkedRecordings[id]?.get(videoId) ?: return
        if (record.primary?.video?.id == videoId && now - record.playedAt < 60_000) return
        scope.launch {
            try {
                checkLock(id).withLock {
                    commit(refresh = record.primary?.video?.id != videoId) { db ->
                        val current = db.records[id] ?: return@commit db
                        if (now < current.playedAt) return@commit db
                        db.copy(records = db.records + (id to current.recordPlayed(candidate, now)),
                            pendingRepairs = db.pendingRepairs - id)
                    }
                }
            } catch (_: IOException) {
                // Playback is independent of report persistence.
            }
        }
    }

    fun reassessSource(id: String, videoId: String,
        buffer: Function<RadioDiscovery.Source, ListenableFuture<Boolean>>) {
        if (availableSource(id)?.video?.id != videoId) return
        val key = id to videoId
        if (!reassessments.add(key)) return
        scope.launch {
            try {
                reassessmentLock.withLock {
                    checkLock(id).withLock {
                        reassess(id, videoId, buffer)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Keep the saved source when recovery cannot complete.
            } finally {
                handler.post { reassessments.remove(key) }
            }
        }
    }

    private suspend fun reassess(id: String, videoId: String,
        buffer: Function<RadioDiscovery.Source, ListenableFuture<Boolean>>) {
        val station = master.firstOrNull { it.id == id } ?: return
        val original = saved.records[id] ?: return
        if (original.status != SourceStatus.AVAILABLE || original.primary?.video?.id != videoId || !connected()) return
        val tried = (original.rejectedIds + videoId).toMutableSet()
        suspend fun tryMatches(matches: List<RankedSource>): RankedSource? {
            val candidates = matches.filterNot { it.video.id in tried }
            if (matcher.ambiguous(station, candidates)) return null
            return firstBufferedReplacement(candidates, tried, validate = { validate(station, it, refresh = true) }) {
                val source = RadioDiscovery.Source(it.video.id, it.video.seconds * 1_000L)
                withTimeoutOrNull(30_000) { buffer.apply(source).awaitBuffer() } == true
            }
        }
        val savedMatches = matcher.rank(station, original.alternatives.map(RankedSource::video))
        val replacement = directoryMatch(station, tried) { match ->
            val source = RadioDiscovery.Source(match.video.id, match.video.seconds * 1_000L)
            withTimeoutOrNull(30_000) { buffer.apply(source).awaitBuffer() } == true
        } ?: tryMatches(savedMatches) ?: tryMatches(findMatches(station, tried, searchBoth = true)) ?: return
        commit { db ->
            val current = db.records[id] ?: return@commit db
            val currentSource = current.primary ?: return@commit db
            if (current.status != SourceStatus.AVAILABLE || currentSource.video.id != videoId) return@commit db
            val updated = current.copy(reason = "Replacement audio buffered", primary = replacement,
                alternatives = (listOf(currentSource) + current.alternatives)
                    .filterNot { it.video.id == replacement.video.id }.distinctBy { it.video.id },
                validatedAt = System.currentTimeMillis(), playedAt = 0, retryAfter = 0, attempts = 0)
            db.copy(records = db.records + (id to updated), pendingRepairs = db.pendingRepairs - id)
        }
    }

    private suspend fun ListenableFuture<Boolean>.awaitBuffer(): Boolean = suspendCancellableCoroutine { waiting ->
        waiting.invokeOnCancellation { cancel(false) }
        addListener({ waiting.resume(runCatching { get() }.getOrDefault(false)) }, MoreExecutors.directExecutor())
    }

    fun progressText(): String? {
        val snapshot = saved
        val progress = snapshot.scanProgress(requested) ?: return null
        val phase = when {
            issue != null -> "Scan paused"
            snapshot.initialComplete -> "Checking radios"
            else -> "Scanning for radios"
        }
        return "$phase · ${progress.checked}/${master.size} checked · ${progress.available} available"
    }

    fun scanProgress(): RadioDiscovery.Progress? = saved.scanProgress(requested)?.let {
        RadioDiscovery.Progress(it.checked, master.size, issue != null)
    }

    fun status(): String {
        val snapshot = saved
        return when {
            !requested -> "Scan YouTube to find the radio stations available on this device."
            issue != null -> issue.orEmpty()
            !snapshot.initialComplete -> "Verified stations will appear as they are found."
            active -> "Checking saved stations and looking for more."
            snapshot.visibleStationIds().isNotEmpty() -> "${snapshot.visibleStationIds().size} of ${master.size} radios available"
            else -> "No compatible recordings found."
        }
    }

    fun report(compact: Boolean): String {
        val snapshot = saved
        val device = buildString {
            appendLine("GTA Radio ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("${Build.MANUFACTURER} ${Build.MODEL} · ${Locale.getDefault().toLanguageTag()}")
            appendLine("Android ${Build.VERSION.RELEASE} (${Build.VERSION.CODENAME}) · ${Build.ID}")
            append("API ${Build.VERSION.SDK_INT} · preview SDK ${Build.VERSION.PREVIEW_SDK_INT}")
        }
        if (!restored) return "$device\n${status()}".take(4000)
        val formatter = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        fun timestamp(value: Long) = if (value == 0L) "Pending" else formatter.format(Date(value))
        val header = buildString {
            appendLine(device)
            appendLine(status())
            appendLine("Directory v$directoryVersion · $directoryHits matches · $searches search fallbacks this session")
            snapshot.scanProgress(requested)?.let {
                appendLine("${it.checked}/${master.size} checked · ${it.available} playable")
                val failed = snapshot.records.values.filter { record ->
                    record.checkedCycle == snapshot.cycle && record.retryAfter > 0
                }
                appendLine("${failed.size} temporary failures · ${failed.count { record ->
                    record.attempts >= MAX_ATTEMPTS_PER_CYCLE
                }} reached retry limit")
            }
            appendLine("Last fully successful check: ${timestamp(snapshot.lastSuccessfulCheck)}")
            appendLine("Next weekly check: ${timestamp(snapshot.lastAttemptFinished.takeIf { it > 0 }?.plus(WEEK_MS) ?: 0)}")
            appendLine()
            for ((game, entries) in master.groupBy(MasterStation::game)) {
                val records = entries.mapNotNull { snapshot.records[it.id] }
                val available = records.count { it.status == SourceStatus.AVAILABLE }
                val played = records.count { it.playedAt > 0 }
                appendLine("${game.title} · $available/${entries.size} available · $played played")
            }
            appendLine()
        }
        val failures = master.mapNotNull { station ->
            val record = snapshot.records[station.id] ?: return@mapNotNull null
            if (record.status == SourceStatus.AVAILABLE && record.retryAfter == 0L) return@mapNotNull null
            "${station.game.title} / ${station.name}" to record.reason
        }
        if (compact) return compactDiagnostics(header, failures)
        return header + failures.joinToString("\n") { (name, reason) -> "$name · $reason" }
    }
}

private fun readMaster(array: JSONArray): List<MasterStation> = buildList {
    for (gameData in array.objects()) {
        val game = GameIdentity(gameData.getString("id"), gameData.getString("title"), gameData.getJSONArray("aliases").strings())
        for (station in gameData.getJSONArray("stations").objects()) {
            val ranges = station.optJSONArray("skip")?.let { data ->
                List(data.length()) { data.getJSONArray(it).let { range -> range.getLong(0) to range.getLong(1) } }
            }.orEmpty()
            add(MasterStation("${game.id}/${station.getString("id")}", game, station.getString("name"),
                station.getJSONArray("aliases").strings(), durationReferences(station.getLong("duration"), ranges),
                station.optString("edition").takeIf(String::isNotEmpty)))
        }
    }
}

private fun JSONArray.objects(): List<JSONObject> = List(length(), ::getJSONObject)
private fun JSONArray.strings(): List<String> = List(length(), ::getString)
