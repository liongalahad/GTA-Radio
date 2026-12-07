package app.frequencymobile.radio;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class PreloadFailuresTest {
    private final PreloadFailures failures = new PreloadFailures();

    @Test public void skipsOnlyTheStationAndSourceThatFailedTwice() {
        assertFalse(failures.recordFailure("station", "video", 0));
        assertFalse(failures.shouldSkip("station", "video", 10_000));
        assertTrue(failures.recordFailure("station", "video", 20_000));
        assertTrue(failures.shouldSkip("station", "video", 20_000));
        assertFalse(failures.shouldSkip("other-station", "video", 20_000));
        assertFalse(failures.shouldSkip("station", "replacement-video", 20_000));
    }

    @Test public void cooldownExpiresAndStartsAFreshCount() {
        failures.recordFailure("station", "video", 0);
        failures.recordFailure("station", "video", 20_000);
        assertTrue(failures.shouldSkip("station", "video", 79_999));
        assertFalse(failures.shouldSkip("station", "video", 80_000));
        assertFalse(failures.recordFailure("station", "video", 80_000));
    }

    @Test public void successfulAudioResetsTheFailureCountForItsOwnSource() {
        failures.recordFailure("station", "video", 0);
        failures.recordSuccess("station", "video");
        assertFalse(failures.recordFailure("station", "video", 20_000));
        assertTrue(failures.recordFailure("station", "video", 40_000));
        failures.recordSuccess("station", "different-video");
        assertTrue(failures.shouldSkip("station", "video", 40_000));
        failures.recordSuccess("station", "video");
        assertFalse(failures.shouldSkip("station", "video", 40_000));
    }
}
