package app.frequencymobile.radio;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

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

    static Mode mode(Profile profile, boolean playing, boolean healthy, long listeningMs, boolean shuffle) {
        if (shuffle) return mode(profile, playing, healthy, listeningMs);
        if (!playing || (!healthy && profile != Profile.HIGH)) return Mode.SUSPENDED;
        return switch (profile) {
            case HIGH -> Mode.FULL;
            case BALANCED -> Mode.NEXT_ONLY;
            case LOW -> Mode.URL_ONLY;
        };
    }

    record Targets<T>(Set<T> audio, Set<T> urls) {}

    static <T> Targets<T> targets(Mode mode, boolean shuffle, T current, T next, T previous,
                                  T secondNext, T secondPrevious, List<T> upcoming) {
        Set<T> audio = new LinkedHashSet<>(), urls = new LinkedHashSet<>();
        if (mode == Mode.SUSPENDED) return new Targets<>(audio, urls);
        urls.add(next);
        urls.add(previous);
        if (shuffle) {
            urls.addAll(upcoming);
            urls.add(secondNext);
            urls.add(secondPrevious);
        } else if (mode == Mode.FULL) {
            urls.add(secondNext);
        }
        if (mode == Mode.FULL || mode == Mode.ACTIVE || mode == Mode.NEXT_ONLY) audio.add(next);
        if (mode == Mode.FULL || mode == Mode.ACTIVE) audio.add(previous);
        if (mode == Mode.FULL) {
            if (shuffle) audio.addAll(upcoming);
            else audio.add(secondNext);
        } else if (shuffle && mode == Mode.ACTIVE && !upcoming.isEmpty()) {
            audio.add(upcoming.get(0));
        }
        audio.remove(current);
        audio.remove(null);
        urls.remove(current);
        urls.remove(null);
        return new Targets<>(audio, urls);
    }

    private PreloadPolicy() {}
}
