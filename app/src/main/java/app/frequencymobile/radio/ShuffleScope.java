package app.frequencymobile.radio;

import android.content.SharedPreferences;
import java.util.Collections;

enum ShuffleScope {
    ALL(R.string.shuffle_all_games), GAME(R.string.shuffle_current_game), FAVOURITES(R.string.shuffle_favourites);

    static final String KEY = "shuffle_scope";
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
        return ALL;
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
        return this == FAVOURITES && !hasFavourites ? ALL : this;
    }
}
