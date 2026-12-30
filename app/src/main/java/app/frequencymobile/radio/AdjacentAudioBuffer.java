package app.frequencymobile.radio;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DefaultRendererCapabilitiesList;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.RendererCapabilitiesList;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.preload.PreloadException;
import androidx.media3.exoplayer.source.preload.PreloadMediaSource;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.common.util.concurrent.SettableFuture;
import java.util.HashMap;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;

@UnstableApi
final class AdjacentAudioBuffer implements PreloadMediaSource.PreloadControl {
    private static final long TARGET_BUFFER_US = 2_000_000;
    private static final long MAX_AGE_MS = 20_000;
    private static final long PROBE_WAIT_MS = 10_000;
    private static final long PROBE_TIMEOUT_MS = 18_000;
    private static final long PROBE_MIN_PLAYBACK_BUFFER_MS = 8_000;

    record Target(MediaItem item, long positionMs) {}
    private record Probe(PreloadMediaSource source, SettableFuture<Boolean> result) {}

    private static final class Buffer {
        final PreloadMediaSource source;
        final long positionMs;
        final long startedAtMs = SystemClock.elapsedRealtime();
        boolean ready;
        boolean failed;

        Buffer(PreloadMediaSource source, long positionMs) {
            this.source = source;
            this.positionMs = positionMs;
        }
    }

    private final Handler callbacks = new Handler(Looper.getMainLooper());
    private final HandlerThread playbackThread = new HandlerThread("RadioPlayback", Process.THREAD_PRIORITY_AUDIO);
    private final Map<String, Buffer> buffers = new HashMap<>();
    private final PreloadFailures failures = new PreloadFailures();
    private final PlaybackDiagnostics diagnostics;
    private final BiConsumer<String, String> onSourceSkipped;
    private final PreloadMediaSource.Factory factory;
    private final RendererCapabilitiesList renderers;
    private final DefaultTrackSelector selector;
    private PreloadMediaSource playing;
    private Probe probe;
    private boolean released;
    private boolean speculationEnabled = true;
    final ExoPlayer player;
    final AdaptiveLoadControl loadControl = new AdaptiveLoadControl();

    AdjacentAudioBuffer(Context context, RadioDiscovery discovery, PlaybackDiagnostics diagnostics,
            BiConsumer<String, String> onSourceSkipped) {
        this.diagnostics = diagnostics;
        MediaSource.Factory mediaSources = discovery.mediaSourceFactory(loadControl::seconds);
        this.onSourceSkipped = onSourceSkipped;
        DefaultRenderersFactory rendererFactory = new DefaultRenderersFactory(context);
        renderers = new DefaultRendererCapabilitiesList.Factory(rendererFactory).createRendererCapabilitiesList();
        selector = new DefaultTrackSelector(context);
        DefaultBandwidthMeter bandwidth = DefaultBandwidthMeter.getSingletonInstance(context);
        selector.init(() -> {}, bandwidth);
        playbackThread.start();
        Looper looper = playbackThread.getLooper();
        factory = new PreloadMediaSource.Factory(mediaSources, this, selector, bandwidth,
                renderers.getRendererCapabilities(), loadControl.getAllocator(), looper);
        player = new ExoPlayer.Builder(context, rendererFactory, mediaSources)
                .setPlaybackLooper(looper)
                .setBandwidthMeter(bandwidth)
                .setLoadControl(loadControl)
                .build();
    }

    void retryAfterRecovery() {
        boolean retry = failures.resetAfterRecovery();
        buffers.values().removeIf(buffer -> {
            if (!buffer.failed) return false;
            buffer.source.releasePreloadMediaSource();
            return true;
        });
        if (retry) diagnostics.record("Preload", "Session recovered · retrying nearby stations");
    }

    void setProfile(PreloadPolicy.Profile profile) {
        loadControl.target.profile(profile);
        setSpeculationEnabled(profile != PreloadPolicy.Profile.LOW);
    }

    void setSpeculationEnabled(boolean enabled) {
        if (speculationEnabled == enabled) return;
        speculationEnabled = enabled;
        if (!enabled) {
            if (probe != null) finishProbe(probe.source, false);
            refresh(Collections.emptyList());
        }
    }

    void refresh(List<Target> targets) {
        if (!speculationEnabled && !targets.isEmpty()) {
            refresh(Collections.emptyList());
            return;
        }
        long now = SystemClock.elapsedRealtime();
        buffers.values().removeIf(buffer -> {
            boolean needed = targets.stream().anyMatch(target -> matches(buffer, target.item));
            if (needed && now - buffer.startedAtMs < MAX_AGE_MS) return false;
            buffer.source.releasePreloadMediaSource();
            return true;
        });
        for (Target target : targets) {
            buffers.computeIfAbsent(target.item.mediaId, id -> {
                var source = factory.createMediaSource(target.item);
                source.preload(target.positionMs * 1_000);
                return new Buffer(source, target.positionMs);
            });
        }
    }

    int pendingLoads() {
        return (int) buffers.values().stream().filter(buffer -> !buffer.ready && !buffer.failed).count();
    }

    boolean shouldSkip(String stationId, String videoId) {
        return failures.shouldSkip(stationId, videoId, SystemClock.elapsedRealtime());
    }

    void recordSuccess(String stationId, String videoId) {
        failures.recordSuccess(stationId, videoId);
    }

