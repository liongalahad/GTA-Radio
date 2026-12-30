package app.frequencymobile.radio;

import android.content.SharedPreferences;

enum BackgroundMode {
    MOVING(R.string.background_moving),
    FIXED(R.string.background_fixed);

    private static final String KEY = "player_background_fixed";
    final int label;

    BackgroundMode(int label) { this.label = label; }

    static BackgroundMode selected(SharedPreferences preferences) {
        return preferences.getBoolean(KEY, false) ? FIXED : MOVING;
    }

    void save(SharedPreferences preferences) {
        preferences.edit().putBoolean(KEY, this == FIXED).apply();
    }
}
