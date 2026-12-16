package app.frequencymobile.radio;

import android.content.SharedPreferences;

enum TuningEffect {
    RANDOM("random", R.string.tuning_random),
    STATIC("static", R.string.tuning_static),
    DIAL("dial", R.string.tuning_dial),
    FM("fm", R.string.tuning_fm),
    OFF("off", R.string.tuning_off);

    static final String KEY = "tuning_effect";
    private final String value;
    final int label;

    TuningEffect(String value, int label) {
        this.value = value;
        this.label = label;
    }

    static TuningEffect selected(SharedPreferences preferences) {
        String saved = preferences.getString(KEY, "");
        for (TuningEffect effect : values()) {
            if (effect.value.equals(saved)) return effect;
        }
        return RANDOM;
    }

    void save(SharedPreferences preferences) {
        preferences.edit().putString(KEY, value).apply();
    }
}
