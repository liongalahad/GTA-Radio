package app.frequencymobile.radio;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class ShuffleScopeTest {
    @Test public void favouritesShuffleNeedsAtLeastOneFavourite() {
        assertEquals(ShuffleScope.FAVOURITES, ShuffleScope.FAVOURITES.withFavourites(true));
        assertEquals(ShuffleScope.SEQUENTIAL, ShuffleScope.FAVOURITES.withFavourites(false));
    }

    @Test public void removingFavouritesPreservesOtherShuffleScopes() {
        assertEquals(ShuffleScope.ALL, ShuffleScope.ALL.withFavourites(false));
        assertEquals(ShuffleScope.GAME, ShuffleScope.GAME.withFavourites(false));
    }
}
