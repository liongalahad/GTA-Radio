package app.frequencymobile.radio

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class StationDiscoveryTest {
    @Test fun verifiedPodcastTitleRecognisesCensoredSpellingAndEasterEggSubtitle() {
        val vi = GameIdentity("vi", "Grand Theft Auto VI", listOf("GTA 6", "GTA VI"))
        val v = GameIdentity("v", "Grand Theft Auto V", listOf("GTA 5", "GTA V"))
        val station = MasterStation("vi/fuck-marry-murder", vi, "Fuck, Marry, Murder", emptyList(), listOf(3947L), null)
        val rules = StationMatcher(listOf(vi, v), listOf(station))
        val recording = video("yGq7Edtl-ps", 3947, "GTA 6 - F*ck, Marry, Murder Podcast - All Episdoes (GTA 5 Easter Eggs)")
        assertEquals(recording.id, rules.score(station, recording)?.video?.id)
        assertNull(rules.score(station, recording.copy(seconds = 100)))
        assertNull(rules.score(station, recording.copy(title = "GTA 5 - F*ck, Marry, Murder Podcast")))
        assertNull(rules.score(station, recording.copy(id = "Fixture0002")))
    }

    @Test fun wipeLookupSkipsAlreadyTriedPerfectMatch() {
        val vi = GameIdentity("vi", "Grand Theft Auto VI", listOf("GTA 6", "GTA VI"))
        val wipe = MasterStation("vi/the-wipe", vi, "The Wipe", emptyList(), listOf(12019L), null)
        val rules = StationMatcher(listOf(vi), listOf(wipe))
        val original = video("ur_PsGA1D4U", 12019, "GTA 6 - The Wipe | Full Radio Station")
        val other = original.copy(id = "Fixture0002", seconds = 12021)
        val excluded = setOf(original.id)
        assertTrue(rules.untried(wipe, listOf(original), excluded).isEmpty())
        assertEquals(other, rules.untried(wipe, listOf(original, other), excluded).single().video)
    }

    @Test fun diagnosticsKeepDirectoryAndSearchReasons() {
        val reason = lookupDetail("No direct stream (SABR)", "No new matching recording", true)
        assertTrue(reason.contains("Directory: No direct stream (SABR)"))
        assertTrue(reason.contains("Search: No new matching recording"))
    }

    @Test fun incompatibleAudioRecoversOnFirstAttempt() {
        val state = PlaybackRecovery()
        assertTrue(state.failed("penelope", 100, incompatible = true))
        assertEquals(10000L, state.remaining(100))
        assertFalse(state.failed("futuro", 500, incompatible = true))
        assertFalse(state.reset(10099))
        assertTrue(state.reset(10100))
    }

    @Test fun playbackCanRecoverDuringDiscoveryCooldown() {
        val gates = RecoveryGates()
        assertTrue(gates.discovery.reset(1000))
        assertTrue(gates.playback.failed("lips", 1100, incompatible = true))
        assertFalse(gates.playback.failed("double", 11099, incompatible = true))
        assertTrue(gates.playback.failed("penelope", 11100, incompatible = true))
        assertEquals(109900L, gates.discovery.remaining(11100))
        assertFalse(gates.discovery.reset(120999))
        assertTrue(gates.discovery.reset(121000))
    }

    @Test fun playbackDoesNotSpendScanCooldown() {
        val gates = RecoveryGates()
        assertTrue(gates.playback.reset(100))
        assertTrue(gates.discovery.reset(200))
        assertEquals(9900L, gates.playback.remaining(200))
    }

    @Test fun recoveryTargetsOnlyMissingSabrStations() {
        val missing = StationRecord(SourceStatus.UNAVAILABLE, "No direct stream (SABR)")
        val db = SourceCatalogue(records = mapOf(
            "the-wipe" to missing, "drunk-kings" to missing,
            "age" to missing.copy(reason = "SABR · AGE_RESTRICTED"),
            "limited" to missing.copy(reason = "SABR · HTTP 429"),
            "working" to available.copy(reason = "SABR"),
            "unrelated" to missing.copy(reason = "No high-confidence match")))
        assertEquals(listOf("the-wipe", "drunk-kings"), db.sabrRetries())
        assertEquals(3, SourceCatalogue(records = (1..165).associate { it.toString() to missing }).sabrRetries().size)
    }

    @Test fun scanBackoffIsBoundedAndClearsOnSuccess() {
        val backoff = ScanBackoff()
        assertEquals(listOf(2,5,15,15), List(4) { backoff.nextMinutes() })
        backoff.recovered()
        assertEquals(2, backoff.nextMinutes())
    }

    @Test fun idleAndNetworkChangeTriggerRefreshOnlyWhenNeeded() {
        assertNull(refreshReason(1799999, false))
        assertEquals("idle for 30 min", refreshReason(1800000, false))
        assertEquals("network changed", refreshReason(50, true))
    }

    @Test fun actualPlaybackAndResolutionAreDistinctLogEvents() {
        val log = PlaybackDiagnostics()
        log.record("station", "Stream resolved after refresh")
        assertFalse(log.report("station", 0).contains("Playing · total"))
        log.record("station", "Playing · total 819 ms")
        val report = log.report("station", 3985)
        assertTrue(report.indexOf("Stream resolved") < report.indexOf("Playing · total"))
    }

    private val game = GameIdentity("sa", "Grand Theft Auto: San Andreas", listOf("GTA San Andreas", "GTA SA"))
    private val station = MasterStation("sa/k-dst", game, "K-DST", listOf("KDST"), listOf(4139L, 4100L), null)
    private val other = GameIdentity("vc", "Grand Theft Auto: Vice City", listOf("GTA Vice City", "Vice City"))
    private val matcher = StationMatcher(listOf(game, other), listOf(station))

    private fun video(id: String, seconds: Long, title: String = "GTA SA KDST Full Radio Station") =
        VideoCandidate(id, title, null, "Example channel", seconds)

    private val source = matcher.score(station, video("Fixture0001", 4139))!!
    private val available = StationRecord(SourceStatus.AVAILABLE, "Verified", source,
        validatedAt = 100, checkedCycle = 1000)

    @Test fun weeklyCycleIsDueOnlyOnOrAfterSevenDaysAndResumesCheckpoints() {
        val finished = 1000L
        assertTrue(cycleDue(finished, 0, 0))
        assertFalse(cycleDue(finished + WEEK_MS - 1, finished, 0))
        assertTrue(cycleDue(finished + WEEK_MS, finished, 0))
        assertTrue(cycleDue(finished + 10, finished, 2000))
    }

    @Test fun transientRetryIsBoundedAndCompletedStationsAreSkipped() {
        val cycle = 2000L
        assertTrue(needsCheck(9000, cycle, 1000, 0, 0))
        assertFalse(needsCheck(9000, cycle, cycle, 0, 0))
        assertFalse(needsCheck(9000, cycle, cycle, 9500, 1))
        assertTrue(needsCheck(9500, cycle, cycle, 9500, 1))
        assertFalse(needsCheck(9500, cycle, cycle, 9500, 2))
    }

    @Test fun oneSecondAgainstFullRecordingWinsAndWrongGameIsExcluded() {
        val near = video("Fixture0002", 4140, "GTA SA KDST")
        val short = video("Fixture0003", 4100)
        val wrongGame = video("Fixture0004", 4139, "GTA Vice City KDST Full Radio Station")
        assertEquals(listOf(near.id, short.id), matcher.rank(station, listOf(short, wrongGame, near)).map { it.video.id })
        assertNull(matcher.score(station, video("Fixture0005", 4139, "GTA SA KDST No Commercials")))
    }

    @Test fun equallyStrongSameLengthUploadsBecomeFallbacks() {
        val first = video("Fixture0002", 4139)
        val second = video("Fixture0003", 4139)
        val ranked = matcher.rank(station, listOf(second, first))
        assertEquals(first.id, ranked[0].video.id)
        assertFalse(matcher.ambiguous(station, ranked))
        assertTrue(matcher.ambiguous(station, matcher.rank(station,
            listOf(video("Fixture0004", 4138), video("Fixture0005", 4140)))))
    }

    @Test fun recoveryTriesCandidatesInOrderAndOnlyReturnsOneThatBuffered() = runBlocking {
        val candidates = (2..4).map { matcher.score(station, video("Fixture000$it", 4139))!! }
        val seen = mutableListOf<RankedSource>()
        val result = firstBufferedReplacement(listOf(source) + candidates, mutableSetOf(source.video.id),
            validate = { AudioCheck.Verified(it) },
            buffer = { seen.add(it); it == candidates[1] })
        assertEquals(candidates[1], result)
        assertEquals(candidates.take(2), seen)
    }

    @Test fun recoveryReturnsNoReplacementIfCandidatesAreIneligibleOrFailToBuffer() = runBlocking {
        val invalid = matcher.score(station, video("Fixture0002", 4139))!!
        val failed = matcher.score(station, video("Fixture0003", 4139))!!
        val seen = mutableListOf<RankedSource>()
        val tried = mutableSetOf(source.video.id)
        val result = firstBufferedReplacement(listOf(invalid, failed, failed), tried,
            validate = { if (it == invalid) AudioCheck.Ineligible("Wrong recording") else AudioCheck.Verified(it) },
            buffer = { seen.add(it); false })
        assertNull(result)
        assertEquals(listOf(failed), seen)
        assertEquals(setOf(source.video.id, invalid.video.id, failed.video.id), tried)
    }

    @Test fun healthyWeeklyCheckRetainsThePrimaryAndItsTimingWithoutSearch() = runBlocking {
        val adjusted = source.copy(video = source.video.copy(seconds = 4140))
        val result = recheckStation(available, { 30_000 },
            { original -> assertEquals(source, original); AudioCheck.Verified(adjusted) },
            { error("Healthy station was searched again") })
        assertEquals(source, result.primary)
        assertEquals(30_000L, result.validatedAt)
    }

    @Test fun temporaryFailureKeepsLastKnownGoodSource() = runBlocking {
        try {
            recheckStation(available, { 30_000 }, { AudioCheck.Retry("offline") },
                { error("Temporary failure triggered search") })
            fail("The check should report a retry")
        } catch (error: TemporaryStationCheck) {
            assertEquals("offline", error.detail)
            assertEquals(SourceStatus.AVAILABLE, available.status)
            assertEquals(source, available.primary)
        }
    }

    @Test fun permanentFailureIsReplacedAndMissingStationIsRetried() = runBlocking {
        val replacement = source.copy(video = video("Fixture0006", 4139))
        val newRecord = available.copy(primary = replacement)
        val result = recheckStation(available, { 30_000 }, { AudioCheck.Ineligible("unavailable") },
            { stale ->
                assertTrue(source.video.id in stale!!.rejectedIds)
                assertNull(stale.primary)
                newRecord
            })
        assertEquals(replacement, result.primary)
        val rediscovered = recheckStation(available.copy(status = SourceStatus.UNAVAILABLE, primary = null), { 30_000 },
            { error("Missing station must be searched") }, { newRecord })
        assertEquals(SourceStatus.AVAILABLE, rediscovered.status)
    }

    @Test fun reconnectNeedsRepeatedFailuresAndHasCooldown() {
        val guard = PlaybackRecovery()
        assertFalse(guard.failed("a", 0))
        guard.success("a")
        assertFalse(guard.failed("a", 10))
        assertFalse(guard.failed("b", 20))
        assertFalse(guard.failed("b", 40000))
        assertTrue(guard.failed("b", 41000))
        assertFalse(guard.failed("b", 42000))
        assertFalse(guard.failed("b", 43000))
        assertFalse(guard.failed("a", 161000))
        assertTrue(guard.failed("a", 162000))
    }

    @Test fun partialOutageKeepsAll165AndRetries55() = runBlocking {
        val records = (1..165).associate { index ->
            val checked = try {
                recheckStation(available, { 30000L }, {
                    if (index <= 55) AudioCheck.Ineligible("UNAVAILABLE") else AudioCheck.Verified(it)
                }, { StationRecord(SourceStatus.UNAVAILABLE, "No compatible audio") })
            } catch (e: TemporaryStationCheck) {
                available.retryCheck(e.detail, 2000, 60000)
            }
            index.toString() to checked
        }
        assertEquals(165, SourceCatalogue(records = records).visibleStationIds().size)
        assertFalse(records.values.fullyChecked())
        assertEquals(55, records.values.count { it.retryAfter != 0L })
        for (record in records.values) {
            val recovered = recheckStation(record, { 70000L }, { AudioCheck.Verified(it) }, { error("search") })
            assertEquals(0L, recovered.retryAfter)
            assertEquals(source, recovered.primary)
        }
    }

    @Test fun failedReplacementSearchPreservesPlayedSource() = runBlocking {
        val old = available.copy(playedAt = 1000)
        val retained = try {
            recheckStation(old, { 30000L }, { AudioCheck.Ineligible("Unavailable") },
                { throw TemporaryStationCheck("Search offline") })
        } catch (e: TemporaryStationCheck) {
            old.retryCheck(e.detail, 2000, 60000)
        }
        assertEquals(source, retained.primary)
        assertEquals(1000L, retained.playedAt)
        assertTrue(retained.rejectedIds.isEmpty())
        assertFalse(listOf(retained).fullyChecked())
    }

    @Test fun confirmedMismatchWithoutReplacementCanHideStation() = runBlocking {
        val result = recheckStation(available, { 30000L },
            { AudioCheck.Ineligible("Identity changed", confirmedMismatch = true) },
            { StationRecord(SourceStatus.UNAVAILABLE, "No high-confidence match") })
        assertEquals(SourceStatus.UNAVAILABLE, result.status)
    }

    @Test fun verifiedStationsArePlayableDuringTheFirstScanAndAfterRestoringIt() {
        val state = SourceCatalogue(records = mapOf(station.id to available,
            "sa/other" to available.copy(status = SourceStatus.UNAVAILABLE, primary = null)), cycle = 1000)
        val restored = Json.decodeFromString<SourceCatalogue>(Json.encodeToString(state))
        assertEquals(setOf(station.id), restored.visibleStationIds())
        assertEquals(source, restored.visibleSource(station.id))
        assertNull(restored.visibleSource("sa/other"))
        assertEquals(setOf(station.id), restored.copy(initialComplete = true, cycle = 0).visibleStationIds())
    }

    @Test fun progressCountsOnlyThisPassAndDisappearsWhenItFinishes() {
        val state = SourceCatalogue(records = mapOf(station.id to available,
            "sa/other" to available.copy(status = SourceStatus.UNAVAILABLE, primary = null, checkedCycle = 500)),
            cycle = 1000)
        assertNull(state.scanProgress(requested = false))
        assertEquals(ScanProgress(1, 1), state.scanProgress(requested = true))
        val next = state.copy(initialComplete = true, cycle = 2000)
        assertEquals(ScanProgress(0, 1), next.scanProgress(requested = true))
        assertNull(next.copy(cycle = 0).scanProgress(requested = true))
    }

    @Test fun successfulAlternateIsPreferredAfterReload() {
        val alternate = matcher.score(station, video("Fixture0008", 4139))!!
        val before = available.copy(alternatives = listOf(alternate), retryAfter = 9000, attempts = 1)
        val after = before.recordPlayed(alternate, 10000)
        val reloaded = Json.decodeFromString<SourceCatalogue>(Json.encodeToString(
            SourceCatalogue(records = mapOf(station.id to after))))
        assertEquals(alternate, reloaded.visibleSource(station.id))
        assertEquals(listOf(source), reloaded.records.getValue(station.id).alternatives)
        assertEquals(10000L, reloaded.records.getValue(station.id).playedAt)
        assertEquals(0L, reloaded.records.getValue(station.id).retryAfter)
    }

    @Test fun savedRecordRoundTripsWithoutAnExpiringStreamUrl() {
        val saved = Json.encodeToString(available)
        assertFalse(saved.contains("googlevideo"))
        assertEquals(available, Json.decodeFromString<StationRecord>(saved))
    }
}
