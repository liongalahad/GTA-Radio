package app.frequencymobile.radio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public final class ShuffleQueueTest {
    private final ShuffleQueue<String> queue = new ShuffleQueue<>();
    private final List<String> available = new ArrayList<>(List.of("A", "B", "C", "D"));

    private void refresh(String current) {
        queue.refresh(current, available::contains, excluded -> available.stream()
                .filter(station -> !excluded.contains(station)).findFirst().orElse(null));
    }

    @Test public void aQuickSecondShuffleUsesTheSecondPreloadedStation() {
        refresh("A");
        assertEquals(List.of("B", "C"), queue.upcoming());
        refresh("A");
        assertEquals("B", queue.poll());
        refresh("B");
        assertEquals("C", queue.poll());
    }

    @Test public void replacesAnUnavailablePickWithoutDiscardingTheOtherPick() {
        refresh("A");
        available.remove("B");
        refresh("A");
        assertEquals(List.of("C", "D"), queue.upcoming());
    }

    @Test public void excludesCurrentAndKeepsDistinctPicksInSmallCatalogues() {
        available.retainAll(List.of("A", "B"));
        refresh("A");
        assertEquals(List.of("B"), queue.upcoming());
        refresh("B");
        assertEquals("A", queue.poll());
        assertNull(queue.poll());
    }
}
