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
            { fail("Healthy source was removed") }, { error("Healthy station was searched again") })
        assertEquals(source, result.primary)
        assertEquals(30_000L, result.validatedAt)
    }

    @Test fun temporaryFailureKeepsLastKnownGoodSource() = runBlocking {
        try {
            recheckStation(available, { 30_000 }, { AudioCheck.Retry("offline") },
                { fail("Temporary failure removed the source") }, { error("Temporary failure triggered search") })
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
        var removed = false
        val result = recheckStation(available, { 30_000 }, { AudioCheck.Ineligible("unavailable") },
            { record ->
                removed = true
                assertEquals(SourceStatus.UNAVAILABLE, record.status)
                assertTrue(source.video.id in record.rejectedIds)
            }, { stale ->
                assertTrue(removed)
                assertNull(stale?.primary)
                newRecord
            })
        assertEquals(replacement, result.primary)
        val rediscovered = recheckStation(available.copy(status = SourceStatus.UNAVAILABLE, primary = null), { 30_000 },
            { error("Missing station must be searched") }, { fail("Already hidden") }, { newRecord })
        assertEquals(SourceStatus.AVAILABLE, rediscovered.status)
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
