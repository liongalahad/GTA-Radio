package app.frequencymobile.radio;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.function.Predicate;

final class StationSearch<T> {
    final int direction;
    T attempting;
    private final ArrayDeque<T> remaining;

    StationSearch(List<T> stations, T first, T origin, int direction, Random random, List<T> queuedShuffle) {
        this.direction = direction;
        List<T> ordered = new ArrayList<>(stations);
        if (direction == 0) {
            Collections.shuffle(ordered, random);
            List<T> queued = new ArrayList<>(queuedShuffle);
            queued.retainAll(ordered);
            ordered.removeAll(queued);
            ordered.addAll(0, queued);
        } else {
            if (direction < 0) Collections.reverse(ordered);
            Collections.rotate(ordered, -ordered.indexOf(first));
        }
        ordered.remove(first);
        ordered.remove(origin);
        remaining = new ArrayDeque<>(ordered);
    }

    static <T> T adjacent(List<T> stations, T current, int direction, Predicate<T> available) {
        int origin = current == null ? -1 : stations.indexOf(current);
        if (origin < 0 && direction < 0) origin = 0;
        for (int offset = 1; offset <= stations.size(); offset++) {
            T station = stations.get(Math.floorMod(origin + direction * offset, stations.size()));
            if (available.test(station)) return station;
        }
        return null;
    }

    T nextAvailable(Predicate<T> available) {
        T candidate;
        while ((candidate = remaining.pollFirst()) != null) {
            if (available.test(candidate)) return candidate;
        }
        return null;
    }
}
