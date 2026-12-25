package app.frequencymobile.radio;

/** Audio target count is independent of source URL preparation. */
final class PreloadPolicy {
    static final String WIFI_KEY = "wifi_data_mode";
    static final String METERED_KEY = "metered_data_mode";

    enum Profile {
        HIGH(R.string.data_high, R.string.data_high_option),
        BALANCED(R.string.data_balanced, R.string.data_balanced_option),
        LOW(R.string.data_low, R.string.data_low_option);

        final int label;
        final int option;
        Profile(int label, int option) { this.label = label; this.option = option; }

        static String key(boolean metered) { return metered ? METERED_KEY : WIFI_KEY; }

        static Profile selected(boolean metered, String stored) {
            if (stored != null) {
                try { return valueOf(stored); }
                catch (IllegalArgumentException ignored) { /* Use default for an invalid saved value. */ }
            }
            return metered ? BALANCED : HIGH;
        }
    }

    enum Mode { FULL, ACTIVE, NEXT_ONLY, URL_ONLY, SUSPENDED }

    static Mode mode(Profile profile, boolean playing, boolean healthy, long listeningMs) {
        if (!playing) return Mode.SUSPENDED;
        if (profile == Profile.HIGH) return Mode.FULL;
        if (!healthy) return Mode.SUSPENDED;
        if (profile == Profile.LOW || listeningMs >= 300_000) return Mode.URL_ONLY;
        if (listeningMs >= 120_000) return Mode.NEXT_ONLY;
        return Mode.ACTIVE;
    }

    private PreloadPolicy() {}
}
