package nl.jamie1408g.lumina.network;

import java.util.List;
import java.util.Locale;

/**
 * A station exit, like Exit A of Bukit Simei: a spot (set in game with /lumina exit add) and the
 * places it leads to (/lumina exit link). Someone travelling to one of those places is guided to
 * this exit after getting off, and from there to the place once they've tapped out. Contains no
 * Bukkit code.
 *
 * @param name      as shown after "Exit": "A", "B", "2"
 * @param location  where the exit is, or null when it has no spot yet
 * @param placeKeys {@link Place#key()} of the places this exit leads to
 */
public record Exit(String name, StationLocation location, List<String> placeKeys) {

    public Exit {
        placeKeys = List.copyOf(placeKeys);
    }

    /** "Exit A", "exit a", "A" and " a " all become "A"; null if nothing is left. */
    public static String cleanName(String name) {
        if (name == null) {
            return null;
        }
        String clean = name.trim().replaceAll("\\s+", " ");
        if (clean.toLowerCase(Locale.ROOT).startsWith("exit ")) {
            clean = clean.substring(5).trim();
        }
        if (clean.isEmpty() || clean.equalsIgnoreCase("exit")) {
            return null;
        }
        // Single letters read best in capitals, like the signs: Exit A.
        return clean.length() <= 2 ? clean.toUpperCase(Locale.ROOT) : clean;
    }

    /** Key to find an exit by: "Exit A", "a" and "A" are the same exit. */
    public static String keyOf(String name) {
        String clean = cleanName(name);
        return clean == null ? "" : clean.toLowerCase(Locale.ROOT);
    }

    public String key() {
        return keyOf(name);
    }

    public boolean leadsTo(Place place) {
        return place != null && placeKeys.contains(place.key());
    }

    public Exit withLocation(StationLocation newLocation) {
        return new Exit(name, newLocation, placeKeys);
    }
}
