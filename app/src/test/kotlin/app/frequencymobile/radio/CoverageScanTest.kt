package app.frequencymobile.radio

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test


class CoverageScanTest {
    private val cycle = 11000L
    private val now = 12500L
    private val fixture = RankedSource(VideoCandidate("Fixture0001","radio",null,null,99),96,100,0.01,"fixture")
    private val good = StationRecord(SourceStatus.AVAILABLE, "ok", fixture)
    private val ids = listOf("Fixture0001","Fixture0002","Fixture0003")
    private val stations by lazy {
        val data = Json.parseToJsonElement(File("src/main/assets/catalog.json").readText()).jsonArray
        data.flatMap { row ->
            val game = GameIdentity(row.jsonObject.getValue("id").jsonPrimitive.content,"game",emptyList())
            row.jsonObject.getValue("stations").jsonArray.map {
                val id = it.jsonObject.getValue("id").jsonPrimitive.content
                MasterStation("${game.id}/$id",game,id,emptyList(),listOf(100L),null)
            }
        }.reverseGameOrder()
    }

    @Test fun catalogueOrderIsReversedByGameOnly() {
        assertEquals(listOf("vi","v","ctw","iv","vcs","lcs","sa","vc","gta3","gta2","london","gta1"),
            stations.map { it.game.id }.distinct())
        assertEquals("vi/flash-fm",stations.first().id)
        assertEquals(29,stations.takeWhile { it.game.id=="vi" }.size)
        assertEquals("v",stations[29].game.id)
        assertEquals("gta1",stations.last().game.id)
        assertEquals(165,stations.map { it.id }.distinct().size)
    }

    @Test fun oneCallPerStationInAllWorkingFixture() = runBlocking {
        val list = Json.decodeFromString<StationSources>(File("src/main/assets/station-sources.json").readText())
        val requests = mutableListOf<String>()
        var db = SourceCatalogue(cycle=cycle)
        for (expected in stations) {
            val station = db.nextStep(stations,now).station!!
            assertEquals(expected,station)
            val result=checkLead(null,cycle,list.stations.getValue(station.id),{now}) { id ->
                requests.add(id)
                AudioCheck.Verified(fixture.copy(video=fixture.video.copy(id=id)))
            }!!
            db=db.copy(records=db.records+(station.id to result.copy(checkedCycle=cycle)))
            assertFalse(db.readyForExtras(stations.size))
        }
        assertEquals(165,requests.size)
        assertEquals(165,db.visibleStationIds().size)
        assertNull(db.nextStep(stations,now).station)
        assertEquals(447,list.stations.values.sumOf { it.size })
    }

    @Test fun twentyTwoMissingFromReportGetOneTurnBeforeAnyFallbackOrRecheck() = runBlocking {
        val missing=stations.take(22)
        var db=SourceCatalogue(cycle=cycle,records=stations.drop(22).associate { it.id to good })
        assertEquals(143,db.visibleStationIds().size)
        val attempts=mutableListOf<String>()
        for ((i,station) in missing.withIndex()) {
            assertEquals(station.id,db.nextStep(stations,now).station?.id)
            val result=checkLead(null,cycle,ids,{now}) { video ->
                attempts.add(video)
                if(i<19) AudioCheck.Retry("SABR")
                else if(i<21) AudioCheck.Retry("DNS lookup failed")
                else AudioCheck.Ineligible("Invalid duration")
            }!!
            db=db.copy(records=db.records+(station.id to result.copy(checkedCycle=cycle)))
            assertEquals(0,result.attempts)
            assertEquals(ids.first(),result.firstMiss)
        }
        assertEquals(List(22) { ids.first() },attempts)
        assertEquals(0,db.scanProgress(true)?.checked)
        db=Json.decodeFromString<SourceCatalogue>(Json.encodeToString(db))
        assertEquals(22,db.queuedRetries().size)
        val first=missing.first().id
        assertEquals(first,db.nextStep(stations,now).station?.id)
        val deferred=db.records.getValue(first)
        assertTrue(deferred.firstMissTemporary)
        assertTrue(deferred.missingSabr())
        assertFalse(db.records.getValue(missing.last().id).firstMissTemporary)
        assertNull(checkLead(deferred,cycle,ids,{now}) { error("Do not re-probe the lead") })
        val tried=deferred.lookupExclusions()
        val fallback=firstDirectoryMatch(ids,tried,validate={ id ->
            attempts.add(id)
            AudioCheck.Verified(fixture.copy(video=fixture.video.copy(id=id)))
        })
        assertEquals(ids[1],fallback?.video?.id)
        assertEquals(23,attempts.size)
        val retry=deferred.afterLead().retryCheck("SABR",cycle,now+1)
        assertNull(retry.firstMiss)
        assertEquals(1,retry.attempts)
        assertTrue(retry.lookupExclusions().isEmpty())
        db=db.copy(records=db.records+(first to retry))
        assertEquals(missing[1].id,db.nextStep(stations,now+5).station?.id)
    }

