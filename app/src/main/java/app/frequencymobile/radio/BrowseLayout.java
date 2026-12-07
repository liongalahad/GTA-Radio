package app.frequencymobile.radio;

import android.content.SharedPreferences;

enum BrowseLayout {
    GALLERY("gallery", R.string.browse_layout_gallery),
    ORIGINAL("original", R.string.browse_layout_original);

    private static final String KEY = "browse_layout";
    private final String value;
    final int label;

    BrowseLayout(String value, int label) {
        this.value = value;
        this.label = label;
    }

    static BrowseLayout selected(SharedPreferences preferences) {
        return ORIGINAL.value.equals(preferences.getString(KEY, "")) ? ORIGINAL : GALLERY;
    }

    void save(SharedPreferences preferences) {
        preferences.edit().putString(KEY, value).apply();
    }
}
