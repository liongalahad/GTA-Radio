package app.frequencymobile.radio;

import android.content.Context;
import android.graphics.Color;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

final class Catalog {
    static final String OLDEST_FIRST = "games_oldest_first";
    static final String DEFAULT_GAME = "vc";
    static final String DEFAULT_STATION = "vc/flash-fm";

    static final class Game {
        final String id, name;
        final int year, color;
        final List<String> artwork = new ArrayList<>();
        final List<Station> stations = new ArrayList<>();

        Game(JSONObject data) throws Exception {
            id = data.getString("id");
            name = data.getString("short");
            year = data.getInt("year");
            color = Color.parseColor(data.getString("color"));
            JSONArray slides = data.getJSONArray("artwork");
            for (int i = 0; i < slides.length(); i++) artwork.add(slides.getString(i));
        }

        String art(String image) {
            return "art/games/" + id + "/" + image + ".webp";
        }
    }

    static final class Station {
        final Game game;
        final String id, name;
        final boolean darkLogo;

        Station(Game game, JSONObject data) throws Exception {
            this.game = game;
            id = game.id + "/" + data.getString("id");
            name = data.getString("name");
            darkLogo = data.optBoolean("darkLogo");
        }

        String logo() {
            return "art/stations/" + id + ".webp";
        }
    }

    private static Catalog instance;
    private final android.content.SharedPreferences preferences;
    final List<Game> games = new ArrayList<>();
    final List<Station> stations = new ArrayList<>();
    final RadioDiscovery discovery;
    private final Map<String, Station> byId = new HashMap<>();

    static synchronized Catalog get(Context context) {
        if (instance == null) instance = new Catalog(context);
        return instance;
    }

    private Catalog(Context context) {
        preferences = context.getSharedPreferences(RadioService.PREFS, Context.MODE_PRIVATE);
        discovery = (RadioDiscovery) context.getApplicationContext();
        try (var input = context.getAssets().open("catalog.json");
             var buffer = new java.io.ByteArrayOutputStream()) {
            byte[] bytes = new byte[8192];
            int count;
            while ((count = input.read(bytes)) != -1) buffer.write(bytes, 0, count);
            JSONArray data = new JSONArray(buffer.toString("UTF-8"));
            for (int i = 0; i < data.length(); i++) {
                JSONObject object = data.getJSONObject(i);
                Game game = new Game(object);
                games.add(game);
                JSONArray entries = object.getJSONArray("stations");
                for (int j = 0; j < entries.length(); j++) {
                    Station station = new Station(game, entries.getJSONObject(j));
                    game.stations.add(station);
                    stations.add(station);
                    byId.put(station.id, station);
                }
            }
        } catch (Exception error) {
            throw new IllegalStateException("Cannot read the bundled station catalog", error);
        }
    }

    Station station(String id) {
        return byId.get(id);
    }

    boolean gameExcluded(Game game) {
        return StationExclusions.contains(preferences, game.id + "/");
    }

    boolean excluded(Station station) {
        return station != null && StationExclusions.contains(preferences, station.id);
    }

    boolean available(Station station) {
        return station != null && !excluded(station) && discovery.source(station.id) != null;
    }

    Station preferredStation(String id) {
        return preferredStation(id, this::available);
    }

    private Station preferredStation(String id, Predicate<Station> eligible) {
        Station saved = station(id);
        if (eligible.test(saved)) return saved;
        Station preferred = station(DEFAULT_STATION);
        if (eligible.test(preferred)) return preferred;
        for (Station station : stations) if (eligible.test(station)) return station;
        return null;
    }

    List<Station> availableStations(List<Station> group) {
        List<Station> stations = visibleStations(group);
        stations.removeIf(this::excluded);
        return stations;
    }

    List<Station> visibleStations(List<Station> group) {
        var available = discovery.availableStationIds();
        return group.stream().filter(station -> available.contains(station.id))
                .collect(java.util.stream.Collectors.toList());
    }

    List<Station> favouriteStations(Set<String> favourites) {
        return stations.stream().filter(station -> favourites.contains(station.id))
                .collect(java.util.stream.Collectors.toList());
    }

    boolean oldestFirst() {
        return preferences.getBoolean(OLDEST_FIRST, false);
    }

    void toggleGameOrder() {
        preferences.edit().putBoolean(OLDEST_FIRST, !oldestFirst()).apply();
    }

    List<Game> availableGames() {
        var available = discovery.availableStationIds();
        List<Game> entries = games.stream().filter(game -> game.stations.stream()
                .anyMatch(station -> available.contains(station.id))).collect(java.util.stream.Collectors.toList());
        // The catalogue breaks ties for releases in the same year. Keep scan and playback order intact.
        entries.sort(java.util.Comparator.comparingInt(game -> game.year));
        if (!oldestFirst()) java.util.Collections.reverse(entries);
        return entries;
    }

    Station adjacent(Station current, int direction) {
        return adjacent(current, direction, this::available);
    }

    Station adjacent(Station current, int direction, Predicate<Station> eligible) {
        if (current == null) return preferredStation(DEFAULT_STATION, eligible);
        Station next = StationSearch.adjacent(current.game.stations, current, direction, eligible);
        return next != null ? next : preferredStation(DEFAULT_STATION, eligible);
    }

    Station randomStation(Random random, List<Station> excluded, Predicate<Station> eligible) {
        List<List<Station>> candidates = new ArrayList<>();
        for (Game game : games) {
            List<Station> choices = new ArrayList<>();
            for (Station station : game.stations) {
                if (!excluded.contains(station) && eligible.test(station)) {
                    choices.add(station);
                }
            }
            if (!choices.isEmpty()) candidates.add(choices);
        }
        if (candidates.isEmpty()) return null;
        List<Station> choices = candidates.get(random.nextInt(candidates.size()));
        return choices.get(random.nextInt(choices.size()));
    }
}
