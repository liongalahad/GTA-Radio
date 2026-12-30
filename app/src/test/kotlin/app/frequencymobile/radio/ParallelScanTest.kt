package app.frequencymobile.radio

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ParallelScanTest {
    private val list = (1..165).map {
        MasterStation("s$it",GameIdentity("vi","game",emptyList()),"s$it",emptyList(),listOf(100L),null)
    }
    private val good = StationRecord(SourceStatus.AVAILABLE,"verified",
        RankedSource(VideoCandidate("Fixture0001","radio",null,null,100),95,100,0.0,"test"),checkedCycle=5)
    private val rescue = StationRecord(SourceStatus.UNAVAILABLE,"SABR",firstMiss="lead",
        firstMissTemporary=true,checkedCycle=5,retryAfter=1)

    @Test fun independentLookupsOverlapAndResultsStayOrdered() = runBlocking {
        val both = CompletableDeferred<Unit>()
        val completed = mutableListOf<String>()
        val answers = withTimeout(3000) {
            runScanBatch(list.take(2)) {
                if(it==list.first()) both.await() else both.complete(Unit)
                completed.add(it.id)
                good
            }
        }
        assertEquals(listOf("s2","s1"),completed)
        assertEquals(list.take(2),answers.map { it.first })
    }

    @Test fun rateLimitCancelsOutstandingCheck() = runBlocking {
        val started = CompletableDeferred<Unit>()
        var cancelled = false
        val answers=withTimeout(3000) {
            runScanBatch(list.take(2)) {
                if(it==list.first()) {
                    started.complete(Unit)
                    try { awaitCancellation() } finally { cancelled=true }
                }
                started.await()
                rescue.copy(reason="HTTP 429")
            }
        }
        assertTrue(cancelled)
        assertEquals("HTTP 429",answers.single().second.reason)
    }

    @Test fun firstPassTakes83BatchesWithoutDuplicateStations() {
        var db=SourceCatalogue(cycle=5)
        val seen=mutableListOf<MasterStation>()
        var count=0
        while(true) {
            val next=db.nextStep(list,100).station ?: break
            val batch=db.scanBatch(next,list,100,emptySet())
            assertTrue(batch.size in 1..2)
            seen.addAll(batch)
            db=db.copy(records=db.records+batch.associate { it.id to good })
            count++
        }
        assertEquals(83,count)
        assertEquals(list,seen)
    }

    @Test fun neverMixMissingWithRescueOrSavedAndSlowAfterTwoFailures() {
        val order=list.take(4)
        val db=SourceCatalogue(cycle=5,records=mapOf("s2" to rescue,"s3" to rescue,"s4" to good.copy(checkedCycle=1)))
        assertEquals(order.take(1),db.scanBatch(order[0],order,100,emptySet()))
        val next=db.copy(records=db.records+("s1" to good))
        assertEquals(order.subList(1,3),next.scanBatch(order[1],order,100,emptySet()))
        val run=ScanFailureRun()
        run.observe("s1",rescue)
        run.observe("s2",rescue)
        assertFalse(run.canPair)
        run.observe("s3",good)
        assertTrue(run.canPair)
    }
}
