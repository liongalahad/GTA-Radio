package app.frequencymobile.radio;

import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.net.Uri;
import android.net.ConnectivityManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import androidx.annotation.OptIn;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.ForwardingPlayer;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.source.LoadEventInfo;
import androidx.media3.exoplayer.source.MediaLoadData;
import androidx.media3.session.CommandButton;
import androidx.media3.session.DefaultMediaNotificationProvider;
import androidx.media3.session.LibraryResult;
import androidx.media3.session.MediaConstants;
import androidx.media3.session.MediaLibraryService;
import androidx.media3.session.MediaSession;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionError;
import androidx.media3.session.SessionResult;
import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.Set;

@OptIn(markerClass = UnstableApi.class)
public final class RadioService extends MediaLibraryService {
    static final String TUNE = "app.frequencymobile.radio.TUNE";
    static final String STATION_ID = "station_id";
    static final String TUNE_TARGET = "tune_target";
    static final String STEP_DIRECTION = "direction";
    static final String TUNE_STATUS = "tune_status";
    static final int TUNE_SEARCHING = 1;
    static final int TUNE_EXHAUSTED = 2;
    static final int TUNE_REBUFFERING = 3;
    static final int TUNE_CHANGING_SOURCE = 4;
    static final String VIDEO_ID = "video_id";
    static final String PREFS = "frequency";
    static final String FAVOURITES_KEY = "favourites";
    static final String FAVOURITES_PLAYBACK = "favourites_playback";
    static final SessionCommand STEP_STATION = new SessionCommand("radio.step_station", Bundle.EMPTY);
    static final SessionCommand PLAYBACK_DETAILS = new SessionCommand("radio.playback_details", Bundle.EMPTY);
    static final String PLAYBACK_REPORT = "playback_report";
    static final SessionCommand SHUFFLE = new SessionCommand("radio.shuffle_station", Bundle.EMPTY);
    static final SessionCommand PLAY_RECORDING = new SessionCommand("radio.play_recording", Bundle.EMPTY);
    private static final SessionCommand FAVOURITE = new SessionCommand("radio.toggle_favourite", Bundle.EMPTY);
    private static final int TUNING_FADE_MS = 120;
    private static final long STATION_TIMEOUT_MS = 17_000;
    private static final long PRELOAD_MIN_BUFFER_MS = 8_000;
    private static final int MAX_FAILED_RECORDINGS = 4;

    private record TuneTarget(String stationId, int direction) {}

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random random = new Random();
    private final StationHistory<Catalog.Station> history = new StationHistory<>();
    private final ShuffleQueue<Catalog.Station> shuffleQueue = new ShuffleQueue<>();
    private final PlaybackDiagnostics playbackDiagnostics = PlaybackDiagnostics.shared;
    private Catalog catalog;
    private RadioLibrary library;
    private SharedPreferences preferences;
    private ExoPlayer engine;
    private AdjacentAudioBuffer adjacentAudio;
    private MediaLibrarySession session;
    private TuningSound tuningSound;
    private boolean tuningMuted;
    private float volumeBeforeTune;
    private long earliestHandoff;
    private long fadeStarted;
    private boolean handoffScheduled;
    private boolean stationChangedWhilePaused;
    private boolean bufferRefreshScheduled;
    private long lastTuneAt = SystemClock.elapsedRealtime();
    private PreloadPolicy.Mode lastPreloadMode;

    private PreloadPolicy.Profile dataProfile(boolean metered) {
        return PreloadPolicy.Profile.selected(metered,
                preferences.getString(PreloadPolicy.Profile.key(metered), null));
    }

    private PreloadPolicy.Profile dataProfile() { return dataProfile(meteredNetwork()); }

    private boolean meteredNetwork() {
        ConnectivityManager manager = getSystemService(ConnectivityManager.class);
        return manager == null || manager.isActiveNetworkMetered();
    }
    private long tuneStartedAt;
    private long requestStartedAt;
    private String pausedStation;
    private long pausedAt, pausedPosition;
    private int selectionGeneration;
    private boolean destroyed;
    private boolean restoreSelection = true;

    private long livePosition(Catalog.Station station, long duration) {
        if (!station.id.equals(pausedStation)) return C.TIME_UNSET;
        long elapsed = SystemClock.elapsedRealtime() - pausedAt;
        playbackDiagnostics.record(station.id, "Retuning live after pause · " + elapsed + " ms");
        return RecordingPosition.afterPause(pausedPosition, elapsed, duration);
    }

    private void restoreSelectionIfReady() {
        if (!restoreSelection || destroyed || catalog.discovery.catalogueRestoring()) return;
        Catalog.Station saved = catalog.preferredStation(preferences.getString(STATION_ID, Catalog.DEFAULT_STATION));
        if (saved == null) return;
        restoreSelection = false;
        if (!engine.getPlayWhenReady() && engine.getPlaybackState() == Player.STATE_IDLE) {
            engine.setMediaItem(makeItem(saved));
        }
    }
    private final StationFailures stationFailures = new StationFailures();
    private static final String LAST_FAILURE = "last_playback_failure";

    private void saveFailure(String message) {
        playbackDiagnostics.record(currentStationId(), message);
        String report = java.time.LocalDate.now() + " · " + playbackDiagnostics.report(
                currentStationId(), engine.getTotalBufferedDuration()) + "\n"
                + ScanNetworkDiagnosticsKt.networkSnapshot(getSystemService(ConnectivityManager.class));
        preferences.edit().putString(LAST_FAILURE, report).apply();
    }

    private boolean retryAfterStationFailures(PlaybackException error) {
        Catalog.Station station = current();
        String video = activeVideoId();
        if (station == null || video == null || !engine.getPlayWhenReady() || engine.isPlaying()) return false;
        RadioDiscovery.Source source = catalog.discovery.checkedSource(station.id, video);
        if (source == null) return false;
        long now = SystemClock.elapsedRealtime();
        boolean early = LoadRecovery.INSTANCE.matches(error, video);
        if (early ? !stationFailures.retryOriginal(now) : !stationFailures.needsReset(station.id, now)) return false;
        String reason = early ? "Two load errors on same recording" : "Two stations failed";
        long position = engine.getCurrentPosition();
        cancelRecordingRecovery();
        handler.removeCallbacks(stationTimeout);
        catalog.discovery.warmStationUrls(Collections.emptyList());
        adjacentAudio.setSpeculationEnabled(false);
        adjacentAudio.retryAfterRecovery();
        saveFailure(reason + " · refreshing session and retrying original at " + position + " ms");
        int generation = selectionGeneration;
        // Let Media3 finish delivering the error before replacing the failed item.
        handler.post(() -> {
            if (destroyed || generation != selectionGeneration || !engine.getPlayWhenReady()
                    || engine.isPlaying() || current() != station || !Objects.equals(activeVideoId(), video)) return;
            catalog.discovery.resetPlaybackSession(video, reason);
            setTuneStatus(TUNE_CHANGING_SOURCE);
            playStation(station, source, false, position);
            if (stationSearch != null) scheduleStationTimeout(stationTimeoutMs());
        });
        return true;
    }

    private final Runnable recoveryDeadline = this::expireRecovery;
    private void expireRecovery() {
        if (engine.isPlaying() || !engine.getPlayWhenReady()
                || engine.getPlaybackSuppressionReason() != Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
            endRequest();
            return;
        }
        if (retryAfterStationFailures(null)) return;
        playbackDiagnostics.record(currentStationId(), "Recovery time limit reached");
        cancelRecordingRecovery();
        finishStationSearch(TUNE_EXHAUSTED);
        stopTuning();
        engine.pause();
        engine.stop();
    }

