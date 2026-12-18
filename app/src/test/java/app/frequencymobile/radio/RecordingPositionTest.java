package app.frequencymobile.radio;

import static org.junit.Assert.assertEquals;
import org.junit.Test;

public final class RecordingPositionTest {
    @Test public void retainsTheSameElapsedPositionOnAnotherRecording() {
        assertEquals(82_914L, RecordingPosition.forSwitch(82_914L, 190_000L));
    }

    @Test public void clampsWhenAReplacementEndsEarlier() {
        assertEquals(79_999L, RecordingPosition.forSwitch(82_914L, 80_000L));
        assertEquals(0L, RecordingPosition.forSwitch(-1L, 80_000L));
    }
}
