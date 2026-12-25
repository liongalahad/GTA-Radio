package app.frequencymobile.radio;

import android.content.Context;
import androidx.annotation.OptIn;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.util.UnstableApi;
import com.google.common.collect.ImmutableList;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@OptIn(markerClass = UnstableApi.class)
final class RadioLibrary {
    static final String ROOT = "root";
    static final String GAMES = "games";
    static final String FAVOURITES = "favourites";
    static final String GAME_PREFIX = "game:";
    private static final String FAVOURITE_PREFIX = "favourite:";

    static boolean fromFavourites(String id) {
        return id.startsWith(FAVOURITE_PREFIX);
    }

    static String stationId(String id) {
        return fromFavourites(id) ? id.substring(FAVOURITE_PREFIX.length()) : id;
    }

    private final Context context;
    private final Catalog catalog;

    RadioLibrary(Context context, Catalog catalog) {
        this.context = context;
        this.catalog = catalog;
    }

    MediaItem item(String id) {
        if (ROOT.equals(id)) return folder(id, context.getString(R.string.app_name));
        if (GAMES.equals(id)) return folder(id, context.getString(R.string.car_games));
        if (FAVOURITES.equals(id)) return folder(id, context.getString(R.string.car_favourites));
        if (id.startsWith(GAME_PREFIX)) {
            Catalog.Game game = game(id);
            if (game == null) return null;
            return new MediaItem.Builder().setMediaId(id).setMediaMetadata(folderMetadata(game.name)
                    .setArtworkUri(RadioArtworkProvider.gameUri(context, game)).build()).build();
        }
        Catalog.Station station = catalog.station(stationId(id));
        return !catalog.available(station) ? null : stationItem(station, true, fromFavourites(id));
    }

    List<MediaItem> children(String id, Set<String> favourites) {
        if (ROOT.equals(id)) return ImmutableList.of(item(GAMES), item(FAVOURITES));
        if (GAMES.equals(id)) {
            List<MediaItem> games = new ArrayList<>();
            for (Catalog.Game game : catalog.availableGames()) {
                if (!catalog.availableStations(game.stations).isEmpty()) games.add(item(GAME_PREFIX + game.id));
            }
            return games;
        }
        if (FAVOURITES.equals(id)) {
            List<MediaItem> stations = new ArrayList<>();
            for (Catalog.Station station : catalog.availableStations(catalog.favouriteStations(favourites))) {
                stations.add(stationItem(station, true, true));
            }
            return stations;
        }
        Catalog.Game game = game(id);
        return game == null ? null : stationItems(catalog.availableStations(game.stations), false);
    }

    List<MediaItem> search(String query) {
        return stationItems(matchingStations(query), true);
    }

    Catalog.Station stationForSearch(String query, Catalog.Station current) {
        if (searchKey(query).isEmpty()) return catalog.available(current) ? current : catalog.preferredStation(Catalog.DEFAULT_STATION);
        List<Catalog.Station> results = matchingStations(query);
        if (results.isEmpty()) return null;
        Catalog.Station first = results.get(0);
        // Prefer the current broadcast when a title occurs in several games, or a game alone was requested.
        if (results.contains(current) && (searchKey(current.name).equals(searchKey(first.name))
                || gameMatches(current.game, searchKey(query)))) return current;
        return first;
    }

    private List<Catalog.Station> matchingStations(String query) {
        String term = searchKey(query);
        if (term.isEmpty()) return ImmutableList.of();
        List<Catalog.Station> exact = new ArrayList<>();
        List<Catalog.Station> matches = new ArrayList<>();
        for (Catalog.Station station : catalog.availableStations(catalog.stations)) {
            String name = searchKey(station.name);
            String game = searchKey(station.game.name);
            if (name.equals(term) || (name + " " + game).equals(term) || (game + " " + name).equals(term)) {
                exact.add(station);
            } else if (gameMatches(station.game, term) || name.contains(term)) {
                matches.add(station);
            }
        }
        exact.addAll(matches);
        return exact;
    }

    private static boolean gameMatches(Catalog.Game game, String term) {
        String title = searchKey(game.name);
        return title.equals(term) || searchKey(game.id).equals(term) || ("gta " + title).equals(term);
    }

    private static String searchKey(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT)
                .replace("grand theft auto", "gta").replace("&", " and ")
                .replaceAll("[\\p{M}.'’]", "").replaceAll("[^\\p{Alnum}]+", " ").trim()
                .replaceAll("\\bgta (ii|two)\\b", "gta 2").replaceAll("\\bgta (iii|three)\\b", "gta 3")
                .replaceAll("\\bgta (iv|four)\\b", "gta 4").replaceAll("\\bgta (v|five)\\b", "gta 5")
                .replaceAll("\\bgta (vi|six)\\b", "gta 6");
    }

    private Catalog.Game game(String id) {
        if (!id.startsWith(GAME_PREFIX)) return null;
        String key = id.substring(GAME_PREFIX.length());
        for (Catalog.Game game : catalog.games) if (game.id.equals(key)) return game;
        return null;
    }

    private List<MediaItem> stationItems(List<Catalog.Station> stations, boolean showGame) {
        List<MediaItem> items = new ArrayList<>(stations.size());
        for (Catalog.Station station : stations) items.add(stationItem(station, showGame, false));
        return items;
    }

    private MediaItem stationItem(Catalog.Station station, boolean showGame, boolean fromFavourites) {
        var metadata = new MediaMetadata.Builder().setTitle(station.name)
                .setArtworkUri(RadioArtworkProvider.stationUri(context, station))
                .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                .setIsBrowsable(false).setIsPlayable(true);
        if (showGame) metadata.setArtist(station.game.name).setAlbumTitle(station.game.name);
        String id = fromFavourites ? FAVOURITE_PREFIX + station.id : station.id;
        return new MediaItem.Builder().setMediaId(id).setMediaMetadata(metadata.build()).build();
    }

    private static MediaItem folder(String id, String name) {
        return new MediaItem.Builder().setMediaId(id).setMediaMetadata(folderMetadata(name).build())
                .build();
    }

    private static MediaMetadata.Builder folderMetadata(String name) {
        return new MediaMetadata.Builder().setTitle(name).setIsBrowsable(true).setIsPlayable(false);
    }
}
