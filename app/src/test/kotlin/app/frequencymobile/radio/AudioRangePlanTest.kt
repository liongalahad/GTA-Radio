package app.frequencymobile.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioRangePlanTest {
    private val plan = AudioRangePlan(length = 1_000, chunkSize = 256)

    @Test fun boundsSeekAndExplicitByteCount() {
        assertEquals(900L, plan.bytesToRead(position = 100, requested = -1))
        assertEquals(20L, plan.bytesToRead(position = 100, requested = 20))
        assertEquals(10L, plan.bytesToRead(position = 990, requested = 20))
        assertEquals(0L, plan.bytesToRead(position = 1_000, requested = -1))
        assertEquals(-1L, plan.bytesToRead(position = 1_001, requested = -1))
    }

    @Test fun acceptsACompleteOrShortRangeAtTheRequestedOffset() {
        assertEquals(256L, plan.responseLength("bytes 100-355/1000", position = 100, requested = 256))
        assertEquals(32L, plan.responseLength("bytes 100-131/1000", position = 100, requested = 256))
        assertEquals(10L, plan.responseLength("bytes 990-999/1000", position = 990, requested = 10))
    }

    @Test fun refusesAResponseThatCouldCorruptTheAudioStream() {
        assertNull(plan.responseLength(null, position = 100, requested = 256))
        assertNull(plan.responseLength("bytes 101-356/1000", position = 100, requested = 256))
        assertNull(plan.responseLength("bytes 100-356/1000", position = 100, requested = 256))
        assertNull(plan.responseLength("bytes 100-355/1001", position = 100, requested = 256))
        assertNull(plan.responseLength("bytes 990-1000/1000", position = 990, requested = 11))
    }
}
