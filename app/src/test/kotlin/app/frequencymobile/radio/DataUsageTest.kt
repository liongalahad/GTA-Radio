package app.frequencymobile.radio

import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DataUsageTest {
    @Test fun sabrAndNetworkTotalsAreIndependent() {
        val totals = TrafficTotals()
        assertEquals(TrafficKind.METADATA, sharedTraffic("googlevideo.com.invalid"))
        assertEquals(UsageNetwork.OTHER, usageNetwork(true, true))
        assertEquals(UsageNetwork.OTHER, usageNetwork(false, false))
        totals.received(TrafficLabel(sharedTraffic("r1.googlevideo.com"), network = usageNetwork(true, false)), 2_000_000, false)
        totals.received(TrafficLabel(sharedTraffic("youtube.com"), network = usageNetwork(false, true)), 1_000_000, false)
        val report = totals.report()
        assertTrue(report.contains("Wi-Fi 2.00 MB · Mobile 1.00 MB"))
        assertTrue(report.contains("SABR audio (all uses) 2.00 MB · Shared YouTube metadata 1.00 MB"))
        assertTrue(report.contains("Accounted HTTP 3.00 MB"))
    }

    @Test fun categorizedBytesAndSubsetsDoNotDoubleCount() {
        val totals = TrafficTotals()
        totals.received(TrafficLabel(TrafficKind.PLAYBACK), 10_000_000, false)
        totals.received(TrafficLabel(TrafficKind.PRELOAD), 2_000_000, false)
        totals.received(TrafficLabel(TrafficKind.VERIFICATION, true), 1_000_000, true)
        totals.received(TrafficLabel(TrafficKind.METADATA), 3_000_000, false)
        totals.failed()
        val result = totals.report()
        assertTrue(result.contains("Playback 10.00 MB · Preload 2.00 MB"))
        assertTrue(result.contains("Accounted HTTP 16.00 MB"))
        assertTrue(result.contains("HTTP/I/O failures 1"))
        assertTrue(result.contains("Error-response data 1.00 MB · Explicit audio retries 1.00 MB"))
    }
    @Test fun listeningRateIgnoresLongIdlePeriods() {
        val listening = ListeningTraffic()
        listening.update(true, 0, 1_000_000)
        listening.update(false, 1_200_000, 21_000_000)
        // Many hours idle and extra scan traffic.
        listening.update(true, 36_000_000, 51_000_000)
        val report = listening.snapshot(36_720_000, 63_000_000)
        assertEquals(1_920_000L, report.durationMs)
        assertEquals(32_000_000L, report.bytes)
        assertEquals("60.0 MB/h", hourlyRate(report.bytes, report.durationMs))
        assertEquals("179.2 MB/h", hourlyRate(95_560_000L, 32 * 60_000L))
    }

    @Test fun missingOrResetCountersDoNotInventTraffic() {
        val listening = ListeningTraffic()
        listening.update(true, 0, 1000)
        listening.update(false, 60_000, 50)
        val report = listening.snapshot(70_000, 100)
        assertEquals(60_000L, report.durationMs)
        assertNull(report.bytes)
        assertEquals("Pending", hourlyRate(report.bytes, report.durationMs))
        assertEquals("Pending", hourlyRate(1000, 59_999))
    }

}
