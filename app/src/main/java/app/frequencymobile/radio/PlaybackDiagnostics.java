package app.frequencymobile.radio;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Locale;

final class PlaybackDiagnostics {
    static final PlaybackDiagnostics shared = new PlaybackDiagnostics();
    private static final int MAX_EVENTS = 40;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT);
    private final ArrayDeque<String> events = new ArrayDeque<>();

    synchronized void record(String station, String event) {
        if (events.size() == MAX_EVENTS) events.removeFirst();
        events.addLast(LocalTime.now().format(TIME) + "  " + station + "  " + event);
    }

    synchronized String report(String station, long bufferedMs) {
        return station + " · " + bufferedMs + " ms buffered now\n\n"
                + (events.isEmpty() ? "No events recorded yet." : String.join("\n", events));
    }
}