    private void beginRequest() {
        if (requestStartedAt != 0) return;
        requestStartedAt = SystemClock.elapsedRealtime();
        handler.postDelayed(recoveryDeadline, catalog.discovery.ipv4RecoveryPossible() ? 40000 : 18000);
    }

    private void endRequest() {
        handler.removeCallbacks(recoveryDeadline);
        requestStartedAt = 0;
    }
    private String tuneBufferState;
    private boolean tuneHasPlayed;
    private long rebufferStartedAt;
    private StationSearch<Catalog.Station> stationSearch;
    private boolean stationSearchFromFavourites;
    private final Set<String> failedRecordings = new HashSet<>();
    private ListenableFuture<List<RadioDiscovery.Recording>> recordingRecovery;
    private int tuneStatus;
    private TuneTarget tuneTarget;
    private final Runnable handoff = this::fadeTuningIntoStation;
    private final Runnable stationTimeout = this::tryNextStation;
    private final Runnable refreshAudio = this::refreshAudioBuffers;
    private final Runnable discoveryListener = this::catalogChanged;
    private final Object playbackUse = new Object();
    private final Object carUse = new Object();
    private final Set<MediaSession.ControllerInfo> carControllers = new HashSet<>();
    private final Map<String, List<String>> browseSizes = new HashMap<>();
    private final SharedPreferences.OnSharedPreferenceChangeListener preferenceListener = (prefs, key) -> {
        if (StationExclusions.KEY.equals(key)) {
            shuffleQueue.clear();
            Catalog.Station station = current();
            if (catalog.excluded(station)) {
                boolean resume = engine.getPlayWhenReady() && engine.getPlaybackState() != Player.STATE_IDLE;
                cancelRecordingRecovery();
                finishStationSearch(0, null);
                stopTuning();
                Catalog.Station next = adjacent(station, 1);
                if (next == null) {
                    engine.pause();
                    engine.stop();
                    engine.clearMediaItems();
                } else if (resume) {
                    tune(next);
                } else {
                    engine.pause();
                    moveToStation(next);
                }
            }
            catalogChanged();
            if (engine.isPlaying()) {
                handler.removeCallbacks(refreshAudio);
                refreshAudioBuffers();
            }
        } else if (Catalog.OLDEST_FIRST.equals(key)) {
            notifyBrowseSize(RadioLibrary.GAMES);
        } else if (FAVOURITES_KEY.equals(key)) {
            notifyBrowseSize(RadioLibrary.FAVOURITES);
            updateCarButtons();
            if (engine.isPlaying()) updatePreloads();
        } else if (ShuffleScope.KEY.equals(key)) {
            shuffleQueue.clear();
            updateCarButtons();
            updatePreloads();
            if (engine.isPlaying()) {
                handler.removeCallbacks(refreshAudio);
                refreshAudioBuffers();
            }
        } else if (PreloadPolicy.WIFI_KEY.equals(key) || PreloadPolicy.METERED_KEY.equals(key)) {
            adjacentAudio.setProfile(dataProfile());
            lastPreloadMode = null;
            updatePreloads();
        } else if (TuningEffect.KEY.equals(key) && TuningEffect.selected(prefs) == TuningEffect.OFF) {
            stopTuning();
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        var notification = new DefaultMediaNotificationProvider.Builder(this).build();
        notification.setSmallIcon(R.drawable.ic_radio_system);
        setMediaNotificationProvider(notification);
        catalog = Catalog.get(this);
        library = new RadioLibrary(this, catalog);
        preferences = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!ShuffleScope.hasFavourites(preferences)) {
            SharedPreferences.Editor editor = preferences.edit();
            ShuffleScope.clearFavouriteModes(preferences, editor);
            editor.apply();
        }
        adjacentAudio = new AdjacentAudioBuffer(this, catalog.discovery, playbackDiagnostics,
                this::reassessSource);
        adjacentAudio.setProfile(dataProfile());
        engine = adjacentAudio.player;
        engine.addAnalyticsListener(new AnalyticsListener() {
            @Override public void onLoadError(EventTime event, LoadEventInfo info, MediaLoadData data,
                    IOException error, boolean canceled) {
                playbackDiagnostics.record(eventStation(event), "Load error · " + LoadRecovery.INSTANCE.describe(error));
            }

            @Override public void onAudioUnderrun(EventTime event, int bufferSize, long bufferSizeMs,
                    long elapsedSinceLastFeedMs) {
                playbackDiagnostics.record(eventStation(event),
                        "Audio output underrun · " + elapsedSinceLastFeedMs + " ms since last audio feed · "
                        + event.totalBufferedDurationMs + " ms buffered");
            }
        });
        engine.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true);
        engine.setHandleAudioBecomingNoisy(true);
        engine.setWakeMode(C.WAKE_MODE_LOCAL);
        engine.setRepeatMode(Player.REPEAT_MODE_ONE);
        tuningSound = new TuningSound(this);
        engine.addListener(new Player.Listener() {
            @Override public void onPlayerError(PlaybackException error) {
                if (stationSearch == null && error instanceof ExoPlaybackException failure
                        && failure.type == ExoPlaybackException.TYPE_SOURCE && !recoverRecording(error)
                        && engine.getPlayWhenReady()) {
                    endRequest();
                    setTuneStatus(TUNE_EXHAUSTED);
                }
            }

            @Override public void onEvents(Player player, Player.Events events) {
                adjacentAudio.loadControl.target.playing(engine.isPlaying(), SystemClock.elapsedRealtime());
                if (engine.isPlaying()) history.record(current());
                updateStationSearch();
                updatePlaybackBuffering();
                if (stationSearch == null || engine.getPlayerError() == null) updateTuning();
                if (events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED)
                        || events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)
                        || events.contains(Player.EVENT_IS_PLAYING_CHANGED)
                        || events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                    boolean inUse = engine.getPlayWhenReady() && engine.getPlaybackState() != Player.STATE_IDLE;
                    catalog.discovery.setInUse(playbackUse, inUse);
                    boolean busy = engine.getPlayWhenReady() && !engine.isPlaying()
                            && (engine.getPlaybackState() == Player.STATE_BUFFERING || recordingRecovery != null);
                    catalog.discovery.playbackState(engine.getPlayWhenReady() ? activeVideoId() : null,
                            engine.isPlaying(), busy);
                    if (!engine.getPlayWhenReady() && engine.getPlaybackState() == Player.STATE_IDLE
                            && recordingRecovery == null) endRequest();
                    if (engine.isPlaying() || !inUse || (dataProfile() != PreloadPolicy.Profile.HIGH && busy)
                            || engine.getPlaybackState() == Player.STATE_ENDED
                            || engine.getPlaybackSuppressionReason() != Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
                        updatePreloads();
                    }
                    if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) && engine.isPlaying()) {
                        stationFailures.playing();
                        if (tuneStartedAt != 0) lastTuneAt = SystemClock.elapsedRealtime();
                        if (tuneStatus == TUNE_CHANGING_SOURCE) setTuneStatus(0);
                        if (requestStartedAt != 0) {
                            playbackDiagnostics.record(currentStationId(), "Playing · total "
                                    + (SystemClock.elapsedRealtime() - requestStartedAt) + " ms");
                        }
                        endRequest();
                        failedRecordings.clear();
                        boolean justStarted = tuneStartedAt != 0;
                        if (justStarted) {
                            Log.d("RadioTune", tuneBufferState + " source ready after "
                                    + (SystemClock.elapsedRealtime() - tuneStartedAt) + " ms");
                            playbackDiagnostics.record(currentStationId(), tuneBufferState + " source ready after "
                                    + (SystemClock.elapsedRealtime() - tuneStartedAt) + " ms · "
                                    + engine.getTotalBufferedDuration() + " ms buffered");
                            tuneStartedAt = 0;
                        }
                        MediaItem item = engine.getCurrentMediaItem();
                        if (item != null && item.localConfiguration != null) {
                            String id = item.localConfiguration.uri.getQueryParameter("video");
                            if (id != null) {
                                adjacentAudio.recordSuccess(item.mediaId, id);
                                if (justStarted) {
                                    String format = catalog.discovery.playbackFormat(id);
                                    if (format != null) playbackDiagnostics.record(item.mediaId, format);
                                }
                                catalog.discovery.recordPlayback(item.mediaId, id);
                            }
                        }
                    }
                }
                if (session != null && events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) updateCarButtons();
            }
        });

        String previous = preferences.getString(STATION_ID, Catalog.DEFAULT_STATION);
        Catalog.Station start = catalog.preferredStation(previous);
        if (start == null && !catalog.excluded(catalog.station(Catalog.DEFAULT_STATION))) {
            start = catalog.station(Catalog.DEFAULT_STATION);
        }
        if (start != null) engine.setMediaItem(makeItem(start));

        PendingIntent activity = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        session = new MediaLibrarySession.Builder(this, new RadioPlayer(engine), new SessionCallback())
                .setSessionActivity(activity)
                .setMediaButtonPreferences(carButtons(start))
                .build();
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener);
        catalog.discovery.addDiscoveryListener(discoveryListener);
        catalog.discovery.localCatalogue().addListener(this::restoreSelectionIfReady, handler::post);
    }

    private Set<String> favourites() {
        return preferences.getStringSet(FAVOURITES_KEY, Collections.emptySet());
    }

    static void toggleFavourite(SharedPreferences preferences, String stationId) {
        if (StationExclusions.contains(preferences, stationId)) return;
        Set<String> updated = new HashSet<>(preferences.getStringSet(FAVOURITES_KEY, Collections.emptySet()));
        boolean startedEmpty = updated.isEmpty();
        if (!updated.remove(stationId)) updated.add(stationId);
        SharedPreferences.Editor editor = preferences.edit().putStringSet(FAVOURITES_KEY, updated);
        if (startedEmpty || updated.isEmpty()) ShuffleScope.clearFavouriteModes(preferences, editor);
        editor.apply();
    }


    private void updateCarButtons() {
        List<CommandButton> buttons = carButtons(current());
        session.setMediaButtonPreferences(buttons);
        MediaSession.ControllerInfo notification = session.getMediaNotificationControllerInfo();
        if (notification != null) session.setMediaButtonPreferences(notification, buttons);
        for (var car : carControllers) session.setMediaButtonPreferences(car, buttons);
    }

    private void catalogChanged() {
        restoreSelectionIfReady();
        Catalog.Station existing = current();
        if ((!catalog.available(existing) || engine.getCurrentMediaItem() == null) && !engine.isPlaying()) {
            if (stationSearch != null) {
                scheduleStationTimeout(0);
            } else {
                Catalog.Station fallback = favouritesPlayback() ? adjacent(existing, 1)
                        : catalog.preferredStation(preferences.getString(STATION_ID, Catalog.DEFAULT_STATION));
                if (fallback != null && (fallback != existing || engine.getCurrentMediaItem() == null)) {
                    engine.pause();
                    moveToStation(fallback);
                }
            }
        }
        notifyBrowseSize(RadioLibrary.GAMES);
        notifyBrowseSize(RadioLibrary.FAVOURITES);
        for (Catalog.Game game : catalog.games) notifyBrowseSize(RadioLibrary.GAME_PREFIX + game.id);
        updateCarButtons();
        if (engine.isPlaying()) updatePreloads();
    }

    private int lastPreloadRecovery;
    private void updatePreloads() {
        int generation = catalog.discovery.recoveredGeneration();
        if (generation > lastPreloadRecovery) {
            lastPreloadRecovery = generation;
            adjacentAudio.retryAfterRecovery();
        }
        if (!engine.isPlaying()) {
            if (lastPreloadMode != PreloadPolicy.Mode.SUSPENDED) {
                lastPreloadMode = PreloadPolicy.Mode.SUSPENDED;
                playbackDiagnostics.record("Preload", "Suspended · not playing");
            }
            catalog.discovery.warmStationUrls(Collections.emptyList());
            handler.removeCallbacks(refreshAudio);
            bufferRefreshScheduled = false;
            adjacentAudio.refresh(Collections.emptyList());
            return;
        }
        refreshPreloadTargets(current());
        scheduleBufferRefresh(850);
    }

    private Set<Catalog.Station> refreshPreloadTargets(Catalog.Station station) {
        Catalog.Station next = adjacent(station, 1);
        Catalog.Station previous = adjacent(station, -1);
        boolean shuffle = shuffleScope() != ShuffleScope.SEQUENTIAL;
        if (shuffle) refreshShuffleQueue(station);
        boolean metered = meteredNetwork();
        PreloadPolicy.Profile profile = dataProfile(metered);
        adjacentAudio.setProfile(profile);
        PreloadPolicy.Mode mode = PreloadPolicy.mode(profile, engine.isPlaying(),
                engine.getTotalBufferedDuration() >= PRELOAD_MIN_BUFFER_MS,
                SystemClock.elapsedRealtime() - lastTuneAt, shuffle);
        if (mode != lastPreloadMode) {
            lastPreloadMode = mode;
            playbackDiagnostics.record("Preload", (metered ? "Metered" : "Unmetered") + " · " + profile + " · " + mode);
        }
        Catalog.Station secondNext = (shuffle || mode == PreloadPolicy.Mode.FULL)
                && next != null && next != station ? adjacent(next, 1) : null;
        Catalog.Station secondPrevious = shuffle && previous != null && previous != station
                ? adjacent(previous, -1) : null;
        var targets = PreloadPolicy.targets(mode, shuffle, station, next, previous, secondNext,
                secondPrevious, shuffle ? shuffleQueue.upcoming() : Collections.emptyList());
        List<String> videoIds = new ArrayList<>(targets.urls().size());
        for (Catalog.Station target : targets.urls()) {
            RadioDiscovery.Source source = catalog.discovery.source(target.id);
            if (source != null) videoIds.add(source.videoId());
        }
        catalog.discovery.warmStationUrls(videoIds);
        return targets.audio();
    }

    private ShuffleScope shuffleScope() {
        return ShuffleScope.selected(preferences);
    }

    private List<Catalog.Station> shufflePool(ShuffleScope scope, Catalog.Station station) {
        return switch (scope) {
            case SEQUENTIAL -> Collections.emptyList();
            case ALL -> catalog.stations;
            case GAME -> station == null ? Collections.emptyList() : station.game.stations;
            case FAVOURITES -> catalog.favouriteStations(favourites());
        };
    }

    private void refreshShuffleQueue(Catalog.Station station) {
        ShuffleScope scope = shuffleScope();
        refreshShuffleQueue(station, scope, shufflePool(scope, station));
    }

    private void refreshShuffleQueue(Catalog.Station station, ShuffleScope scope, List<Catalog.Station> pool) {
        shuffleQueue.refresh(station, candidate -> pool.contains(candidate) && eligibleForNavigation(candidate),
                excluded -> {
                    if (scope == ShuffleScope.ALL) {
                        return catalog.randomStation(random, excluded, this::eligibleForNavigation);
                    }
                    List<Catalog.Station> choices = new ArrayList<>();
                    for (Catalog.Station candidate : pool) {
                        if (!excluded.contains(candidate) && eligibleForNavigation(candidate)) choices.add(candidate);
                    }
                    return choices.isEmpty() ? null : choices.get(random.nextInt(choices.size()));
                });
    }

    private boolean favouritesPlayback() {
        return preferences.getBoolean(FAVOURITES_PLAYBACK, false);
    }

    private void setFavouritesPlayback(boolean active) {
        if (favouritesPlayback() == active) return;
        preferences.edit().putBoolean(FAVOURITES_PLAYBACK, active).apply();
        if (engine.isPlaying()) updatePreloads();
    }

    private boolean eligibleForNavigation(Catalog.Station station) {
        if (station == null || catalog.excluded(station)) return false;
        RadioDiscovery.Source source = catalog.discovery.source(station.id);
        return source != null && !adjacentAudio.shouldSkip(station.id, source.videoId());
    }

    private Catalog.Station adjacent(Catalog.Station station, int direction) {
        if (!favouritesPlayback()) return catalog.adjacent(station, direction, this::eligibleForNavigation);
        // Use the full catalogue as the anchor so removing the current favourite preserves dial order.
        Set<String> saved = favourites();
        return StationSearch.adjacent(catalog.stations, station, direction,
                candidate -> saved.contains(candidate.id) && eligibleForNavigation(candidate));
    }

    private void scheduleBufferRefresh(long delayMs) {
        if (bufferRefreshScheduled) return;
        bufferRefreshScheduled = true;
        handler.postDelayed(refreshAudio, delayMs);
    }

    private void refreshAudioBuffers() {
        bufferRefreshScheduled = false;
        if (!engine.isPlaying()) return;
        Set<Catalog.Station> stations = refreshPreloadTargets(current());
        if (engine.getTotalBufferedDuration() < PRELOAD_MIN_BUFFER_MS) {
            if (dataProfile() != PreloadPolicy.Profile.HIGH) adjacentAudio.refresh(Collections.emptyList());
            else adjacentAudio.cancelUnfinished();
            scheduleBufferRefresh(4_000);
            return;
        }
        List<AdjacentAudioBuffer.Target> targets = new ArrayList<>(stations.size());
        long now = System.currentTimeMillis();
        for (Catalog.Station station : stations) addBufferTarget(targets, station, now);
        adjacentAudio.refresh(targets);
        scheduleBufferRefresh(4_000);
    }

    private void addBufferTarget(List<AdjacentAudioBuffer.Target> targets, Catalog.Station station, long now) {
        if (station == null) return;
        RadioDiscovery.Source source = catalog.discovery.source(station.id);
        if (source == null) return;
        long position = Math.floorMod(now, source.durationMs());
        targets.add(new AdjacentAudioBuffer.Target(
                makeItem(station, stationUri(station, source)), position));
    }

    private void notifyBrowseSize(String id) {
        List<MediaItem> children = library.children(id, favourites());
        int size = children == null ? 0 : children.size();
        List<String> ids = new java.util.ArrayList<>(size);
        if (children != null) for (MediaItem item : children) ids.add(item.mediaId);
        if (!ids.equals(browseSizes.put(id, ids))) {
            session.notifyChildrenChanged(id, size, null);
        }
    }

    static CommandButton orderButton(ShuffleScope mode, SessionCommand command, String label) {
        CommandButton.Builder builder = mode == ShuffleScope.ALL
                ? new CommandButton.Builder(CommandButton.ICON_SHUFFLE_ON)
                : new CommandButton.Builder(CommandButton.ICON_UNDEFINED).setCustomIconResId(switch (mode) {
                    case SEQUENTIAL -> R.drawable.order_sequential;
                    case GAME -> R.drawable.order_game;
                    case FAVOURITES -> R.drawable.order_favourites;
                    default -> throw new IllegalArgumentException();
                });
        return builder.setSessionCommand(command).setDisplayName(label)
                .setSlots(CommandButton.SLOT_OVERFLOW).build();
    }

    private List<CommandButton> carButtons(Catalog.Station station) {
        if (!catalog.available(station)) return ImmutableList.of();
        boolean saved = favourites().contains(station.id);
        return ImmutableList.of(
                orderButton(shuffleScope(), SHUFFLE, getString(shuffleScope().label)),
                new CommandButton.Builder(saved ? CommandButton.ICON_HEART_FILLED : CommandButton.ICON_HEART_UNFILLED)
                        .setSessionCommand(FAVOURITE).setDisplayName(getString(saved
                                ? R.string.car_remove_favourite : R.string.car_add_favourite))
                        .setSlots(CommandButton.SLOT_OVERFLOW).build());
    }

    private Catalog.Station current() {
        MediaItem item = engine.getCurrentMediaItem();
        return catalog.station(item == null ? Catalog.DEFAULT_STATION : item.mediaId);
    }

    private MediaItem makeItem(Catalog.Station station) {
        return makeItem(station, stationUri(station, catalog.discovery.source(station.id)));
    }

    private MediaItem makeItem(Catalog.Station station, Uri uri) {
        MediaMetadata metadata = new MediaMetadata.Builder()
                .setTitle(station.name)
                .setArtist(station.game.name)
                .setAlbumTitle(station.game.name)
                .setArtworkUri(RadioArtworkProvider.stationUri(this, station))
                .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                .build();
        return new MediaItem.Builder()
                .setMediaId(station.id)
                .setUri(uri)
                .setMimeType(MimeTypes.AUDIO_MP4)
                .setMediaMetadata(metadata)
                .build();
    }

    private Uri stationUri(Catalog.Station station, RadioDiscovery.Source source) {
        Uri uri = Uri.parse("ytstation://catalog/" + station.id);
        return source == null ? uri : uri.buildUpon().appendQueryParameter("video", source.videoId()).build();
    }

    private void tune(Catalog.Station station) {
        cancelRecordingRecovery();
        finishStationSearch(0, null);
        playStation(station, false);
    }

    private void tuneSelection(Catalog.Station station, boolean fromFavourites) {
        setFavouritesPlayback(fromFavourites);
        if (station == current() && engine.getPlayWhenReady() && engine.getPlayerError() == null
                && engine.getPlaybackState() != Player.STATE_IDLE) {
            finishStationSearch(0, null);
            return;
        }
        tune(station);
    }

    private boolean playStation(Catalog.Station station, boolean scanning) {
        if (!catalog.available(station)) return false;
        RadioDiscovery.Source source = catalog.discovery.source(station.id);
        if (station.id.equals(pausedStation) && activeVideoId() != null) {
            RadioDiscovery.Source played = catalog.discovery.checkedSource(station.id, activeVideoId());
            if (played != null) source = played;
        }
        return source != null && playStation(station, source, scanning, livePosition(station, source.durationMs()));
    }

    private boolean playStation(Catalog.Station station, RadioDiscovery.Source source,
                                boolean scanning, long resumePosition) {
        if (source == null || catalog.excluded(station)) return false;
        TuningEffect effect = TuningEffect.selected(preferences);
        boolean playSweep = effect != TuningEffect.OFF && (current() != station || stationChangedWhilePaused);
        if (playSweep) prepareTuning();
        catalog.discovery.playbackState(source.videoId(), false, true);
        moveToStation(station, source, resumePosition);
        stationChangedWhilePaused = false;
        if (engine.getPlaybackState() == Player.STATE_IDLE) engine.prepare();
        engine.play();
        if (!engine.isPlaying()) beginRequest();
        if (playSweep) playTuning(effect, scanning);
        return true;
    }

    private boolean moveToStation(Catalog.Station station) {
        RadioDiscovery.Source source = catalog.discovery.source(station.id);
        if (source == null) return false;
        moveToStation(station, source, C.TIME_UNSET);
        return true;
    }

    private void moveToStation(Catalog.Station station, RadioDiscovery.Source source, long resumePosition) {
        selectionGeneration++;
        lastTuneAt = SystemClock.elapsedRealtime();
        restoreSelection = false;
        pausedStation = null;
        boolean exact = resumePosition != C.TIME_UNSET;
        long position = exact ? RecordingPosition.forSwitch(resumePosition, source.durationMs())
                : Math.floorMod(System.currentTimeMillis(), source.durationMs());
        tuneHasPlayed = false;
        rebufferStartedAt = 0;
        tuneStartedAt = SystemClock.elapsedRealtime();
        adjacentAudio.setProfile(dataProfile());
        tuneBufferState = adjacentAudio.setStation(makeItem(station, stationUri(station, source)), position, exact);
        playbackDiagnostics.record(station.id, "Tune requested · " + tuneBufferState);
        preferences.edit().putString(STATION_ID, station.id).apply();
    }

    private void selectFromLibrary(MediaItem item) {
        Catalog.Station station = catalog.station(RadioLibrary.stationId(item.mediaId));
        boolean fromFavourites = RadioLibrary.fromFavourites(item.mediaId);
        if (!catalog.available(station) || (fromFavourites && !favourites().contains(station.id))) return;
        if (engine.getPlayWhenReady()) {
            tuneSelection(station, fromFavourites);
        } else {
            setFavouritesPlayback(fromFavourites);
            if (station == current()) return;
            cancelRecordingRecovery();
            finishStationSearch(0, null);
            stationChangedWhilePaused = true;
            moveToStation(station);
        }
    }

    private void prepareTuning() {
        cancelHandoff();
        if (!tuningMuted) {
            volumeBeforeTune = engine.getVolume();
            tuningMuted = true;
        }
        // Wait until the seek has switched to the new media item before observing playback.
        earliestHandoff = Long.MAX_VALUE;
        engine.setVolume(0);
    }

    private void playTuning(TuningEffect effect, boolean scanning) {
        if (!tuningAllowed()) {
            stopTuning();
            return;
        }
        tuningSound.play(effect, scanning);
        int sweepLength = scanning ? TuningSound.SHUFFLE_MS : TuningSound.STEP_MS;
        earliestHandoff = SystemClock.uptimeMillis() + sweepLength;
        updateTuning();
    }

    private boolean tuningAllowed() {
        return engine.getPlayWhenReady()
                && engine.getPlaybackSuppressionReason() == Player.PLAYBACK_SUPPRESSION_REASON_NONE
                && engine.getPlayerError() == null
                && engine.getPlaybackState() != Player.STATE_ENDED
                && engine.getPlaybackState() != Player.STATE_IDLE;
    }

    private void updateTuning() {
        if (!tuningMuted || earliestHandoff == Long.MAX_VALUE) return;
        if (!tuningAllowed()) {
            stopTuning();
        } else if (engine.isPlaying()) {
            if (!handoffScheduled) {
                handoffScheduled = true;
                handler.postAtTime(handoff, Math.max(earliestHandoff, SystemClock.uptimeMillis()));
            }
        } else if (handoffScheduled) {
            cancelHandoff();
            engine.setVolume(0);
            tuningSound.setMix(1f);
        }
    }

    private void fadeTuningIntoStation() {
        if (!tuningAllowed() || !engine.isPlaying()) {
            updateTuning();
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (fadeStarted == 0) fadeStarted = now;
        float progress = Math.min(1f, (now - fadeStarted) / (float) TUNING_FADE_MS);
        if (progress >= 1f) {
            stopTuning();
            return;
        }
        // Give the incoming decoder time to deliver PCM while the tuning sound is still audible.
        engine.setVolume(volumeBeforeTune * progress);
        tuningSound.setMix(1f - progress);
        handler.postDelayed(handoff, 15);
    }

    private void cancelHandoff() {
        handler.removeCallbacks(handoff);
        fadeStarted = 0;
        handoffScheduled = false;
    }

    private void stopTuning() {
        cancelHandoff();
        tuningSound.stop();
        if (tuningMuted) {
            tuningMuted = false;
            engine.setVolume(volumeBeforeTune);
        }
    }

    private boolean step(int direction) {
        Catalog.Station station = current();
        if (shuffleScope() != ShuffleScope.SEQUENTIAL) {
            if (direction > 0) return shuffle();
            Catalog.Station prior = history.previous(station, this::eligibleForNavigation);
            if (prior == null) return false;
            setFavouritesPlayback(favouritesPlayback() && favourites().contains(prior.id));
            startStationSearch(Collections.singletonList(prior), prior, -1, Collections.emptyList());
            return true;
        }
        Catalog.Station adjacent = adjacent(station, direction);
        if (adjacent == null || adjacent == station) return false;
        List<Catalog.Station> stations = favouritesPlayback()
                ? catalog.favouriteStations(favourites()) : adjacent.game.stations;
        startStationSearch(stations, adjacent, direction, Collections.emptyList());
        return true;
    }

    private boolean shuffle() {
        Catalog.Station station = current();
        ShuffleScope scope = shuffleScope();
        List<Catalog.Station> stations = shufflePool(scope, station);
        refreshShuffleQueue(station, scope, stations);
        Catalog.Station next = shuffleQueue.poll();
        if (next == null && stations.contains(station) && eligibleForNavigation(station)) next = station;
        if (next == null) return false;
        setFavouritesPlayback(scope == ShuffleScope.FAVOURITES);
        startStationSearch(stations, next, 0, shuffleQueue.upcoming());
        return true;
    }

    private void startStationSearch(List<Catalog.Station> stations, Catalog.Station first, int direction,
                                    List<Catalog.Station> queuedShuffle) {
        if (!eligibleForNavigation(first)) return;
        endRequest();
        beginRequest();
        stationSearch = new StationSearch<>(stations, first, current(), direction, random, queuedShuffle);
        stationSearchFromFavourites = favouritesPlayback();
        tryStation(first);
    }

    private void tryStation(Catalog.Station station) {
        clearRecordingAttempt();
        StationSearch<Catalog.Station> search = stationSearch;
        search.attempting = station;
        setTuneStatus(TUNE_SEARCHING, new TuneTarget(station.id, search.direction));
        boolean tuningStarted = playStation(station, search.direction == 0);
        if (search == stationSearch) scheduleStationTimeout(tuningStarted ? stationTimeoutMs() : 0);
    }

    private long stationTimeoutMs() {
        return catalog.discovery.ipv4RecoveryPossible() ? 34000 : STATION_TIMEOUT_MS;
    }

    private void scheduleStationTimeout(long delayMs) {
        handler.removeCallbacks(stationTimeout);
        handler.postDelayed(stationTimeout, delayMs);
    }

    private void updateStationSearch() {
        if (stationSearch == null || recordingRecovery != null || current() != stationSearch.attempting) return;
        if (engine.isPlaying()) {
            finishStationSearch(0);
        } else if (engine.getPlayerError() != null || engine.getPlaybackState() == Player.STATE_ENDED) {
            scheduleStationTimeout(0);
        } else if (!engine.getPlayWhenReady()
                || engine.getPlaybackSuppressionReason() != Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
            finishStationSearch(0);
        }
    }

    private void tryNextStation() {
        if (stationSearch == null) return;
        if (current() == stationSearch.attempting && engine.isPlaying()) {
            finishStationSearch(0);
            return;
        }
        if (current() == stationSearch.attempting && recoverRecording(engine.getPlayerError())) return;
        advanceStationSearch();
    }

    private void advanceStationSearch() {
        if (stationSearch == null) return;
        Set<String> saved = stationSearchFromFavourites ? favourites() : null;
        Catalog.Station next = stationSearch.nextAvailable(candidate ->
                (saved == null || saved.contains(candidate.id)) && eligibleForNavigation(candidate));
        if (next != null) {
            tryStation(next);
            return;
        }
        finishStationSearch(TUNE_EXHAUSTED);
        stopTuning();
        engine.pause();
        engine.stop();
    }

    private String activeVideoId() {
        MediaItem item = engine.getCurrentMediaItem();
        return item == null || item.localConfiguration == null ? null
                : item.localConfiguration.uri.getQueryParameter("video");
    }

    private boolean recoverRecording(PlaybackException error) {
        if (recordingRecovery != null) return true;
        if (retryAfterStationFailures(error)) return true;
        catalog.discovery.warmStationUrls(Collections.emptyList());
        adjacentAudio.cancelUnfinished();
        if (!engine.getPlayWhenReady() || failedRecordings.size() >= MAX_FAILED_RECORDINGS) return false;
        Catalog.Station station = current();
        String failed = activeVideoId();
        if (station == null || failed == null || !failedRecordings.add(failed)) return false;

        beginRequest();
        catalog.discovery.playbackState(failed, false, true);
        long position = engine.getCurrentPosition();
        handler.removeCallbacks(stationTimeout);
        setTuneStatus(TUNE_CHANGING_SOURCE);
        playbackDiagnostics.record(station.id, "Checking alternate recordings");
        ListenableFuture<List<RadioDiscovery.Recording>> request =
                catalog.discovery.recordings(station.id, new HashSet<>(failedRecordings), false);
        recordingRecovery = request;
        request.addListener(() -> {
            if (recordingRecovery != request) return;
            recordingRecovery = null;
            if (current() != station || !Objects.equals(activeVideoId(), failed)
                    || !engine.getPlayWhenReady()) {
                setTuneStatus(0);
                return;
            }
            if (engine.isPlaying()) {
                finishStationSearch(0);
                return;
            }
            List<RadioDiscovery.Recording> choices;
            try {
                choices = request.get();
            } catch (Exception ignored) {
                choices = Collections.emptyList();
            }
            for (RadioDiscovery.Recording choice : choices) {
                RadioDiscovery.Source replacement = catalog.discovery.checkedSource(station.id, choice.videoId());
                if (replacement == null || failedRecordings.contains(choice.videoId())) continue;
                playbackDiagnostics.record(station.id, "Trying an alternate recording");
                playStation(station, replacement, false, position);
                if (stationSearch != null) scheduleStationTimeout(stationTimeoutMs());
                return;
            }
            playbackDiagnostics.record(station.id, "No alternate recording could be played");
            if (stationSearch != null) {
                saveFailure("Moving to next station");
                advanceStationSearch();
            }
            else {
                endRequest();
                catalog.discovery.playbackState(null, false, false);
                setTuneStatus(TUNE_EXHAUSTED);
            }
        }, command -> handler.post(command));
        return true;
    }

    private void cancelRecordingRecovery() {
        selectionGeneration++;
        endRequest();
        clearRecordingAttempt();
    }

    private void clearRecordingAttempt() {
        catalog.discovery.playbackState(null, false, false);
        ListenableFuture<List<RadioDiscovery.Recording>> previous = recordingRecovery;
        recordingRecovery = null;
        if (previous != null) previous.cancel(false);
        failedRecordings.clear();
        if (tuneStatus == TUNE_CHANGING_SOURCE) setTuneStatus(0);
    }

    private void reassessSource(String stationId, String videoId) {
        if (dataProfile() == PreloadPolicy.Profile.LOW) return;
        Catalog.Station station = catalog.station(stationId);
        if (station == null) return;
        catalog.discovery.reassessSource(stationId, videoId, candidate -> {
            if (dataProfile() == PreloadPolicy.Profile.LOW) return Futures.immediateFuture(false);
            long position = Math.floorMod(System.currentTimeMillis(), candidate.durationMs());
            position = Math.min(position, Math.max(0, candidate.durationMs() - 10_000));
            MediaItem item = makeItem(station, stationUri(station, candidate).buildUpon()
                    .appendQueryParameter("verification", "1").build());
            return adjacentAudio.probe(item, position);
        });
    }

    private void finishStationSearch(int status) {
        finishStationSearch(status, tuneTarget);
    }

    private void finishStationSearch(int status, TuneTarget target) {
        handler.removeCallbacks(stationTimeout);
        if (status == TUNE_EXHAUSTED) endRequest();
        stationSearch = null;
        setTuneStatus(status, target);
    }

    private void setTuneStatus(int status) {
        setTuneStatus(status, tuneTarget);
    }

    private void setTuneStatus(int status, TuneTarget target) {
        if (tuneStatus == status && Objects.equals(tuneTarget, target)) return;
        if (status == TUNE_EXHAUSTED) saveFailure("Playback failed · tap play to retry");
        tuneStatus = status;
        tuneTarget = target;
        Bundle extras = new Bundle();
        extras.putInt(TUNE_STATUS, status);
        if (target != null) {
            extras.putString(TUNE_TARGET, target.stationId);
            extras.putInt(STEP_DIRECTION, target.direction);
        }
        session.setSessionExtras(extras);
    }

    private void updatePlaybackBuffering() {
        if (engine.isPlaying()) tuneHasPlayed = true;
        boolean rebuffering = tuneHasPlayed && engine.getPlayWhenReady()
                && engine.getPlaybackSuppressionReason() == Player.PLAYBACK_SUPPRESSION_REASON_NONE
                && engine.getPlaybackState() == Player.STATE_BUFFERING;
        if (rebuffering && rebufferStartedAt == 0) {
            beginRequest();
            rebufferStartedAt = SystemClock.elapsedRealtime();
            playbackDiagnostics.record(currentStationId(),
                    "Buffering at " + engine.getCurrentPosition() + " ms · "
                    + engine.getTotalBufferedDuration() + " ms buffered · "
                    + adjacentAudio.pendingLoads() + " station preloads active");
            adjacentAudio.cancelUnfinished();
            catalog.discovery.warmStationUrls(Collections.emptyList());
            if (tuneStatus == 0) setTuneStatus(TUNE_REBUFFERING);
        } else if (!rebuffering && rebufferStartedAt != 0) {
            long delay = SystemClock.elapsedRealtime() - rebufferStartedAt;
            rebufferStartedAt = 0;
            playbackDiagnostics.record(currentStationId(), (engine.isPlaying() ? "Resumed" : "Buffer wait ended")
                    + " after " + delay + " ms · " + engine.getTotalBufferedDuration() + " ms buffered");
            if (tuneStatus == TUNE_REBUFFERING) setTuneStatus(0);
        }
    }

    private String currentStationId() {
        MediaItem item = engine.getCurrentMediaItem();
        return item == null ? "No station" : item.mediaId;
    }

    private String eventStation(AnalyticsListener.EventTime event) {
        if (event.windowIndex < event.timeline.getWindowCount() && event.windowIndex >= 0) {
            return event.timeline.getWindow(event.windowIndex, new Timeline.Window()).mediaItem.mediaId;
        }
        return currentStationId();
    }

    private final class RadioPlayer extends ForwardingPlayer {
        RadioPlayer(Player player) { super(player); }
        @Override public void play() {
            if (catalog.discovery.catalogueRestoring()) {
                int generation = ++selectionGeneration;
                ListenableFuture<Boolean> ready = catalog.discovery.localCatalogue();
                ready.addListener(() -> {
                    if (destroyed || selectionGeneration != generation) return;
                    if (Boolean.TRUE.equals(Futures.getUnchecked(ready))) playRestored();
                }, handler::post);
                return;
            }
            playRestored();
        }
        private void playRestored() {
            restoreSelectionIfReady();
            if (!engine.getPlayWhenReady() || engine.getPlaybackState() == Player.STATE_IDLE) {
                Catalog.Station station = current();
                if (catalog.available(station)) {
                    tune(station);
                } else if (favouritesPlayback()) {
                    Catalog.Station next = adjacent(station, 1);
                    if (next != null) tune(next);
                } else {
                    tune(catalog.preferredStation(station.id));
                }
            }
        }
        @Override public void setPlayWhenReady(boolean ready) {
            if (ready) play();
            else pause();
        }
        @Override public void pause() {
            if (engine.getPlayWhenReady() && tuneHasPlayed && engine.getPlayerError() == null) {
                pausedStation = currentStationId();
                pausedPosition = engine.getCurrentPosition();
                pausedAt = SystemClock.elapsedRealtime();
            }
            cancelRecordingRecovery();
            finishStationSearch(0);
            engine.pause();
        }
        // Treat a host's single-item request as tuning within the existing radio dial.
        @Override public void setMediaItem(MediaItem item) { selectFromLibrary(item); }
        @Override public void setMediaItem(MediaItem item, boolean resetPosition) { selectFromLibrary(item); }
        @Override public void setMediaItem(MediaItem item, long positionMs) { selectFromLibrary(item); }
        @Override public void setMediaItems(List<MediaItem> items) { selectSingleItem(items); }
        @Override public void setMediaItems(List<MediaItem> items, boolean resetPosition) { selectSingleItem(items); }
        @Override public void setMediaItems(List<MediaItem> items, int startIndex, long startPositionMs) {
            selectSingleItem(items);
        }
        private void selectSingleItem(List<MediaItem> items) {
            if (items.size() == 1) selectFromLibrary(items.get(0));
        }
        @Override public void seekToNext() { step(1); }
        @Override public void seekToNextMediaItem() { step(1); }
        @Override public void seekToPrevious() { step(-1); }
        @Override public void seekToPreviousMediaItem() { step(-1); }
        @Override public long getDuration() { return C.TIME_UNSET; }
        @Override public long getContentDuration() { return C.TIME_UNSET; }
        @Override public boolean isCurrentMediaItemSeekable() { return false; }
        @Override public void stop() {
            pausedStation = null;
            cancelRecordingRecovery();
            finishStationSearch(0);
            stopTuning();
            super.stop();
        }
        @Override public boolean isCommandAvailable(int command) {
            return getAvailableCommands().contains(command);
        }
        @Override public Commands getAvailableCommands() {
            Commands available = super.getAvailableCommands();
            Commands.Builder commands = available.buildUpon()
                    .add(COMMAND_SEEK_TO_NEXT).add(COMMAND_SEEK_TO_PREVIOUS)
                    .add(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM).add(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .add(COMMAND_SET_MEDIA_ITEM).remove(COMMAND_CHANGE_MEDIA_ITEMS)
                    .remove(COMMAND_SET_REPEAT_MODE).remove(COMMAND_SET_SHUFFLE_MODE)
                    .remove(COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM).remove(COMMAND_SEEK_TO_MEDIA_ITEM)
                    .remove(COMMAND_SEEK_TO_DEFAULT_POSITION).remove(COMMAND_SEEK_BACK)
                    .remove(COMMAND_SEEK_FORWARD);
            return commands.build();
        }
    }

    private final class SessionCallback implements MediaLibrarySession.Callback {
        @Override public MediaSession.ConnectionResult onConnect(MediaSession session,
                MediaSession.ControllerInfo controller) {
            var commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon();
            var result = new MediaSession.ConnectionResult.AcceptedResultBuilder(session);
            // Media3 publishes its platform playback buttons and queue through the notification controller.
            boolean notification = session.isMediaNotificationController(controller);
            boolean car = session.isAutoCompanionController(controller) && controller.isTrusted();
            if (getPackageName().equals(controller.getPackageName())) {
                commands.add(new SessionCommand(TUNE, Bundle.EMPTY)).add(STEP_STATION).add(SHUFFLE);
                commands.add(PLAYBACK_DETAILS).add(PLAY_RECORDING);
            } else if (!controller.isTrusted()) {
                return MediaSession.ConnectionResult.reject();
            }
            if (notification || car) {
                commands.add(SHUFFLE).add(FAVOURITE);
                result.setAvailablePlayerCommands(session.getPlayer().getAvailableCommands().buildUpon()
                        .remove(Player.COMMAND_GET_TIMELINE).build());
            }
            return result.setAvailableSessionCommands(commands.build()).build();
        }

        @Override public ListenableFuture<LibraryResult<MediaItem>> onGetLibraryRoot(MediaLibrarySession session,
                MediaSession.ControllerInfo browser, LibraryParams params) {
            if (session.isAutoCompanionController(browser)) {
                carControllers.add(browser);
                catalog.discovery.setInUse(carUse, true);
            }
            Bundle style = new Bundle();
            style.putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE,
                    MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM);
            style.putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE,
                    MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM);
            LibraryParams rootParams = new LibraryParams.Builder().setExtras(style).build();
            // Legacy MediaBrowser hosts synchronously wait for the root future on the
            // service looper. Never post its completion back to that looper.
            playbackDiagnostics.record("Android Auto", "Library root ready");
            return Futures.immediateFuture(LibraryResult.ofItem(library.item(RadioLibrary.ROOT), rootParams));
        }

        @Override public void onDisconnected(MediaSession session, MediaSession.ControllerInfo controller) {
            if (carControllers.remove(controller) && carControllers.isEmpty()) {
                catalog.discovery.setInUse(carUse, false);
            }
        }

        @Override public ListenableFuture<LibraryResult<MediaItem>> onGetItem(MediaLibrarySession session,
                MediaSession.ControllerInfo browser, String mediaId) {
            return Futures.transform(catalog.discovery.localCatalogue(), ready -> {
                if (!ready) return LibraryResult.ofError(SessionError.ERROR_IO);
                MediaItem item = library.item(mediaId);
                return item == null ? LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
                        : LibraryResult.ofItem(item, null);
            }, handler::post);
        }

        @Override public ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> onGetChildren(
                MediaLibrarySession session, MediaSession.ControllerInfo browser, String parentId,
                int page, int pageSize, LibraryParams params) {
            if (RadioLibrary.ROOT.equals(parentId)) {
                return itemsResult(library.children(parentId, favourites()), page, pageSize, params);
            }
            return Futures.transformAsync(catalog.discovery.localCatalogue(),
                    ready -> ready ? itemsResult(library.children(parentId, favourites()), page, pageSize, params)
                            : Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_IO)),
                    handler::post);
        }

        @Override public ListenableFuture<LibraryResult<Void>> onSearch(MediaLibrarySession session,
                MediaSession.ControllerInfo browser, String query, LibraryParams params) {
            return Futures.transform(catalog.discovery.localCatalogue(), ready -> {
                if (!ready) return LibraryResult.ofError(SessionError.ERROR_IO);
                session.notifySearchResultChanged(browser, query, library.search(query).size(), params);
                return LibraryResult.ofVoid();
            }, handler::post);
        }

        @Override public ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> onGetSearchResult(
                MediaLibrarySession session, MediaSession.ControllerInfo browser, String query,
                int page, int pageSize, LibraryParams params) {
            return Futures.transformAsync(catalog.discovery.localCatalogue(),
                    ready -> ready ? itemsResult(library.search(query), page, pageSize, params)
                            : Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_IO)), handler::post);
        }

        private ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> itemsResult(List<MediaItem> items,
                int page, int pageSize, LibraryParams params) {
            if (items == null) return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE));
            int start = (int) Math.min(items.size(), (long) page * pageSize);
            int end = (int) Math.min(items.size(), (long) start + pageSize);
            return Futures.immediateFuture(LibraryResult.ofItemList(items.subList(start, end), params));
        }

        @Override public ListenableFuture<MediaSession.MediaItemsWithStartPosition> onSetMediaItems(
                MediaSession session, MediaSession.ControllerInfo controller, List<MediaItem> requested,
                int startIndex, long startPositionMs) {
            return Futures.transformAsync(catalog.discovery.localCatalogue(), ready ->
                    ready ? resolvedSelection(requested) : Futures.immediateFailedFuture(
                            new IllegalStateException("Saved stations unavailable")), handler::post);
        }

        private ListenableFuture<MediaSession.MediaItemsWithStartPosition> resolvedSelection(List<MediaItem> requested) {
            restoreSelectionIfReady();
            if (requested.size() != 1) return Futures.immediateFailedFuture(new IllegalArgumentException("Select one station"));
            MediaItem item = requested.get(0);
            String query = item.requestMetadata.searchQuery;
            boolean fromFavourites = query == null && RadioLibrary.fromFavourites(item.mediaId);
            Catalog.Station station = query == null ? catalog.station(RadioLibrary.stationId(item.mediaId))
                    : library.stationForSearch(query, current());
            if (!catalog.available(station) || (fromFavourites && !favourites().contains(station.id))) {
                return Futures.immediateFailedFuture(new IllegalArgumentException("Station unavailable"));
            }
            return Futures.immediateFuture(new MediaSession.MediaItemsWithStartPosition(
                    ImmutableList.of(library.item(fromFavourites ? item.mediaId : station.id)), C.INDEX_UNSET, C.TIME_UNSET));
        }

        @Override public ListenableFuture<SessionResult> onCustomCommand(MediaSession session,
                MediaSession.ControllerInfo controller, SessionCommand command, Bundle arguments) {
            boolean appController = getPackageName().equals(controller.getPackageName());
            if (appController && PLAYBACK_DETAILS.equals(command)) {
                Bundle extras = new Bundle();
                extras.putString(PLAYBACK_REPORT,
                        "Data mode: " + dataProfile() + " · Wi-Fi " + dataProfile(false)
                            + " · Mobile/metered " + dataProfile(true) + "\n" +
                            "Active buffer target " + adjacentAudio.loadControl.seconds() + " s\n" +
                            DataUsage.report() + "\n\n" + playbackDiagnostics.report(currentStationId(), engine.getTotalBufferedDuration())
                                    + (preferences.contains(LAST_FAILURE) ? "\n\nLast saved playback failure\n"
                                    + preferences.getString(LAST_FAILURE, "") : ""));
                return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_SUCCESS, extras));
            } else if (appController && PLAY_RECORDING.equals(command)) {
                Catalog.Station station = catalog.station(arguments.getString(STATION_ID, ""));
                String videoId = arguments.getString(VIDEO_ID);
                RadioDiscovery.Source source = !catalog.available(station) || videoId == null
                        ? null : catalog.discovery.checkedSource(station.id, videoId);
                if (source == null) return Futures.immediateFuture(new SessionResult(SessionError.ERROR_BAD_VALUE));
                catalog.discovery.preferRecording(station.id, videoId);
                boolean fromFavourites = arguments.getBoolean(FAVOURITES_PLAYBACK) && favourites().contains(station.id);
                boolean sameStation = station == current() && activeVideoId() != null;
                long position = livePosition(station, source.durationMs());
                if (position == C.TIME_UNSET && sameStation && engine.getPlayWhenReady()) {
                    position = engine.getCurrentPosition();
                }
                cancelRecordingRecovery();
                finishStationSearch(0, null);
                setFavouritesPlayback(fromFavourites);
                if (sameStation && engine.getPlayWhenReady() && Objects.equals(videoId, activeVideoId())
                        && engine.getPlaybackState() != Player.STATE_IDLE && engine.getPlayerError() == null) {
                    engine.play();
                } else {
                    playStation(station, source, false, position);
                }
            } else if (appController && TUNE.equals(command.customAction)) {
                int direction = arguments.getInt(STEP_DIRECTION);
                if (direction == 1 || direction == -1) {
                    step(direction);
                } else {
                    Catalog.Station station = catalog.station(arguments.getString(STATION_ID, ""));
                    if (!catalog.available(station)) return Futures.immediateFuture(new SessionResult(SessionError.ERROR_BAD_VALUE));
                    boolean fromFavourites = arguments.getBoolean(FAVOURITES_PLAYBACK) && favourites().contains(station.id);
                    tuneSelection(station, fromFavourites);
                }
            } else if (appController && STEP_STATION.equals(command)) {
                int direction = arguments.getInt(STEP_DIRECTION);
                if (direction != 1 && direction != -1) {
                    return Futures.immediateFuture(new SessionResult(SessionError.ERROR_BAD_VALUE));
                }
                if (!step(direction)) return Futures.immediateFuture(new SessionResult(SessionError.ERROR_BAD_VALUE));
            } else if (SHUFFLE.equals(command)) {
                ShuffleScope.cycle(preferences);
            } else if (FAVOURITE.equals(command)) {
                Catalog.Station station = current();
                if (!catalog.available(station)) return Futures.immediateFuture(new SessionResult(SessionError.ERROR_BAD_VALUE));
                toggleFavourite(preferences, station.id);
            } else {
                return Futures.immediateFuture(new SessionResult(SessionError.ERROR_PERMISSION_DENIED));
            }
            return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_SUCCESS));
        }
    }

    @Override public MediaLibrarySession onGetSession(MediaSession.ControllerInfo controller) { return session; }

    @Override public void onDestroy() {
        destroyed = true;
        DataUsage.playback(false);
        cancelRecordingRecovery();
        handler.removeCallbacksAndMessages(null);
        stationSearch = null;
        preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener);
        catalog.discovery.removeDiscoveryListener(discoveryListener);
        catalog.discovery.warmStationUrls(Collections.emptyList());
        catalog.discovery.setInUse(playbackUse, false);
        catalog.discovery.setInUse(carUse, false);
        stopTuning();
        session.release();
        adjacentAudio.release();
        tuningSound.release();
        super.onDestroy();
    }
}
