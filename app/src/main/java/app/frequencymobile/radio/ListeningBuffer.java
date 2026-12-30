package app.frequencymobile.radio;

// Main-thread player events supply the clock, the playback thread reads the target.
final class ListeningBuffer {
    private PreloadPolicy.Profile profile = PreloadPolicy.Profile.LOW;
    private long listenedMs;
    private long since = -1;

    synchronized void profile(PreloadPolicy.Profile value) { profile = value; }

    synchronized void tune() {
        listenedMs = 0;
        since = -1;
    }

    synchronized void playing(boolean active, long now) {
        if (active == (since >= 0)) return;
        if (!active) listenedMs += Math.max(0, now - since);
        since = active ? now : -1;
    }

    synchronized int seconds(long now) {
        long elapsed = listenedMs + (since < 0 ? 0 : Math.max(0, now - since));
        return switch (profile) {
            case LOW -> elapsed < 10_000 ? 4 : elapsed < 30_000 ? 10 : 20;
            case BALANCED -> elapsed < 10_000 ? 8 : elapsed < 30_000 ? 20 : 35;
            case HIGH -> elapsed < 10_000 ? 15 : elapsed < 30_000 ? 30 : 50;
        };
    }
}
