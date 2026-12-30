package app.frequencymobile.radio;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class StationExclusionsTest {
    private final Map<String, Object> data = new HashMap<>();
    private final SharedPreferences prefs = (SharedPreferences) Proxy.newProxyInstance(
            getClass().getClassLoader(), new Class<?>[]{SharedPreferences.class, SharedPreferences.Editor.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getStringSet", "getString" -> data.getOrDefault(args[0], args[1]);
                case "edit" -> proxy;
                case "putStringSet" -> { data.put((String) args[0], args[1]); yield proxy; }
                case "remove" -> { data.remove(args[0]); yield proxy; }
                case "apply" -> null;
                default -> throw new AssertionError(method);
            });

    @Test public void excludingLastFavouriteResetsFavouriteModesAndRestoreDoesNotRefavourite() {
        data.put(RadioService.FAVOURITES_KEY, Set.of("vc/a"));
        data.put(ShuffleScope.KEY, "FAVOURITES");
        data.put(RadioService.FAVOURITES_PLAYBACK, true);
        StationExclusions.set(prefs, "vc/a", true);
        assertTrue(StationExclusions.contains(prefs, "vc/a"));
        assertFalse(StationExclusions.contains(prefs, "vi/a"));
        assertEquals(ShuffleScope.SEQUENTIAL, ShuffleScope.stored(prefs));
        assertFalse(data.containsKey(RadioService.FAVOURITES_PLAYBACK));
        StationExclusions.set(prefs, "vc/a", false);
        assertFalse(StationExclusions.contains(prefs, "vc/a"));
        assertFalse(ShuffleScope.hasFavourites(prefs));
    }

    @Test public void skipsExcludedInBothDirectionsAndQueuedShuffle() {
        List<String> stations = List.of("a","b","c");
        data.put(RadioService.FAVOURITES_KEY, Set.of("a","b"));
        data.put(ShuffleScope.KEY, "FAVOURITES");
        ShuffleQueue<String> queue = new ShuffleQueue<>();
        queue.refresh("a", id -> true, used -> stations.stream().filter(id -> !used.contains(id)).findFirst().orElse(null));
        StationExclusions.set(prefs, "b", true);
        assertEquals(Set.of("a"), data.get(RadioService.FAVOURITES_KEY));
        assertEquals(ShuffleScope.FAVOURITES, ShuffleScope.selected(prefs));
        java.util.function.Predicate<String> allowed = id -> !StationExclusions.contains(prefs, id);
        queue.refresh("a", allowed, used -> null);
        assertEquals("c", queue.poll());
        assertEquals("c", StationSearch.adjacent(stations, "a", 1, allowed));
        assertEquals("a", StationSearch.adjacent(stations, "c", -1, allowed));
        StationExclusions.set(prefs, "a", true);
        StationExclusions.set(prefs, "c", true);
        assertNull(StationSearch.adjacent(stations, "a", 1, allowed));
    }

    @Test public void restoringGamePreservesOnlyExplicitExclusionsAndOtherGameFavourites() {
        data.put(RadioService.FAVOURITES_KEY, Set.of("vc/a","vc/b","vcs/a"));
        StationExclusions.set(prefs, "vc/a", true);
        StationExclusions.setGame(prefs, "vc", true);
        assertTrue(StationExclusions.contains(prefs, "vc/a"));
        assertTrue(StationExclusions.contains(prefs, "vc/b"));
        assertFalse(StationExclusions.contains(prefs, "vcs/a"));
        assertEquals(Set.of("vcs/a"), data.get(RadioService.FAVOURITES_KEY));
        StationExclusions.setGame(prefs, "vc", false);
        assertTrue(StationExclusions.contains(prefs, "vc/a"));
        assertFalse(StationExclusions.contains(prefs, "vc/b"));
        assertEquals(Set.of("vcs/a"), data.get(RadioService.FAVOURITES_KEY));
    }
}
