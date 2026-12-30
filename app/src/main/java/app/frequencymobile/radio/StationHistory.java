package app.frequencymobile.radio;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.function.Predicate;

/** Session history of stations that actually played, newest first. */
final class StationHistory<T> {
    private final ArrayDeque<T> played = new ArrayDeque<>();

    void record(T station) {
        if (station == null || Objects.equals(played.peek(), station)) return;
        played.push(station);
        if (played.size() > 100) played.removeLast();
    }

    T previous(T current, Predicate<T> eligible) {
        for (T station : played) {
            if (Objects.equals(current, station) || !eligible.test(station)) continue;
            while (!Objects.equals(played.peek(), station)) played.pop();
            return station;
        }
        return null;
    }
}
