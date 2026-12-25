package app.frequencymobile.radio;

import android.content.SharedPreferences;
import java.util.Collections;
import java.util.HashSet;

final class StationExclusions {
    static final String KEY = "excluded_stations";

    static boolean contains(SharedPreferences prefs, String id) {
        var excluded = prefs.getStringSet(KEY, Collections.emptySet());
        int slash = id.indexOf('/');
        return excluded.contains(id) || (slash > 0 && excluded.contains(id.substring(0, slash + 1)));
    }

    // A game has its own key ("vc/"), so restoring it never clears station keys ("vc/flash-fm").
    static void setGame(SharedPreferences prefs, String gameId, boolean exclude) {
        set(prefs, gameId + "/", exclude);
    }

    static void set(SharedPreferences prefs, String id, boolean exclude) {
        var excluded = new HashSet<>(prefs.getStringSet(KEY, Collections.emptySet()));
        if (exclude ? !excluded.add(id) : !excluded.remove(id)) return;
        var editor = prefs.edit().putStringSet(KEY, excluded);
        if (exclude) {
            var saved = new HashSet<>(prefs.getStringSet(RadioService.FAVOURITES_KEY, Collections.emptySet()));
            if (id.endsWith("/") ? saved.removeIf(station -> station.startsWith(id)) : saved.remove(id)) {
                editor.putStringSet(RadioService.FAVOURITES_KEY, saved);
                if (saved.isEmpty()) ShuffleScope.clearFavouriteModes(prefs, editor);
            }
        }
        editor.apply();
    }
}
