package app.frequencymobile.radio

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SourcePreferenceTest {
    private val game = GameIdentity("vc", "Vice City", listOf("GTA Vice City"))
    private val station = MasterStation("vc/flash-fm", game, "Flash FM", emptyList(), listOf(3600, 3520), null)
    private val matcher = StationMatcher(listOf(game), listOf(station))
    private fun source(n: Int, duration: Long, title: String = "GTA Vice City Flash FM full radio station") =
        matcher.score(station, VideoCandidate("Fixture000$n", title, null, null, duration))!!
    private val far = source(1,3520)
    private val close = source(2,3598,"GTA Vice City Flash FM")
    private val exact = source(3,3600)

    @Test fun closestWinsOverHigherMetadataScore() {
        assertTrue(far.score > close.score)
        val ranked = matcher.rank(station,listOf(far.video,close.video))
        assertEquals(close,ranked.first())
        assertFalse(matcher.ambiguous(station,ranked))
    }
    @Test fun coverageAcceptsFirstVerifiedEvenWhenLaterOneIsExact() = runBlocking {
        val candidates=listOf(far,exact,close)
        val tried=mutableSetOf<String>()
        val winner=firstDirectoryMatch(candidates.map { it.video.id }, tried,
            validate={ id -> AudioCheck.Verified(candidates.first { it.video.id==id }) })
        assertEquals(far,winner)
        assertEquals(setOf(far.video.id),tried)
    }
    @Test fun unavailableLeadUsesFirstWorkingFallbackAndStops() = runBlocking {
        val candidates=listOf(exact,close,far)
        val tried=mutableSetOf<String>()
        val winner=firstDirectoryMatch(candidates.map { it.video.id }, tried,
            validate={ id -> if(id==exact.video.id) AudioCheck.Retry("SABR") else
                AudioCheck.Verified(candidates.first { it.video.id==id }) })
        assertEquals(close,winner)
        assertEquals(2,tried.size)
    }
    @Test fun playbackFallbackDoesNotPromoteWorseMatch() {
        val first=StationRecord(SourceStatus.AVAILABLE,"ok",far).closerVerified(station,close,100)
        assertEquals(close,first.primary)
        assertSame(first,first.closerVerified(station,far,200))
        assertEquals(listOf(far),first.alternatives)
    }
    @Test fun ambiguousSearchKeepsTemporaryFailureRetryable() {
        val error=assertThrows(TemporaryStationCheck::class.java) {
            ambiguousResult(listOf(close,far),"SABR",1,emptySet())
        }
        val retry=null.retryCheck(failureDetail("Station check",error),10,20)
        assertTrue(retry.missingSabr())
        assertTrue(needsCheck(21,10,10,retry.retryAfter,retry.attempts))
        assertTrue(retry.reason.contains("Ambiguous"))
        assertEquals(0L,ambiguousResult(listOf(close,far),null,1,emptySet()).retryAfter)
    }
}
