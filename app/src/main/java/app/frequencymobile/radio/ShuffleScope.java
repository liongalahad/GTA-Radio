package app.frequencymobile.radio;

import android.content.SharedPreferences;
import java.util.Collections;

enum ShuffleScope {
    SEQUENTIAL(R.string.play_sequential),
    ALL(R.string.shuffle_all_games),
    GAME(R.string.shuffle_current_game),
    FAVOURITES(R.string.shuffle_favourites);

    // The old shuffle_scope described a one-off button, never the behaviour of Next.
    static final String KEY = "station_order";
    final int label;

    ShuffleScope(int label) {
        this.label = label;
    }

    static ShuffleScope stored(SharedPreferences preferences) {
        return from(preferences.getString(KEY, ""));
    }

    static ShuffleScope from(String value) {
        if (GAME.name().equals(value)) return GAME;
        if (FAVOURITES.name().equals(value)) return FAVOURITES;
        if (ALL.name().equals(value)) return ALL;
        return SEQUENTIAL;
    }

    ShuffleScope next(boolean favourites) {
        return switch (this) {
            case SEQUENTIAL -> ALL;
            case ALL -> GAME;
            case GAME -> favourites ? FAVOURITES : SEQUENTIAL;
            case FAVOURITES -> SEQUENTIAL;
        };
    }

    static ShuffleScope cycle(SharedPreferences prefs) {
        ShuffleScope mode = selected(prefs).next(hasFavourites(prefs));
        prefs.edit().putString(KEY, mode.name()).apply();
        return mode;
    }

    static void clearFavouriteModes(SharedPreferences preferences, SharedPreferences.Editor editor) {
        if (stored(preferences) == FAVOURITES) editor.remove(KEY);
        editor.remove(RadioService.FAVOURITES_PLAYBACK);
    }

    static boolean hasFavourites(SharedPreferences preferences) {
        return !preferences.getStringSet(RadioService.FAVOURITES_KEY, Collections.emptySet()).isEmpty();
    }

    static ShuffleScope selected(SharedPreferences preferences) {
        return stored(preferences).withFavourites(hasFavourites(preferences));
    }

    ShuffleScope withFavourites(boolean hasFavourites) {
        return this == FAVOURITES && !hasFavourites ? SEQUENTIAL : this;
    }
}
