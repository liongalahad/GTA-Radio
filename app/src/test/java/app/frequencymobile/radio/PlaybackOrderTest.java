package app.frequencymobile.radio;

import static org.junit.Assert.*;
import static app.frequencymobile.radio.ShuffleScope.*;
import static app.frequencymobile.radio.PreloadPolicy.Profile.*;

import java.util.List;
import java.util.Set;
import org.junit.Test;

public class PlaybackOrderTest {
    @Test public void cyclesWithAndWithoutFavourites() {
        assertEquals(ALL, SEQUENTIAL.next(false));
        assertEquals(GAME, ALL.next(false));
        assertEquals(SEQUENTIAL, GAME.next(false));
        assertEquals(FAVOURITES, GAME.next(true));
        assertEquals(SEQUENTIAL, FAVOURITES.next(true));
    }

    @Test public void historySkipsExclusionsAndDoesNotBounceAfterPrevious() {
        var history = new StationHistory<String>();
        for (String id : List.of("A", "B", "C", "D", "D")) history.record(id);
        assertEquals("B", history.previous("D", id -> !id.equals("C")));
        history.record("B");
        assertEquals("A", history.previous("B", id -> true));
        assertNull(history.previous("A", id -> true));
    }

    @Test public void previousWhileConnectingReturnsToLastStationThatPlayed() {
        var history = new StationHistory<String>();
        history.record("A");
        assertEquals("A", history.previous("loading", id -> true));
    }

    private PreloadPolicy.Targets<Integer> plan(PreloadPolicy.Profile profile, boolean shuffle, long elapsed) {
        var mode = PreloadPolicy.mode(profile, true, true, elapsed, shuffle);
        return PreloadPolicy.targets(mode, shuffle, 0, 1, -1, 2, -2, List.of(10,11));
    }

    @Test public void sequentialHighOnlyWarmsThreeNeighbours() {
        var targets = plan(HIGH, false, 0);
        assertEquals(Set.of(-1,1,2), targets.audio());
        assertEquals(targets.audio(), targets.urls());
    }

    @Test public void sequentialBalancedKeepsNextAudioAfterFiveMinutes() {
        var targets = plan(BALANCED, false, 600000);
        assertEquals(Set.of(1), targets.audio());
        assertEquals(Set.of(1,-1), targets.urls());
    }

    @Test public void sequentialLowOnlyResolvesAdjacentUrls() {
        var targets = plan(LOW, false, 0);
        assertTrue(targets.audio().isEmpty());
        assertEquals(Set.of(1,-1), targets.urls());
    }

    @Test public void shuffleRetainsOriginalAdaptiveTargets() {
        assertEquals(Set.of(-1,1,10,11), plan(HIGH,true,0).audio());
        assertEquals(Set.of(-1,1,10), plan(BALANCED,true,0).audio());
        assertEquals(Set.of(1), plan(BALANCED,true,120000).audio());
        assertTrue(plan(BALANCED,true,300000).audio().isEmpty());
        assertTrue(plan(LOW,true,0).audio().isEmpty());
        for (var p : PreloadPolicy.Profile.values())
            assertEquals(Set.of(1,-1,2,-2,10,11), plan(p,true,0).urls());
    }

    @Test public void shortQueuesDoNotPreloadCurrentOrDuplicateTargets() {
        var targets = PreloadPolicy.targets(PreloadPolicy.Mode.FULL,false,0,1,1,0,null,List.of());
        assertEquals(Set.of(1), targets.audio());
        assertEquals(Set.of(1), targets.urls());
        var empty = PreloadPolicy.targets(PreloadPolicy.Mode.FULL,false,0,0,null,null,null,List.of());
        assertTrue(empty.urls().isEmpty());
        assertTrue(empty.audio().isEmpty());
    }
}