    ListenableFuture<Boolean> probe(MediaItem item, long positionMs) {
        SettableFuture<Boolean> result = SettableFuture.create();
        long waitUntil = SystemClock.elapsedRealtime() + PROBE_WAIT_MS;
        callbacks.post(() -> startProbe(item, positionMs, waitUntil, result));
        return result;
    }

    private void startProbe(MediaItem item, long positionMs, long waitUntil, SettableFuture<Boolean> result) {
        if (result.isDone()) return;
        if (released || !speculationEnabled || probe != null) {
            result.set(false);
            return;
        }
        if (player.getPlayWhenReady()
                && (player.getPlaybackState() == Player.STATE_BUFFERING
                || player.isPlaying() && player.getTotalBufferedDuration() < PROBE_MIN_PLAYBACK_BUFFER_MS)) {
            if (SystemClock.elapsedRealtime() < waitUntil) {
                callbacks.postDelayed(() -> startProbe(item, positionMs, waitUntil, result), 1_000);
            } else {
                result.set(false);
            }
            return;
        }
        PreloadMediaSource source = factory.createMediaSource(item);
        probe = new Probe(source, result);
        result.addListener(() -> {
            if (result.isCancelled()) callbacks.post(() -> finishProbe(source, false));
        }, MoreExecutors.directExecutor());
        callbacks.postDelayed(() -> finishProbe(source, false), PROBE_TIMEOUT_MS);
        source.preload(positionMs * 1_000);
    }

    private boolean finishProbe(PreloadMediaSource source, boolean passed) {
        Probe active = probe;
        if (active == null || active.source != source) return false;
        probe = null;
        source.releasePreloadMediaSource();
        active.result.set(passed);
        return true;
    }

    void cancelUnfinished() {
        buffers.values().removeIf(buffer -> {
            if (buffer.ready) return false;
            buffer.source.releasePreloadMediaSource();
            return true;
        });
    }

    String setStation(MediaItem item, long positionMs, boolean exactPosition) {
        loadControl.target.tune();
        Buffer buffer = buffers.remove(item.mediaId);
        PreloadMediaSource previous = playing;
        playing = null;
        String state = "cold";
        if (buffer != null && !buffer.failed && matches(buffer, item)
                && SystemClock.elapsedRealtime() - buffer.startedAtMs < MAX_AGE_MS
                && (exactPosition ? positionMs == buffer.positionMs
                    : positionMs >= buffer.positionMs && positionMs - buffer.positionMs < MAX_AGE_MS)) {
            // Media3 reuses the prepared period when playback starts at its buffered position.
            playing = buffer.source;
            player.setMediaSource(playing, buffer.positionMs);
            state = buffer.ready ? "buffered" : "preparing";
        } else {
            if (buffer != null) buffer.source.releasePreloadMediaSource();
            player.setMediaItem(item, positionMs);
        }
        if (previous != null) previous.releasePreloadMediaSource();
        return state;
    }

    private boolean matches(Buffer buffer, MediaItem item) {
        MediaItem buffered = buffer.source.getMediaItem();
        return buffered.mediaId.equals(item.mediaId)
                && Objects.equals(buffered.localConfiguration, item.localConfiguration);
    }

    @Override public boolean onSourcePrepared(PreloadMediaSource source) { return true; }
    @Override public boolean onTracksSelected(PreloadMediaSource source) { return true; }
    @Override public void onUsedByPlayer(PreloadMediaSource source) {}

    @Override public boolean onContinueLoadingRequested(PreloadMediaSource source, long bufferedDurationUs) {
        if (bufferedDurationUs < TARGET_BUFFER_US) return true;
        callbacks.post(() -> {
            if (!finishProbe(source, true)) markReady(source);
        });
        return false;
    }

    @Override public void onLoadedToTheEndOfSource(PreloadMediaSource source) {
        callbacks.post(() -> {
            if (!finishProbe(source, false)) markReady(source);
        });
    }

    private void markReady(PreloadMediaSource source) {
        MediaItem item = source.getMediaItem();
        Buffer buffer = buffers.get(item.mediaId);
        if (buffer == null || buffer.source != source || buffer.failed || buffer.ready) return;
        buffer.ready = true;
        String videoId = item.localConfiguration.uri.getQueryParameter("video");
        if (videoId != null) recordSuccess(item.mediaId, videoId);
    }

    @Override public void onPreloadError(PreloadException error, PreloadMediaSource source) {
        callbacks.post(() -> {
            if (finishProbe(source, false)) return;
            MediaItem item = source.getMediaItem();
            Buffer buffer = buffers.get(item.mediaId);
            if (buffer == null || buffer.source != source || buffer.failed) return;
            buffer.failed = true;
            String videoId = item.localConfiguration.uri.getQueryParameter("video");
            if (videoId == null) return;
            boolean skip = failures.recordFailure(item.mediaId, videoId, SystemClock.elapsedRealtime());
            diagnostics.record(item.mediaId, skip
                    ? "Audio preload failed twice · temporarily skipping"
                    : "Audio preload failed");
            if (skip) onSourceSkipped.accept(item.mediaId, videoId);
        });
    }

    void release() {
        released = true;
        if (probe != null) finishProbe(probe.source, false);
        refresh(Collections.emptyList());
        player.release();
        if (playing != null) playing.releasePreloadMediaSource();
        callbacks.removeCallbacksAndMessages(null);
        new Handler(playbackThread.getLooper()).post(() -> {
            selector.release();
            renderers.release();
            playbackThread.quitSafely();
        });
    }
}
