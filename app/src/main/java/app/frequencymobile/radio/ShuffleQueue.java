package app.frequencymobile.radio;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;

final class ShuffleQueue<T> {
    private static final int SIZE = 2;
    private final List<T> stations = new ArrayList<>(SIZE);

    void refresh(T current, Predicate<T> available, Function<List<T>, T> pick) {
        stations.removeIf(station -> Objects.equals(current, station) || !available.test(station));
        if (stations.size() == SIZE) return;
        List<T> excluded = new ArrayList<>(stations);
        if (current != null) excluded.add(current);
        while (stations.size() < SIZE) {
            T station = pick.apply(excluded);
            if (station == null) break;
            stations.add(station);
            excluded.add(station);
        }
    }

    void clear() { stations.clear(); }

    T poll() {
        return stations.isEmpty() ? null : stations.remove(0);
    }

    List<T> upcoming() {
        return new ArrayList<>(stations);
    }
}
