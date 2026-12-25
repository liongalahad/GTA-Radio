package app.frequencymobile.radio

import org.junit.Assert.*
import org.junit.Test

class StationFailuresTest {
    @Test fun onlyDistinctStationsTriggerReset() {
        val failures = StationFailures()
        assertFalse(failures.needsReset("a", 0))
        assertFalse(failures.needsReset("a", 50))
        assertTrue(failures.needsReset("b", 100))
        assertFalse(failures.needsReset("c", 200))
        assertFalse(failures.needsReset("d", 60_099))
        assertTrue(failures.needsReset("e", 60_100))
    }

    @Test fun successfulPlaybackAndLongGapsBreakTheSequence() {
        val failures = StationFailures()
        assertFalse(failures.needsReset("a", 0))
        failures.playing()
        assertFalse(failures.needsReset("b", 1))
        assertFalse(failures.needsReset("c", 120_002))
        assertTrue(failures.needsReset("d", 120_003))
    }
}
