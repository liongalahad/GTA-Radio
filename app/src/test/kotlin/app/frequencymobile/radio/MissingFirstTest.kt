package app.frequencymobile.radio

import org.junit.Assert.*
import org.junit.Test

class MissingFirstTest {
    private val cycle = 900L
    private val stations = (1..165).map { n ->
        val game = GameIdentity(if (n <= 162) "saved" else "vi","game",emptyList())
        MasterStation("radio$n",game,"Radio $n",emptyList(),listOf(100L),null)
    }
    private val match = RankedSource(VideoCandidate("Fixture0001","radio",null,null,100),95,100,0.0,"test")
    private val good = StationRecord(SourceStatus.AVAILABLE,"OK",match)
    private val failed = StationRecord(SourceStatus.UNAVAILABLE,"No direct stream (SABR)",
        checkedCycle=cycle,retryAfter=5000L,attempts=1)
    private val base = SourceCatalogue(cycle=cycle,records=stations.take(162).associate { it.id to good })
    private fun SourceCatalogue.step(now: Long = 1000L, force: Boolean = false) =
        nextStep(stations.reverseGameOrder(),now,if(force) queuedRetries() else emptySet())
    @Test fun missingStationsBeatPlayableStationsAndRetries() {
        assertEquals("radio163",base.step().station?.id)
        val later = base.copy(records=base.records+("radio164" to failed))
        assertEquals("radio163",later.step(6000L).station?.id)
        assertEquals("radio163",later.step(force=true).station?.id)
    }
    @Test fun manualResumeAdvancesRetryWithoutRestartingVerifiedStations() {
        val db = base.copy(records=base.records+mapOf(
            "radio1" to good.copy(checkedCycle=cycle),
            "radio163" to failed,"radio164" to failed,"radio165" to failed))
        assertEquals(5000L,db.step().waitUntil)
        assertNull(db.step().station)
        assertEquals("radio163",db.step(force=true).station?.id)
        assertEquals("radio163",db.step(6000L).station?.id)
        val exhausted = db.copy(records=db.records.mapValues { (_,r) -> if(r == failed) r.copy(attempts=2) else r })
        assertEquals("radio2",exhausted.step(force=true).station?.id)
    }
    @Test fun fullFirstPassBeforeSecondAttemptAndNoStarvation() {
        var db = SourceCatalogue(cycle=cycle)
        val seen = mutableListOf<String>()
        repeat(168) {
            val id = db.step(6000L).station!!.id
            seen.add(id)
            val next = if(id in setOf("radio1","radio2","radio3"))
                failed.copy(attempts=(db.records[id]?.attempts ?: 0)+1)
                else good.copy(checkedCycle=cycle)
            db=db.copy(records=db.records+(id to next))
        }
        assertEquals(165,seen.take(165).toSet().size)
        assertEquals(162,db.visibleStationIds().size)
        assertNull(db.step(6000L).station)
    }
    @Test fun connectionErrorsRemainDistinctFromSabrForAdvice() {
        assertFalse(failed.connectivityFailure())
        assertFalse(failed.copy(reason="No compatible audio · Directory: Audio extraction · No direct stream (SABR)").connectivityFailure())
        assertFalse(failed.copy(reason="Ambiguous matches").connectivityFailure())
        assertTrue(failed.copy(reason="DNS lookup failed").connectivityFailure())
        assertTrue(failed.copy(reason="SABR · Search: Timed out").connectivityFailure())
        assertTrue(failed.copy(reason="Connection failed").connectivityFailure())
    }
    @Test fun pendingRepairsAlsoRunMissingFirst() {
        val db=base.copy(pendingRepairs=linkedSetOf("radio1","radio2","radio3","radio165"))
        assertEquals(listOf("radio165","radio1","radio2"),db.dueRepairs(2000))
    }
    private val sabrLead = failed.copy(firstMiss="Fixture0001",firstMissTemporary=true,attempts=0)
    @Test fun longSabrRunTriggersAtThirdStationEvenThoughDnsWorks() {
        val run = ScanFailureRun()
        val triggers = stations.mapIndexedNotNull { index, station ->
            val event = run.observe(station.id,if (index<114) good else sabrLead)
            event.takeIf { it.isNotEmpty() }
        }
        assertEquals(listOf("radio115","radio116","radio117"),triggers.first())
        assertEquals(17,triggers.size)
    }
    @Test fun recoveryRequiresDistinctStationsAndDoesNotCountRejectedUploads() {
        val run = ScanFailureRun()
        repeat(4) { assertTrue(run.observe("same",sabrLead).isEmpty()) }
        for (separator in listOf(good,sabrLead.copy(firstMissTemporary=false),
            failed.copy(reason="HTTP 429"),failed.copy(reason="AGE_RESTRICTED"))) {
            assertTrue(run.observe("stop",separator).isEmpty())
            assertTrue(run.observe("a",sabrLead).isEmpty())
            assertTrue(run.observe("b",failed.copy(reason="DNS lookup failed")).isEmpty())
        }
        assertEquals(listOf("a","b","c"),run.observe("c",failed))
    }
    @Test fun updateReopensAll51MissingWithoutLosing114Checkpoints() {
        val order = stations.reverseGameOrder()
        val db = SourceCatalogue(cycle=cycle,records=order.mapIndexed { i,s ->
            s.id to when {
                i < 114 -> good.copy(checkedCycle=cycle)
                i < 155 -> sabrLead
                else -> failed.copy(attempts=2)
            }
        }.toMap())
        var updated = db.reopenMissing()
        assertEquals(114,updated.visibleStationIds().size)
        assertEquals(114,updated.scanProgress(true)?.checked)
        for (s in order.drop(114)) {
            assertEquals(s,updated.nextStep(order,1000L).station)
            assertNull(updated.records.getValue(s.id).firstMiss)
            updated=updated.copy(records=updated.records+(s.id to good.copy(checkedCycle=cycle)))
        }
        assertNull(updated.nextStep(order,1000L).station)
        assertEquals(165,updated.visibleStationIds().size)
        assertEquals(0L,db.copy(cycle=0,lastAttemptFinished=100).reopenMissing().lastAttemptFinished)
    }
}
