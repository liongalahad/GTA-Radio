package app.frequencymobile.radio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import org.junit.Test;

public final class DialMixOrderTest {
    private final Set<Integer> ready = Set.of(1, 2, 3, 4, 5, 6);
    private final DialMixOrder order = new DialMixOrder(new int[]{1, 2, 3, 4, 5, 6});
    private final Random random = new Random(42);

    @Test public void playsEachMixBeforeRepeatingAndAvoidsRepeatingAcrossCycles() {
        int previous = 0;
        for (int cycle = 0; cycle < 10; cycle++) {
            Set<Integer> heard = new HashSet<>();
            for (int i = 0; i < ready.size(); i++) {
                int mix = order.select(ready, random);
                assertNotEquals(previous, mix);
                assertTrue(heard.add(mix));
                order.markPlayed(mix);
                previous = mix;
            }
            assertEquals(ready, heard);
        }
    }

    @Test public void waitsForSoundPoolAndUsesNewlyLoadedMixes() {
        assertEquals(0, order.select(Set.of(12), random));
        assertEquals(3, order.select(Set.of(3), random));
        order.markPlayed(3);
        assertEquals(5, order.select(Set.of(3, 5), random));
    }
}
