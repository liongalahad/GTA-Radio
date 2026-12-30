package app.frequencymobile.radio;

import android.content.SharedPreferences;

enum NowPlayingSkin {
    SYNTHPOP("synthpop", R.string.skin_synthpop),
    MODERN("modern", R.string.skin_modern),
    RETRO("retro", R.string.skin_retro),
    CAROUSEL("carousel", R.string.skin_carousel),
    WHEEL("wheel", R.string.skin_wheel);

    private static final String KEY = "now_playing_skin";
    private static final String LEGACY_RETRO_KEY = "retro_radio_skin";

    private final String value;
    final int label;

    NowPlayingSkin(String value, int label) {
        this.value = value;
        this.label = label;
    }

    static NowPlayingSkin selected(SharedPreferences prefs) {
        String saved = prefs.getString(KEY, "");
        for (NowPlayingSkin skin : values()) {
            if (skin.value.equals(saved)) return skin;
        }
        return prefs.contains(LEGACY_RETRO_KEY) ? (prefs.getBoolean(LEGACY_RETRO_KEY, true) ? RETRO : MODERN) : SYNTHPOP;
    }

    void save(SharedPreferences prefs) {
        prefs.edit().putString(KEY, value).apply();
    }
}
