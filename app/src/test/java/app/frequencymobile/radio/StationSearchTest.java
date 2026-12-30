package app.frequencymobile.radio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.Test;

public final class StationSearchTest {
    private final List<String> stations = List.of("A", "B", "C", "D", "E");

    @Test public void nextKeepsMovingForwardAndWraps() {
        var search = new StationSearch<>(stations, "E", "D", 1, new Random(0), List.of());
        assertEquals("A", search.nextAvailable(id -> true));
        assertEquals("B", search.nextAvailable(id -> true));
        assertEquals("C", search.nextAvailable(id -> true));
        assertNull(search.nextAvailable(id -> true));
    }

    @Test public void backKeepsMovingBackwardAndSkipsUnavailableStations() {
        var search = new StationSearch<>(stations, "A", "B", -1, new Random(0), List.of());
        assertEquals("D", search.nextAvailable(id -> !id.equals("E")));
        assertEquals("C", search.nextAvailable(id -> true));
        assertNull(search.nextAvailable(id -> true));
    }

    @Test public void shuffleTriesOnlyNewStationsAndStopsWhenExhausted() {
        var search = new StationSearch<>(stations, "C", "A", 0, new Random(0), List.of());
        var visited = new HashSet<String>();
        for (int i = 0; i < 3; i++) visited.add(search.nextAvailable(id -> true));
        assertEquals(Set.of("B", "D", "E"), visited);
        assertNull(search.nextAvailable(id -> true));
    }

    @Test public void shuffleTriesTheQueuedPickFirstAfterATimeout() {
        var search = new StationSearch<>(stations, "C", "A", 0, new Random(0), List.of("E"));
        assertEquals("E", search.nextAvailable(id -> true));
        var remaining = new HashSet<String>();
        for (int i = 0; i < 2; i++) remaining.add(search.nextAvailable(id -> true));
        assertEquals(Set.of("B", "D"), remaining);
        assertNull(search.nextAvailable(id -> true));
    }

    @Test public void favouritesFollowListOrderAndWrapPastAnUnsavedCurrentStation() {
        Set<String> saved = Set.of("A", "C", "E");
        assertEquals("C", StationSearch.adjacent(stations, "A", 1, saved::contains));
        assertEquals("A", StationSearch.adjacent(stations, "E", 1, saved::contains));
        assertEquals("E", StationSearch.adjacent(stations, "A", -1, saved::contains));
        assertEquals("C", StationSearch.adjacent(stations, "B", 1, saved::contains));
        assertNull(StationSearch.adjacent(stations, "A", 1, id -> false));
    }

    @Test public void scopedShuffleCannotRetryAnOutsidePreload() {
        var search = new StationSearch<>(List.of("A", "C", "E"), "C", "A", 0,
                new Random(0), List.of("B", "E", "D"));
        assertEquals("E", search.nextAvailable(id -> true));
        assertNull(search.nextAvailable(id -> true));
    }

    @Test public void shufflePreferenceUsesSequentialByDefault() {
        assertEquals(ShuffleScope.SEQUENTIAL, ShuffleScope.from(null));
        assertEquals(ShuffleScope.SEQUENTIAL, ShuffleScope.from("unknown"));
        for (ShuffleScope scope : ShuffleScope.values()) {
            assertEquals(scope, ShuffleScope.from(scope.name()));
        }
    }

    @Test public void bothSearchDirectionsBypassStationsWithRepeatedPreloadFailures() {
        var failures = new PreloadFailures();
        failures.recordFailure("E", "video", 0);
        failures.recordFailure("E", "video", 20_000);
        var forward = new StationSearch<>(stations, "D", "C", 1, new Random(0), List.of());
        var backward = new StationSearch<>(stations, "A", "B", -1, new Random(0), List.of());
        assertEquals("A", forward.nextAvailable(id -> !failures.shouldSkip(id, "video", 20_000)));
        assertEquals("D", backward.nextAvailable(id -> !failures.shouldSkip(id, "video", 20_000)));
    }
}
