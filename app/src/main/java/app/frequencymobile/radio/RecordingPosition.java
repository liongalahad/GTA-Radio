package app.frequencymobile.radio;

final class RecordingPosition {
    private RecordingPosition() {}

    static long afterPause(long position, long elapsed, long duration) {
        if (duration <= 0) return 0;
        return (Math.max(0, position) % duration + Math.max(0, elapsed) % duration) % duration;
    }

    static long forSwitch(long previousPositionMs, long durationMs) {
        return Math.max(0, Math.min(previousPositionMs, durationMs - 1));
    }
}
