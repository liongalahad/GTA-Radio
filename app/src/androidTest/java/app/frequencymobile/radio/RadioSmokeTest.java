package app.frequencymobile.radio;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

public final class RadioSmokeTest extends Instrumentation {
    private MediaBrowser browser;
    private boolean playbackRequested;
    private Activity launchedActivity;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        playbackRequested = arguments != null && "true".equals(arguments.getString("playback"));
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        int status = Activity.RESULT_OK;
        try {
            verifySkinPreferences();
            verifyBrowseLayoutPreferences();
            Catalog catalog = Catalog.get(getTargetContext());
            verifyBundledCatalogue(catalog);
            // Connect the legacy browser before opening the phone UI or waiting for source restore.
            // This models Android Auto connecting to a cold service.
            String root = connect();
            if (playbackRequested) {
                launchedActivity = startActivitySync(new Intent(getTargetContext(), MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                check(catalog.discovery.scanRequested(), "Run a radio scan in the app before the live playback test");
                await(() -> !catalog.discovery.catalogueRestoring(), "Restore saved YouTube sources");
            }
            verifyCatalogue(root, catalog);
            MediaController controller = new MediaController(getTargetContext(), browser.getSessionToken());
            check(controller.getPlaybackState().getState() != PlaybackState.STATE_PLAYING, "No autoplay on connection");
            if (playbackRequested) verifyPlayback(catalog, controller);
            result.putString("stream", "PASS: 12 games, 165 master entries, 177 artwork images, "
                    + "verified-source browsing, skin/layout preferences and no autoplay. "
                    + (playbackRequested ? "Live playback checks passed.\n" : "Live playback not requested.\n"));
        } catch (Exception | AssertionError error) {
            status = Activity.RESULT_CANCELED;
            result.putString("stream", "FAIL: " + Log.getStackTraceString(error));
        } finally {
            if (browser != null) runOnMainSync(browser::disconnect);
            if (launchedActivity != null) runOnMainSync(launchedActivity::finish);
            finish(status, result);
        }
    }

    private void verifySkinPreferences() {
        Context target = getTargetContext();
        String name = "skin_smoke_test";
        target.deleteSharedPreferences(name);
        var prefs = target.getSharedPreferences(name, Context.MODE_PRIVATE);
        try {
            check(NowPlayingSkin.selected(prefs) == NowPlayingSkin.CAROUSEL, "Fresh install uses Carousel");
            check(BackgroundMode.selected(prefs) == BackgroundMode.MOVING, "Moving backgrounds by default");
            prefs.edit().putBoolean("retro_radio_skin", false).apply();
            check(NowPlayingSkin.selected(prefs) == NowPlayingSkin.MODERN, "Preserve legacy Modern selection");
            prefs.edit().putBoolean("retro_radio_skin", true).apply();
            check(NowPlayingSkin.selected(prefs) == NowPlayingSkin.RETRO, "Preserve legacy Retro selection");
            for (NowPlayingSkin skin : NowPlayingSkin.values()) {
                skin.save(prefs);
                check(NowPlayingSkin.selected(prefs) == skin, "Restore selected skin " + skin);
            }
        } finally {
            target.deleteSharedPreferences(name);
        }
    }

    private void verifyBrowseLayoutPreferences() {
        Context target = getTargetContext();
        String name = "browse_layout_smoke_test";
        target.deleteSharedPreferences(name);
        var prefs = target.getSharedPreferences(name, Context.MODE_PRIVATE);
        try {
            check(BrowseLayout.selected(prefs) == BrowseLayout.GALLERY, "Gallery is the default");
            NowPlayingSkin.SYNTHPOP.save(prefs);
            BrowseLayout.ORIGINAL.save(prefs);
            check(BrowseLayout.selected(prefs) == BrowseLayout.ORIGINAL, "Original layout selection persists");
            check(NowPlayingSkin.selected(prefs) == NowPlayingSkin.SYNTHPOP, "Browsing preserves the player skin");
            BrowseLayout.GALLERY.save(prefs);
            check(BrowseLayout.selected(prefs) == BrowseLayout.GALLERY, "User can switch back to the gallery");
        } finally {
            target.deleteSharedPreferences(name);
        }
    }

    private String connect() throws Exception {
        Context target = getTargetContext();
        var connected = new CompletableFuture<String>();
        runOnMainSync(() -> {
            browser = new MediaBrowser(target, new ComponentName(target, RadioService.class),
                    new MediaBrowser.ConnectionCallback() {
                        @Override public void onConnected() { connected.complete(browser.getRoot()); }
                        @Override public void onConnectionFailed() {
                            connected.completeExceptionally(new AssertionError("Media browser connection failed"));
                        }
                    }, null);
            browser.connect();
        });
        return connected.get(10, TimeUnit.SECONDS);
    }

    private List<MediaBrowser.MediaItem> children(String parent) throws Exception {
        var loaded = new CompletableFuture<List<MediaBrowser.MediaItem>>();
        runOnMainSync(() -> browser.subscribe(parent, new MediaBrowser.SubscriptionCallback() {
            @Override public void onChildrenLoaded(String id, List<MediaBrowser.MediaItem> entries) {
                loaded.complete(entries);
            }
            @Override public void onError(String id) {
                loaded.completeExceptionally(new AssertionError("Unable to browse " + id));
            }
        }));
        List<MediaBrowser.MediaItem> entries = loaded.get(10, TimeUnit.SECONDS);
        runOnMainSync(() -> browser.unsubscribe(parent));
        return entries;
    }

    private void verifyBundledCatalogue(Catalog catalog) throws Exception {
        check(catalog.games.size() == 12, "12 master game entries");
        check(catalog.stations.size() == 165, "165 YouTube master stations");
        Set<String> ids = new HashSet<>();
        for (Catalog.Game game : catalog.games) {
            verifyArtwork(RadioArtworkProvider.gameUri(getTargetContext(), game), game.id);
            for (Catalog.Station station : game.stations) {
                check(ids.add(station.id), "Unique master station " + station.id);
                verifyArtwork(RadioArtworkProvider.stationUri(getTargetContext(), station), station.id);
            }
        }
    }

    private void verifyCatalogue(String root, Catalog catalog) throws Exception {
        List<MediaBrowser.MediaItem> tabs = children(root);
        check(tabs.size() == 2 && tabs.get(0).getMediaId().equals("games")
                && tabs.get(1).getMediaId().equals("favourites"), "Games and Favourites tabs");
        List<MediaBrowser.MediaItem> games = children(tabs.get(0).getMediaId());
        Set<String> stationIds = new HashSet<>();
        for (MediaBrowser.MediaItem game : games) {
            check(game.isBrowsable(), "Browsable game " + game.getMediaId());
            verifyArtwork(game.getDescription().getIconUri(), game.getMediaId());
            for (MediaBrowser.MediaItem station : children(game.getMediaId())) {
                check(station.isPlayable() && stationIds.add(station.getMediaId()),
                        "Unique playable station " + station.getMediaId());
                check(catalog.available(catalog.station(station.getMediaId())),
                        "Only verified YouTube sources are browsable: " + station.getMediaId());
                verifyArtwork(station.getDescription().getIconUri(), station.getMediaId());
            }
        }
        Set<String> expected = new HashSet<>(catalog.discovery.availableStationIds());
        expected.removeIf(id -> catalog.excluded(catalog.station(id)));
        check(stationIds.equals(expected), "Browse includes only playable, non-excluded stations");
        for (MediaBrowser.MediaItem station : children(tabs.get(1).getMediaId())) {
            check(stationIds.contains(RadioLibrary.stationId(station.getMediaId())), "Favourites contain only available sources");
        }
    }

    private void verifyArtwork(Uri uri, String id) throws Exception {
        try (InputStream stream = getTargetContext().getContentResolver().openInputStream(uri)) {
            Bitmap art = BitmapFactory.decodeStream(stream);
            check(art != null && art.getWidth() == 384 && art.getHeight() == 384, "Square artwork for " + id);
            art.recycle();
        }
    }

    private void verifyPlayback(Catalog catalog, MediaController controller) throws Exception {
        Catalog.Station first = catalog.preferredStation(Catalog.DEFAULT_STATION);
        check(first != null, "At least one verified recording is needed for the live playback test");
        MediaController.TransportControls playback = controller.getTransportControls();
        playback.playFromMediaId(first.id, null);
        awaitPlaying(controller, first.id);
        Catalog.Station next = catalog.adjacent(first, 1);
        playback.skipToNext();
        awaitPlaying(controller, next.id);
        Catalog.Station previous = catalog.adjacent(next, -1);
        playback.skipToPrevious();
        awaitPlaying(controller, previous.id);
        verifyStationButtons(controller, catalog, previous);
        playback.pause();
        await(() -> controller.getPlaybackState().getState() == PlaybackState.STATE_PAUSED, "Pause");
        playback.play();
        awaitPlaying(controller, previous.id);
        playback.playFromSearch(first.name + " " + first.game.name, null);
        awaitPlaying(controller, first.id);
        playback.playFromMediaId("missing-station", null);
        SystemClock.sleep(500);
        check(isPlaying(controller, first.id), "Invalid station leaves playback intact");
        playback.stop();
        await(() -> controller.getPlaybackState().getState() != PlaybackState.STATE_PLAYING, "Stop");
    }

    private void verifyStationButtons(MediaController platformController, Catalog catalog,
            Catalog.Station current) throws Exception {
        var token = new androidx.media3.session.SessionToken(getTargetContext(),
                new ComponentName(getTargetContext(), RadioService.class));
        var connection = new FutureTask<>(() -> new androidx.media3.session.MediaController.Builder(
                getTargetContext(), token).buildAsync());
        runOnMainSync(connection);
        var inAppController = connection.get().get(10, TimeUnit.SECONDS);
        try {
            Catalog.Station nextStation = catalog.adjacent(current, 1);
            Bundle next = new Bundle();
            next.putInt(RadioService.STEP_DIRECTION, 1);
            runOnMainSync(() -> inAppController.sendCustomCommand(RadioService.STEP_STATION, next));
            awaitPlaying(platformController, nextStation.id);

            Catalog.Station previousStation = catalog.adjacent(nextStation, -1);
            Bundle previous = new Bundle();
            previous.putInt(RadioService.STEP_DIRECTION, -1);
            runOnMainSync(() -> inAppController.sendCustomCommand(RadioService.STEP_STATION, previous));
            awaitPlaying(platformController, previousStation.id);
        } finally {
            runOnMainSync(inAppController::release);
        }
    }

    private static void awaitPlaying(MediaController controller, String id) {
        await(() -> isPlaying(controller, id), "Playback for " + id);
    }

    private static boolean isPlaying(MediaController controller, String id) {
        MediaMetadata metadata = controller.getMetadata();
        return metadata != null && id.equals(metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID))
                && controller.getPlaybackState().getState() == PlaybackState.STATE_PLAYING;
    }

    private static void await(BooleanSupplier condition, String message) {
        long deadline = SystemClock.elapsedRealtime() + 15000;
        while (!condition.getAsBoolean() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(100);
        check(condition.getAsBoolean(), message);
    }

    private static void check(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
    }
}
