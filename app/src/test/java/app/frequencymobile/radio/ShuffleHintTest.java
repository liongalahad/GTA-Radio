package app.frequencymobile.radio;

import static org.junit.Assert.assertEquals;
import org.junit.Test;

public final class ShuffleHintTest {
    @Test public void remindersAppearOnEveryTapUntilDisabled() {
        assertEquals(ShuffleHint.INTRODUCTION, ShuffleHint.next(false, false, false));
        assertEquals(ShuffleHint.FAVOURITES, ShuffleHint.next(true, true, false));
        assertEquals(ShuffleHint.NONE, ShuffleHint.next(false, false, true));
    }

    @Test public void firstFavouritesTipOverridesOptOutOnce() {
        assertEquals(ShuffleHint.FAVOURITES, ShuffleHint.next(true, false, true));
        assertEquals(ShuffleHint.NONE, ShuffleHint.next(true, true, true));
        assertEquals(ShuffleHint.NONE, ShuffleHint.next(false, true, true));
    }
}
