package app.frequencymobile.radio;

final class RecordingPosition {
    private RecordingPosition() {}

    static long forSwitch(long previousPositionMs, long durationMs) {
        return Math.max(0, Math.min(previousPositionMs, durationMs - 1));
    }
}
