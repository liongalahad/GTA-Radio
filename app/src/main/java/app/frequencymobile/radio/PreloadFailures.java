package app.frequencymobile.radio;

import java.util.HashMap;
import java.util.Map;

final class PreloadFailures {
    private static final long RETRY_AFTER_MS = 60_000;
    private static final int SKIP_AFTER = 2;

    private record Failure(String videoId, int attempts, long timeMs) {}

    private final Map<String, Failure> failures = new HashMap<>();

    boolean resetAfterRecovery() {
        boolean hadFailures = !failures.isEmpty();
        failures.clear();
        return hadFailures;
    }

    boolean recordFailure(String stationId, String videoId, long now) {
        Failure previous = recentFailure(stationId, videoId, now);
        int attempts = previous == null ? 1 : previous.attempts + 1;
        failures.put(stationId, new Failure(videoId, attempts, now));
        return attempts >= SKIP_AFTER;
    }

    void recordSuccess(String stationId, String videoId) {
        Failure failure = failures.get(stationId);
        if (failure != null && failure.videoId.equals(videoId)) failures.remove(stationId);
    }

    boolean shouldSkip(String stationId, String videoId, long now) {
        Failure failure = recentFailure(stationId, videoId, now);
        return failure != null && failure.attempts >= SKIP_AFTER;
    }

    private Failure recentFailure(String stationId, String videoId, long now) {
        Failure failure = failures.get(stationId);
        if (failure == null || !failure.videoId.equals(videoId)) return null;
        if (now - failure.timeMs < RETRY_AFTER_MS) return failure;
        failures.remove(stationId);
        return null;
    }
}