    @Test fun missingBeforeSavedThenExtrasRequireCompleteFreshCoverage() {
        val all=stations.associate { it.id to good }
        val oldest=stations.last().id
        val state=SourceCatalogue(initialComplete=true,records=all,pendingExtras=setOf(oldest))
        assertTrue(state.readyForExtras(stations.size))
        assertFalse(state.copy(cycle=cycle).readyForExtras(stations.size))
        assertFalse(state.copy(records=all-oldest).readyForExtras(stations.size))
        assertFalse(state.copy(pendingRepairs=setOf(oldest)).readyForExtras(stations.size))
        val retained=state.copy(records=all+(oldest to good.copy(retryAfter=now)))
        assertFalse(retained.readyForExtras(stations.size))
        val missing=StationRecord(SourceStatus.UNAVAILABLE,"SABR",retryAfter=now)
        val gap=state.copy(records=all+(oldest to missing))
        assertFalse(gap.readyForExtras(stations.size))
        assertEquals(oldest,gap.copy(cycle=cycle).nextStep(stations,now).station?.id)
        assertEquals(stations.first(),state.copy(cycle=cycle).nextStep(stations,now).station)
    }

    @Test fun exactExtraPromotesDefaultAndRetainsEarlierSourceAsAnAlternative() {
        val a=stations.first()
        val exact=fixture.copy(video=fixture.video.copy(id=ids[1],seconds=100))
        val worse=fixture.copy(video=fixture.video.copy(id=ids[2],seconds=96))
        val fallback=good.withVerifiedExtra(a,worse,now)
        assertEquals(good.primary,fallback.primary)
        assertEquals(listOf(worse),fallback.alternatives)
        val changed=fallback.withVerifiedExtra(a,exact,now)
        assertEquals(exact,changed.primary)
        assertEquals(listOf(fixture,worse),changed.alternatives)
        assertSame(changed,changed.withVerifiedExtra(a,exact,now))
        val blocked=good.copy(rejectedIds=setOf(ids[1]))
        assertSame(blocked,blocked.withVerifiedExtra(a,exact,now))
    }

    @Test fun rateLimitStopsLeadAndFallbackInsteadOfSpendingMoreRequests() = runBlocking {
        var checks=0
        try {
            checkLead(null,cycle,ids,{now}) { checks++; AudioCheck.Retry("HTTP 429") }
            fail("Must pause")
        } catch (error: TemporaryStationCheck) { assertTrue("429" in error.detail) }
        try {
            firstDirectoryMatch(ids,mutableSetOf(),validate={checks++;AudioCheck.Retry("HTTP 429")})
            fail("Must pause")
        } catch (error: TemporaryStationCheck) { assertTrue("429" in error.detail) }
        assertEquals(2,checks)
    }

    @Test fun savedSuccessSkipsBothLeadAndOptionalProbes() = runBlocking {
        assertNull(checkLead(good,cycle,ids,{now}) { error("Do not spend a second request") })
        assertNull(checkLead(null,0L,ids,{now}) { error("Repairs use full lookup") })
        var checks=0
        val kept=recheckStation(good,{now}, {checks++;AudioCheck.Verified(it)},{error("No replacement needed")})
        assertEquals(1,checks)
        assertEquals(fixture,kept.primary)
    }

    @Test fun missingFirstRepairsFollowGameOrderAndOldCatalogueRestores() {
        val older=stations.last().id
        val newer=stations.first().id
        val old=Json.decodeFromString<SourceCatalogue>("""{"version":1,"directoryVersion":2,"initialComplete":true}""")
        assertTrue(old.pendingExtras.isEmpty())
        val waiting=StationRecord(SourceStatus.UNAVAILABLE,"SABR",retryAfter=now)
        val db=old.copy(pendingRepairs=linkedSetOf(older,newer),records=linkedMapOf(older to waiting,newer to waiting))
        assertEquals(listOf(newer,older),db.dueRepairs(now,stations.map { it.id }))
        assertEquals(listOf(newer,older),db.sabrRetries(0,stations.map { it.id }))
    }
}
