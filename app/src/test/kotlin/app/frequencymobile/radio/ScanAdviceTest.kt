package app.frequencymobile.radio

import org.junit.Assert.*
import org.junit.Test

class ScanAdviceTest {
    private val vpn = ScanAdviceContext("vpn", true, false, false)
    private val wifi = ScanAdviceContext("wifi", false, true, false)
    private val dns = ScanAdviceContext("dns", false, false, true)

    @Test fun vpnRequiresThreeMatchingStationFailures() {
        val tracker = ScanAdviceTracker<String>()
        repeat(2) { tracker.observe(vpn, "Connection timed out"); assertNull(tracker.hint(vpn)) }
        tracker.observe(vpn, "DNS lookup failed")
        assertEquals(ScanAdvice.VPN, tracker.hint(vpn))
        tracker.observe(vpn, null)
        assertNull(tracker.hint(vpn))
    }

    @Test fun differentNetworkAndUnrelatedFailuresResetStreak() {
        val tracker = ScanAdviceTracker<String>()
        repeat(3) { tracker.observe(vpn, "No direct stream (SABR)") }
        assertNull(tracker.hint(vpn))
        repeat(3) { tracker.observe(vpn, "HTTP 400") }
        assertNull(tracker.hint(vpn))
        assertNull(tracker.hint(wifi))
        tracker.observe(wifi, "Connection timed out")
        assertNull(tracker.hint(wifi))
        tracker.observe(wifi, "Ambiguous matches")
        repeat(2) { tracker.observe(wifi, "Connection timed out") }
        assertNull(tracker.hint(wifi))
        tracker.observe(wifi, "Connection timed out")
        assertEquals(ScanAdvice.WIFI, tracker.hint(wifi))
    }

    @Test fun relevantConditionsAndNoFalseVpnWarning() {
        assertNull(scanFailureAdvice("AGE_RESTRICTED", true, false, false))
        assertNull(scanFailureAdvice("No high-confidence match", true, false, false))
        assertNull(scanFailureAdvice("No direct stream (SABR)", false, true, false))
        assertEquals(ScanAdvice.VPN, scanFailureAdvice("DNS lookup failed", true, false, true))
        assertEquals(ScanAdvice.PRIVATE_DNS, scanFailureAdvice("DNS lookup failed (UnknownHostException)", false, false, true))
        assertNull(scanFailureAdvice("DNS lookup failed", false, false, false))
        assertEquals(ScanAdvice.WIFI, scanFailureAdvice("Connection timed out", false, true, false))
    }

    @Test fun rateLimitTakesPriorityImmediately() {
        val tracker = ScanAdviceTracker<String>()
        tracker.observe(vpn, "Directory: SABR · Search · HTTP 429")
        assertEquals(ScanAdvice.RATE_LIMIT, tracker.hint(vpn))
        tracker.observe(vpn, null)
        assertNull(tracker.hint(vpn))
    }

    @Test fun configurationChangeOnSameNetworkInvalidatesHint() {
        val tracker = ScanAdviceTracker<String>()
        repeat(3) { tracker.observe(dns, "DNS lookup failed") }
        assertEquals(ScanAdvice.PRIVATE_DNS, tracker.hint(dns))
        assertNull(tracker.hint(dns.copy(privateDns = false)))
    }
}
