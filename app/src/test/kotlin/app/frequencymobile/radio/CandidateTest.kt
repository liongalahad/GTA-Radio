package app.frequencymobile.radio

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CandidateTest {
    private val game = GameIdentity("vi","Grand Theft Auto VI", listOf("GTA VI","GTA 6"))
    private val station = MasterStation("vi/the-wipe",game,"The Wipe",emptyList(),listOf(12019L),null)
    private val match = StationMatcher(listOf(game), listOf(station)).score(station,
        VideoCandidate("Fixture0001","GTA VI The Wipe full radio station",null,"test",12019))!!
    private val good = StationRecord(SourceStatus.AVAILABLE, "ok",match, playedAt=100)
    private val missing = StationRecord(SourceStatus.UNAVAILABLE,"SABR")
    @Test fun pauseActsLikeMute() {
        assertEquals(183000L, RecordingPosition.afterPause(63000,120000,600000))
    }
    @Test fun wrapsAcrossLoops() {
        assertEquals(15000L, RecordingPosition.afterPause(595000,1220000,600000))
    }
    @Test fun replayClearsRetries() {
        val result = good.retryCheck("offline",1,9000).recordPlayed(match,200)
        assertEquals(0L,result.retryAfter)
        assertEquals(0,result.attempts)
        assertTrue(listOf(result).fullyChecked())
    }
    @Test fun incompleteNotSuccessful() {
        assertFalse(List(165){missing}.fullyChecked())
        assertFalse(emptyList<StationRecord>().fullyChecked())
    }
    @Test fun retryRotation() {
        val db = SourceCatalogue(records=(1..4).associate{it.toString() to missing})
        assertEquals(listOf("4","1","2"),db.sabrRetries(3))
    }
    @Test fun fallbackRetainsPreferenceUntilPlayback() = runBlocking {
        val other = match.copy(video=match.video.copy(id="Fixture0002"))
        val changed = recheckStation(good,{200},{AudioCheck.Verified(other)},{error("search")})
        assertEquals(match,changed.primary)
        assertEquals(100L,changed.playedAt)
        assertEquals(other,changed.alternatives.first())
        assertEquals(other,changed.recordPlayed(other,300).primary)
    }
    @Test fun rcVersion() {
        assertTrue(isNewer("v0.9.9","0.9.9 RC1"))
        assertFalse(isNewer("v0.9.8-beta","0.9.9 RC1"))
    }
}
